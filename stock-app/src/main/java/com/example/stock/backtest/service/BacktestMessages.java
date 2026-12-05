package com.example.stock.backtest.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 回测消息的 Topic、Tag、消费组和消息体格式。消息体只放任务 ID，任务详情以数据库为准。 */
public final class BacktestMessages {

    public static final String TOPIC = "backtest-task";
    public static final String TAG_SUBMIT = "submit";
    public static final String CONSUMER_GROUP = "backtest-consumer";
    /** RocketMQ 死信队列的命名规则：%DLQ% + 消费组 */
    public static final String DLQ_TOPIC = "%DLQ%" + CONSUMER_GROUP;
    public static final String DLQ_CONSUMER_GROUP = "backtest-dlq-consumer";
    public static final int MAX_RECONSUME_TIMES = 3;

    private BacktestMessages() {
    }

    public static String body(long taskId) {
        return "{\"taskId\":\"" + taskId + "\"}";
    }

    public static long taskId(ObjectMapper om, Object payload) {
        try {
            byte[] bytes = payload instanceof byte[] b ? b : payload.toString().getBytes(StandardCharsets.UTF_8);
            JsonNode node = om.readTree(bytes);
            return Long.parseLong(node.get("taskId").asText());
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("无法解析回测消息: " + e.getMessage(), e);
        }
    }
}
