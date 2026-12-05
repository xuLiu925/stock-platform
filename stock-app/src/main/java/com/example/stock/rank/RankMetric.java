package com.example.stock.rank;

import java.util.Locale;

public enum RankMetric {
    /** 涨跌幅（%） */
    CHANGE,
    /** 成交量（股） */
    VOLUME;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
