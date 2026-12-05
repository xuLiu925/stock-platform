package com.example.stock.market.entity;

import lombok.Data;

import java.math.BigDecimal;

/** 某个交易日每只股票的收盘价、成交量、前收盘价和当天拆股比例（计算排行用） */
@Data
public class DayChangeRow {
    private String symbol;
    private String name;
    private BigDecimal closePrice;
    private Long volume;
    private BigDecimal prevClose;
    private BigDecimal splitRatio;
}
