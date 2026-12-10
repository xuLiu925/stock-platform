package com.example.stock.backtest.web;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 提交回测。initialCash / feeRate / slippageRate 不传时用默认值（10 万美元、万分之五、万分之五）。
 */
public record BacktestRequest(@NotBlank String strategy,
                              Map<String, Double> params,
                              @NotEmpty List<@NotBlank String> symbols,
                              @NotNull LocalDate start,
                              @NotNull LocalDate end,
                              @DecimalMin("1000") @DecimalMax("1000000000") BigDecimal initialCash,
                              @DecimalMin("0") @DecimalMax("0.01") BigDecimal feeRate,
                              @DecimalMin("0") @DecimalMax("0.01") BigDecimal slippageRate) {
}
