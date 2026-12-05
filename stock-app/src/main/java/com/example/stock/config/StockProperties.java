package com.example.stock.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * application.yml 中 stock.* 配置。启动时校验，配置写错直接启动失败，而不是运行时才发现。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record StockProperties(@Valid @NotNull Collector collector,
                              @Valid @NotNull Collect collect,
                              @Valid @NotNull Cache cache,
                              @Valid @NotNull Backtest backtest,
                              @Valid @NotEmpty List<PoolItem> pool) {

    public record Collector(@NotBlank String baseUrl,
                            @NotBlank String primarySource,
                            String fallbackSource,
                            @NotNull Duration connectTimeout,
                            @NotNull Duration readTimeout,
                            @NotNull Duration minInterval,
                            int maxAttempts,
                            @NotNull Duration backoffBase,
                            @NotNull Duration rateLimitedBackoff) {
    }

    public record Collect(@NotNull LocalDate defaultStart,
                          int batchSize,
                          @Valid @NotNull Executor executor) {
    }

    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }

    /**
     * @param dailyTtl       日线查询缓存的过期时间（失效主要靠版本号，TTL 只是兜底）
     * @param ttlJitter      过期时间随机抖动上限，防雪崩
     * @param nullTtl        空结果缓存时间，防穿透
     * @param rebuildLockTtl 缓存重建互斥锁的过期时间，防击穿
     * @param breakerOpen    Redis 出错后跳过 Redis 的时长
     * @param watchlistTtl   自选股缓存过期时间
     * @param watchlistMax   每个用户最多自选股数量
     * @param rankTtl        排行 ZSET 过期时间
     */
    public record Cache(@NotNull Duration dailyTtl,
                        @NotNull Duration ttlJitter,
                        @NotNull Duration nullTtl,
                        @NotNull Duration rebuildLockTtl,
                        @NotNull Duration breakerOpen,
                        @NotNull Duration watchlistTtl,
                        int watchlistMax,
                        @NotNull Duration rankTtl) {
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

    public record PoolItem(@NotBlank String symbol, @NotBlank String name, @NotBlank String exchange) {
    }
}
