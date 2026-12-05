package com.example.stock.backtest.engine;

import java.time.LocalDate;
import java.util.List;

/** 每个交易日收盘后的总资产（现金 + 持仓市值）。 */
public record EquityCurve(List<LocalDate> dates, double[] equity) {

    public double first() {
        return equity[0];
    }

    public double last() {
        return equity[equity.length - 1];
    }
}
