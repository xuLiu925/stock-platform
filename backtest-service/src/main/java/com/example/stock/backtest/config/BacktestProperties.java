package com.example.stock.backtest.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDate;

/**
 * 回测服务启动时就定下来的配置（application.yml 中 stock.backtest），启动时校验。
 * 能在运行时改的（每次最多几只股票、故障演练开关）在 {@link BacktestRuntimeProperties}，绑定同一个前缀。
 * 拆服务前在单体的 BacktestProperties 里，和行情、缓存、采集的配置放在一起。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record BacktestProperties(@Valid @NotNull Backtest backtest) {

    /** 线程池参数 */
    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }

    /**
     * @param earliestStart       最早可回测日期（数据从这天开始）
     * @param runningLease        任务 RUNNING 超过这个时间视为执行者已挂，可以被重新领取
     * @param maxTradesStored     报告里最多保存多少条成交明细
     * @param executor            单个任务内多只股票并行计算的线程池
     */
    public record Backtest(@NotNull LocalDate earliestStart,
                           @NotNull Duration runningLease,
                           int maxTradesStored,
                           @Valid @NotNull Executor executor) {
    }
}
