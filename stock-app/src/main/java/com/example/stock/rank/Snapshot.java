package com.example.stock.rank;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 某只股票某个交易日的行情快照，存在 sp:rank:info:{date} 哈希里，排行和自选股展示共用 */
public record Snapshot(String symbol, String name, LocalDate tradeDate, BigDecimal close,
                       BigDecimal changePct, Long volume) {
}
