package com.example.stock.filing.service;

import com.example.stock.filing.mapper.SecFilingMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.apache.rocketmq.spring.core.RocketMQPushConsumerLifecycleListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * 公告索引消费者。2 个线程：瓶颈是 R730 上 CPU 跑的向量模型（每秒约 2 块），线程再多也只是在 Ollama 前排队。
 * ES 或 Ollama 临时不可用 → 抛异常让 MQ 稍后重投；重投 3 次仍失败进死信队列，由死信消费者标记 FAILED。
 * <p>
 * consumeTimeout 30 分钟：一篇 10-K 在 CPU 上向量化要几分钟，暂停期间消息还会在本地等待，默认 15 分钟偏紧
 * （超时的消息会被客户端当作失败重投，重投次数用完就进死信队列）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(topic = FilingMessages.TOPIC, consumerGroup = FilingMessages.CONSUMER_GROUP,
        consumeThreadNumber = 2, maxReconsumeTimes = FilingMessages.MAX_RECONSUME_TIMES, consumeTimeout = 30L)
public class FilingIndexConsumer implements RocketMQListener<MessageExt>, RocketMQPushConsumerLifecycleListener {

    private final FilingIndexer indexer;
    private final SecFilingMapper filingMapper;
    private final ObjectMapper objectMapper;
    private final IndexerGate gate;

    /**
     * 每个队列在本地最多缓存 1 条消息（默认 1000 条）。
     * 每条消息要处理几分钟，本地缓存大了没有意义；而且暂停消费（suspend）只停止拉取，已经缓存在本地的消息还会继续消费。
     */
    @Override
    public void prepareStart(DefaultMQPushConsumer consumer) {
        consumer.setPullThresholdForQueue(1);
        consumer.setPullBatchSize(1);
        gate.bind(consumer);
    }

    @Override
    public void onMessage(MessageExt msg) {
        FilingMessages.IndexMessage m = FilingMessages.parse(objectMapper, msg.getBody());
        try {
            gate.enter();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while indexer paused", e);
        }
        try {
            indexer.index(m);
        } catch (FilingIndexer.PermanentIndexException e) {
            log.error("filing {} cannot be indexed: {}", m.filingId(), e.getMessage());
            filingMapper.markFailed(m.filingId(), e.getMessage());
        } catch (IOException e) {
            log.warn("filing {} index attempt {} failed: {}", m.filingId(), msg.getReconsumeTimes() + 1, e.toString());
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            log.warn("filing {} index attempt {} failed: {}", m.filingId(), msg.getReconsumeTimes() + 1, e.toString());
            throw e;
        } finally {
            gate.exit();
        }
    }
}
