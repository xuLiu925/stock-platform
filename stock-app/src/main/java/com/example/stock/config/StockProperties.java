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
                          @Valid @NotNull Executor executor,
                          @Valid @NotNull Schedule schedule) {
    }

    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }

    public record Schedule(boolean enabled, @NotBlank String cron) {
    }

    public record PoolItem(@NotBlank String symbol, @NotBlank String name, @NotBlank String exchange) {
    }
}
