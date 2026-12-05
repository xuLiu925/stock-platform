package com.example.stock.backtest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("backtest_task")
public class BacktestTask {

    public static final String PENDING = "PENDING";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";

    /** 应用生成的雪花 ID（发事务消息前就要知道），所以是 INPUT */
    @TableId(type = IdType.INPUT)
    private Long id;
    private Long userId;
    private String requestId;
    private String strategy;
    /** JSON */
    private String params;
    /** 逗号分隔 */
    private String symbols;
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal initialCash;
    private BigDecimal feeRate;
    private BigDecimal slippageRate;
    private String status;
    private Integer attempts;
    private String errorMsg;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public boolean isTerminal() {
        return SUCCESS.equals(status) || FAILED.equals(status);
    }
}
