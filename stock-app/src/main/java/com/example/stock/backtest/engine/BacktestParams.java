package com.example.stock.backtest.engine;

import java.time.LocalDate;

/**
 * @param initialCash  这只股票分到的初始资金
 * @param feeRate      手续费率（按成交额），例如 0.0005
 * @param slippageRate 滑点：买入按开盘价上浮、卖出按开盘价下浮的比例
 */
public record BacktestParams(double initialCash, double feeRate, double slippageRate, LocalDate start, LocalDate end) {
}
