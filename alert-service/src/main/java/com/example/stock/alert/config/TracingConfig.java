package com.example.stock.alert.config;

import com.example.stock.alert.mq.Topics;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.support.micrometer.KafkaRecordReceiverContext;
import org.springframework.kafka.support.micrometer.KafkaRecordSenderContext;

/**
 * 行情 tick（price-ticks）不记录链路，只记录低频的业务消息（触发提醒后的 alert-notifications）。
 * <p>
 * 实测：模拟器每秒约 14 条 tick，每条一个“发送 + 接收”链路，一分钟 840 条，一天 120 万个 span；
 * Zipkin 内存存储上限 30 万个 span，几个小时就会把回测、问答这些真正要看的链路挤掉，存储和上报也是白白的开销。
 * 真实系统里行情来自外部推送，频率更高，通常也是不追踪或按很低的比例采样，靠指标（消费延迟、积压）来监控。
 * 触发提醒那一刻发出的通知消息仍然有完整链路：评估 → 发送通知 → 消费 → 写库。
 */
@Configuration
public class TracingConfig {

    @Bean
    public ObservationPredicate skipPriceTicks() {
        return (name, context) -> {
            if (context instanceof KafkaRecordSenderContext c) {
                return !Topics.PRICE_TICKS.equals(c.getDestination());
            }
            if (context instanceof KafkaRecordReceiverContext c) {
                return !Topics.PRICE_TICKS.equals(c.getSource());
            }
            return true;
        };
    }
}
