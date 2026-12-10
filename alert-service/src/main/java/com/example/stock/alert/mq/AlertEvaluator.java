package com.example.stock.alert.mq;

import com.example.stock.alert.entity.PriceAlert;
import com.example.stock.alert.mapper.PriceAlertMapper;
import com.example.stock.alert.service.AlertRuleCache;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;

/**
 * 消费模拟行情，判断提醒条件。消费组 alert-evaluator，3 个线程对应 price-ticks 的 3 个分区。
 * <p>
 * 同一只股票的行情 Key 相同，总在同一个分区、由同一个线程按顺序处理，所以同一条提醒不会被两个线程同时判断。
 * <p>
 * 触发时的顺序：<b>先发通知消息，再把提醒标记为已触发</b>。
 * 反过来（先改状态再发消息）的话，改完状态、发消息之前进程挂了，这条提醒就永远收不到通知。
 * 现在的顺序最坏是通知发了、状态没改，下一跳会再发一次通知 —— 通知消费端按 alert_id 去重，用户只收到一条。
 * 这是“至少一次 + 消费端幂等”，不需要分布式事务。
 */
@Slf4j
@Component
public class AlertEvaluator {

    private final AlertRuleCache cache;
    private final PriceAlertMapper mapper;
    private final KafkaTemplate<String, Object> kafka;
    private final Clock clock;

    public AlertEvaluator(AlertRuleCache cache, PriceAlertMapper mapper, KafkaTemplate<String, Object> kafka,
                          Clock clock) {
        this.cache = cache;
        this.mapper = mapper;
        this.kafka = kafka;
        this.clock = clock;
    }

    @KafkaListener(topics = Topics.PRICE_TICKS, groupId = "alert-evaluator", concurrency = "3",
            properties = "auto.offset.reset=latest")
    public void onTick(PriceTick tick) throws Exception {
        for (PriceAlert alert : cache.active(tick.symbol())) {
            if (!alert.matches(tick.price())) {
                continue;
            }
            AlertNotification n = new AlertNotification(alert.getId(), alert.getUserId(), alert.getSymbol(),
                    alert.getDirection(), alert.getTargetPrice(), tick.price(), tick.ts());
            // 同步等 Broker 确认（acks=all）：没发出去就抛异常，这一跳会被重试，状态也还没改
            kafka.send(Topics.ALERT_NOTIFICATIONS, String.valueOf(alert.getUserId()), n).get(5, TimeUnit.SECONDS);
            int updated = mapper.markTriggered(alert.getId(), tick.price(),
                    LocalDateTime.ofInstant(tick.ts(), ZoneOffset.UTC));
            cache.remove(alert);
            log.info("alert {} triggered: user {} {} {} {} at {} (tick seq {}, updated={})", alert.getId(),
                    alert.getUserId(), alert.getSymbol(), alert.getDirection(), alert.getTargetPrice(),
                    tick.price(), tick.seq(), updated);
        }
    }
}
