package com.example.stock.market.web;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 日线（不复权）。changePct 单位是 %，区间内最早一天如果查不到前收盘价则为 null。
 */
public record DailyBarVO(LocalDate tradeDate, BigDecimal open, BigDecimal high, BigDecimal low,
                         BigDecimal close, Long volume, BigDecimal changePct, String source) {
}
