package com.example.stock.backtest.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 回测任务消费者（集群模式：同一消费组的多个实例分摊队列）。
 * <p>
 * onMessage 正常返回 = 确认消息；抛异常 = 稍后重投（间隔 10s、30s、1min……），
 * 重投 {@value BacktestMessages#MAX_RECONSUME_TIMES} 次仍失败，消息进入死信队列。
 * <p>
 * consumeThreadNumber=4：最多 4 个任务同时执行。提交再多，也只是在 Broker 里排队（削峰），不会压垮应用。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(topic = BacktestMessages.TOPIC, selectorExpression = BacktestMessages.TAG_SUBMIT,
        consumerGroup = BacktestMessages.CONSUMER_GROUP, consumeThreadNumber = 4,
        maxReconsumeTimes = BacktestMessages.MAX_RECONSUME_TIMES)
public class BacktestConsumer implements RocketMQListener<MessageExt> {

    private final BacktestExecution execution;
    private final ObjectMapper objectMapper;

    @Override
    public void onMessage(MessageExt msg) {
        long taskId = BacktestMessages.taskId(objectMapper, msg.getBody());
        execution.handle(taskId, msg.getReconsumeTimes());
    }
}
