package com.example.stock.market.entity;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 日线查询结果：带前一交易日收盘价和当天的拆股比例，用于计算涨跌幅 */
@Data
public class DailyRow {
    private LocalDate tradeDate;
    private BigDecimal openPrice;
    private BigDecimal highPrice;
    private BigDecimal lowPrice;
    private BigDecimal closePrice;
    private Long volume;
    private String source;
    private BigDecimal prevClose;
    private BigDecimal splitRatio;
}
