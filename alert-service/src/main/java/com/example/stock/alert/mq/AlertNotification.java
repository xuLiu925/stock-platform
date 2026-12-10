package com.example.stock.alert.mq;

import java.math.BigDecimal;
import java.time.Instant;

/** 一条提醒触发后的通知，alertId 唯一：重复的通知在写入时被去重 */
public record AlertNotification(long alertId, long userId, String symbol, String direction,
                                BigDecimal targetPrice, BigDecimal price, Instant tickTime) {
}
