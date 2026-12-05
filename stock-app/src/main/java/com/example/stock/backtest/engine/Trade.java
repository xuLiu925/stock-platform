package com.example.stock.backtest.engine;

import java.time.LocalDate;

/**
 * 一笔完整交易（买入到卖出）。open=true 表示回测结束时还没卖，按最后收盘价估值。
 *
 * @param pnl 盈亏（含手续费、持有期间的分红）
 */
public record Trade(String symbol, LocalDate entryDate, double entryPrice, LocalDate exitDate, double exitPrice,
                    long shares, double pnl, double returnPct, boolean open) {
}
