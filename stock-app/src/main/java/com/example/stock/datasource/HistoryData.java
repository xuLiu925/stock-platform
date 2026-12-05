package com.example.stock.datasource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 一次采集的结果：日线 + 公司行为（拆股/分红）。备用数据源可能没有公司行为，actions 为空。
 */
public record HistoryData(String symbol, String source, List<Bar> bars, List<Action> actions) {

    public HistoryData {
        bars = bars == null ? List.of() : List.copyOf(bars);
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    public record Bar(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low,
                      BigDecimal close, long volume) {
    }

    /** type: SPLIT / DIVIDEND */
    public record Action(LocalDate date, String type, BigDecimal value) {
    }
}
