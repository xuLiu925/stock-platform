package com.example.stock.filing.service;

import com.example.stock.filing.mapper.SecFilingMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/** 重试用完的索引消息：标记 FAILED，排除问题后用 POST /api/filings/{id}/reindex 手动重建 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(topic = FilingMessages.DLQ_TOPIC, consumerGroup = FilingMessages.DLQ_CONSUMER_GROUP,
        consumeThreadNumber = 1, maxReconsumeTimes = 16)
public class FilingIndexDlqConsumer implements RocketMQListener<MessageExt> {

    private final SecFilingMapper filingMapper;
    private final ObjectMapper objectMapper;

    @Override
    public void onMessage(MessageExt msg) {
        long id = FilingMessages.parse(objectMapper, msg.getBody()).filingId();
        int n = filingMapper.markFailed(id, "索引重试 " + FilingMessages.MAX_RECONSUME_TIMES + " 次仍失败，见应用日志");
        log.error("filing {} moved to DLQ, marked FAILED (rows={})", id, n);
    }
}
