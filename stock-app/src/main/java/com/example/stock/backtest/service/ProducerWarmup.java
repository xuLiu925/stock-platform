package com.example.stock.backtest.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.impl.factory.MQClientInstance;
import org.apache.rocketmq.client.impl.producer.DefaultMQProducerImpl;
import org.apache.rocketmq.client.impl.producer.TopicPublishInfo;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动时让事务生产者先向 Broker 注册（拉取 Topic 路由 + 发一次心跳）。
 * <p>
 * 问题（2026-12-05 故障演练发现）：生产者只给“自己发过消息的 Topic 所在的 Broker”发心跳。
 * 应用在半消息发出后、提交前崩溃，重启后如果还没发过新消息，Broker 回查时找不到这个生产者组的连接
 * （broker 日志：Check transaction failed, channel is null），半消息就一直悬着，任务一直 PENDING。
 * <p>
 * 做法：在发布信息表里登记回测 Topic，之后客户端每 30 秒的定时任务会刷新它的路由并持续发心跳；
 * 启动时再主动刷新一次路由、发一次心跳，不用等 30 秒。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProducerWarmup {

    private final RocketMQTemplate rocketMQTemplate;

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        try {
            DefaultMQProducerImpl impl = rocketMQTemplate.getProducer().getDefaultMQProducerImpl();
            impl.getTopicPublishInfoTable().putIfAbsent(BacktestMessages.TOPIC, new TopicPublishInfo());
            MQClientInstance client = impl.getMqClientFactory();
            boolean routed = client.updateTopicRouteInfoFromNameServer(BacktestMessages.TOPIC);
            client.sendHeartbeatToAllBrokerWithLock();
            log.info("rocketmq producer warmed up: route={} group={}", routed, rocketMQTemplate.getProducer().getProducerGroup());
        } catch (RuntimeException e) {
            // 预热失败不影响启动：第一次发送消息时客户端也会自己拉路由
            log.warn("rocketmq producer warm-up failed: {}", e.toString());
        }
    }
}
