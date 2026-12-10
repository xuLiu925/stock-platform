package com.example.stock.backtest.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDate;

/**
 * 回测服务的配置（application.yml 中 stock.backtest），启动时校验。
 * 拆服务前在单体的 BacktestProperties 里，和行情、缓存、采集的配置放在一起。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record BacktestProperties(@Valid @NotNull Backtest backtest) {

    /** 线程池参数 */
    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }

    /**
     * @param maxSymbols          一个回测任务最多几只股票
     * @param earliestStart       最早可回测日期（数据从这天开始）
     * @param runningLease        任务 RUNNING 超过这个时间视为执行者已挂，可以被重新领取
     * @param maxTradesStored     报告里最多保存多少条成交明细
     * @param localTxFault        故障演练：本地事务（插入任务）前后故意停顿，用来在半消息已发出时杀进程
     * @param localTxFaultDelay   上面停顿的时长
     * @param executor            单个任务内多只股票并行计算的线程池
     */
    public record Backtest(int maxSymbols,
                           @NotNull LocalDate earliestStart,
                           @NotNull Duration runningLease,
                           int maxTradesStored,
                           @NotNull LocalTxFault localTxFault,
                           @NotNull Duration localTxFaultDelay,
                           @Valid @NotNull Executor executor) {
    }

    public enum LocalTxFault { NONE, DELAY_BEFORE_INSERT, DELAY_AFTER_INSERT }
}
