package com.example.stock.alert.mq;

import com.example.stock.alert.entity.NotificationRecord;
import com.example.stock.alert.mapper.NotificationMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * “发送”通知：写入通知表（用户通过接口查看），并打日志代替短信 / 邮件 / App 推送。
 * 按 alert_id 唯一键去重：同一条提醒的通知消息来几次，只写入、只通知一次。
 * 通知和判断分成两个消费组：通知渠道慢（真实的短信、邮件接口要几百毫秒）不会拖慢行情判断。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationConsumer {

    private final NotificationMapper mapper;

    @KafkaListener(topics = Topics.ALERT_NOTIFICATIONS, groupId = "alert-notifier", concurrency = "1")
    public void onNotification(AlertNotification n) {
        NotificationRecord r = new NotificationRecord();
        r.setAlertId(n.alertId());
        r.setUserId(n.userId());
        r.setSymbol(n.symbol());
        r.setMessage(message(n));
        r.setTickTime(LocalDateTime.ofInstant(n.tickTime(), ZoneOffset.UTC));
        if (mapper.insertIgnore(r) == 1) {
            log.info("notify user {}: {}", n.userId(), r.getMessage());
        } else {
            log.info("duplicate notification for alert {} ignored", n.alertId());
        }
    }

    static String message(AlertNotification n) {
        return String.format("%s %s %s：模拟价 %s（%s）", n.symbol(),
                "ABOVE".equals(n.direction()) ? "涨到" : "跌到", n.targetPrice().stripTrailingZeros().toPlainString(),
                n.price().stripTrailingZeros().toPlainString(), "模拟行情，非真实价格");
    }
}
