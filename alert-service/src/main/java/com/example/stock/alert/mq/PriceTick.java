package com.example.stock.alert.mq;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 一跳行情。
 *
 * @param seq       同一只股票的序号（单调递增），消费端可以据此发现乱序或丢失
 * @param simulated 固定为 true：模拟数据，不是真实价格
 */
public record PriceTick(String symbol, BigDecimal price, Instant ts, long seq, boolean simulated) {
}
