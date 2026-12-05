package com.example.stock.backtest.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 死信队列消费者：重试用完的回测任务标记为 FAILED，用户查询时能看到失败原因，而不是永远 PENDING。
 * 死信 Topic 默认只有写权限，需要提前创建并开放读权限（见 scripts/rocketmq/create_topics.sh）。
 */
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(topic = BacktestMessages.DLQ_TOPIC, consumerGroup = BacktestMessages.DLQ_CONSUMER_GROUP,
        consumeThreadNumber = 1, maxReconsumeTimes = 16)
public class BacktestDlqConsumer implements RocketMQListener<MessageExt> {

    private final BacktestExecution execution;
    private final ObjectMapper objectMapper;

    @Override
    public void onMessage(MessageExt msg) {
        execution.handleDeadLetter(BacktestMessages.taskId(objectMapper, msg.getBody()));
    }
}
