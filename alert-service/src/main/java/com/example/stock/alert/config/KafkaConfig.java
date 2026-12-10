package com.example.stock.alert.config;

import com.example.stock.alert.mq.Topics;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Topic 和消费失败处理。
 * <p>
 * Broker 关闭了自动建 Topic，这里声明 NewTopic，应用启动时由 KafkaAdmin 创建（已存在则跳过）。
 * 分区数决定消费并行度上限：price-ticks 3 个分区，最多 3 个消费线程 / 实例同时处理。单节点 Broker 只能 1 副本。
 * <p>
 * 消费失败：原地重试 3 次（间隔 1 秒），还不行就把消息转到 “原 Topic.DLT” 死信 Topic，然后提交位点继续往下消费，
 * 不让一条坏消息卡住整个分区。
 */
@Slf4j
@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic priceTicks() {
        return TopicBuilder.name(Topics.PRICE_TICKS).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic alertNotifications() {
        return TopicBuilder.name(Topics.ALERT_NOTIFICATIONS).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic priceTicksDlt() {
        return TopicBuilder.name(Topics.PRICE_TICKS + ".DLT").partitions(1).replicas(1).build();
    }

    @Bean
    public NewTopic alertNotificationsDlt() {
        return TopicBuilder.name(Topics.ALERT_NOTIFICATIONS + ".DLT").partitions(1).replicas(1).build();
    }

    /** Spring Boot 会把这个 Bean 设置到默认的监听容器工厂上 */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> template) {
        // 死信固定发到 DLT 的 0 号分区（DLT 只有 1 个分区；默认会用原消息的分区号，原分区是 2 时就发不出去）
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new org.apache.kafka.common.TopicPartition(record.topic() + ".DLT", 0));
        DefaultErrorHandler handler = new DefaultErrorHandler((record, ex) -> {
            log.error("send to DLT: {}-{}@{} key={}: {}", record.topic(), record.partition(), record.offset(),
                    record.key(), ex.toString());
            recoverer.accept(record, ex);
        }, new FixedBackOff(1000L, 3));
        // 参数不合法这类异常重试也没用，直接进死信
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }
}
