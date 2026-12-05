package com.example.stock.backtest.engine;

import java.time.LocalDate;

/** 一根日线（不复权原始价格）。回测引擎用 double：这是统计分析，不是记账，性能和可读性优先。 */
public record Bar(LocalDate date, double open, double high, double low, double close, long volume) {
}
