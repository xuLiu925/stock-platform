package com.example.stock.backtest.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * taskId 用字符串：雪花 ID 超过 2^53，前端 JavaScript 的 Number 会丢精度。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BacktestTaskVO(String taskId, String status, String strategy, JsonNode params, List<String> symbols,
                             LocalDate start, LocalDate end, BigDecimal initialCash, BigDecimal feeRate,
                             BigDecimal slippageRate, Integer attempts, String errorMsg, LocalDateTime createdAt,
                             LocalDateTime startedAt, LocalDateTime finishedAt, Report report) {

    public static final String DISCLAIMER = "回测结果基于历史数据，不代表未来收益。股票池是当前的大盘股，存在幸存者偏差；"
            + "成交按次日开盘价加滑点估算，实际成交可能不同。";

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Report(Double totalReturn, Double annualReturn, Double maxDrawdown, LocalDate maxDdPeak,
                         LocalDate maxDdTrough, Double sharpe, Double volatility, Integer tradeCount, Double winRate,
                         Double finalEquity, Double benchmarkReturn, Double benchmarkMaxDd, Integer elapsedMs,
                         JsonNode perSymbol, JsonNode trades, JsonNode equityCurve, String disclaimer) {
    }
}
