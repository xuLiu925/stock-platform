package com.example.stock.filing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;

/** 公告索引消息：抓取入库后发出，消费者负责切块、向量化、写 ES。消息体只放公告 ID，内容以 MySQL 为准。 */
public final class FilingMessages {

    public static final String TOPIC = "filing-index";
    public static final String CONSUMER_GROUP = "filing-indexer";
    public static final String DLQ_TOPIC = "%DLQ%" + CONSUMER_GROUP;
    public static final String DLQ_CONSUMER_GROUP = "filing-indexer-dlq";
    public static final int MAX_RECONSUME_TIMES = 3;

    private FilingMessages() {
    }

    public record IndexMessage(long filingId, boolean force) {
    }

    public static String body(long filingId, boolean force) {
        return "{\"filingId\":" + filingId + ",\"force\":" + force + "}";
    }

    public static IndexMessage parse(ObjectMapper om, byte[] body) {
        try {
            JsonNode n = om.readTree(body);
            return new IndexMessage(n.get("filingId").asLong(), n.path("force").asBoolean(false));
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("无法解析公告索引消息: " + e.getMessage(), e);
        }
    }
}
