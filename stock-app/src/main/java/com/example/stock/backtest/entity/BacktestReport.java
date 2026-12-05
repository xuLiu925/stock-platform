package com.example.stock.backtest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("backtest_report")
public class BacktestReport {
    @TableId(value = "task_id", type = IdType.INPUT)
    private Long taskId;
    private Double totalReturn;
    private Double annualReturn;
    private Double maxDrawdown;
    private LocalDate maxDdPeak;
    private LocalDate maxDdTrough;
    private Double sharpe;
    private Double volatility;
    private Integer tradeCount;
    private Double winRate;
    private Double finalEquity;
    private Double benchmarkReturn;
    private Double benchmarkMaxDd;
    /** JSON */
    private String perSymbol;
    /** JSON */
    private String equityCurve;
    /** JSON */
    private String trades;
    private Integer elapsedMs;
    private LocalDateTime createdAt;
}
