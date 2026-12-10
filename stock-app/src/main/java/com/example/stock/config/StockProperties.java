package com.example.stock.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * application.yml 中 stock.* 配置。启动时校验，配置写错直接启动失败，而不是运行时才发现。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record StockProperties(@Valid @NotNull Ingest ingest,
                              @Valid @NotNull Cache cache,
                              @Valid @NotEmpty List<PoolItem> pool) {

    /** @param batchSize 写日线时每条 upsert 语句的行数（避免单条 SQL 超过 max_allowed_packet） */
    public record Ingest(int batchSize) {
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

    public record PoolItem(@NotBlank String symbol, @NotBlank String name, @NotBlank String exchange) {
    }
}
