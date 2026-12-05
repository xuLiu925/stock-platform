package com.example.stock.backtest.engine;

import java.util.List;

public record SymbolResult(String symbol, double initialCash, EquityCurve curve, List<Trade> trades) {
}
