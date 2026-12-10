package com.example.stock.datasource;

import com.example.stock.common.UpstreamException;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDate;

/**
 * 组合模式：主数据源失败时自动切换到备用数据源。对调用方来说仍然只是一个 MarketDataSource。
 * <p>
 * 前提是两个数据源口径一致（都是不复权原始价格），否则切换后会把不同口径的数据混进同一张表。
 */
@Slf4j
public class FallbackMarketDataSource implements MarketDataSource {

    private final MarketDataSource primary;
    private final MarketDataSource fallback;

    public FallbackMarketDataSource(MarketDataSource primary, MarketDataSource fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public String name() {
        return fallback == null ? primary.name() : primary.name() + "->" + fallback.name();
    }

    @Override
    public HistoryData fetchHistory(String symbol, LocalDate start, LocalDate end) {
        try {
            return primary.fetchHistory(symbol, start, end);
        } catch (UpstreamException e) {
            if (fallback == null) {
                throw e;
            }
            log.warn("primary source {} failed for {}, falling back to {}: {}",
                    primary.name(), symbol, fallback.name(), e.getMessage());
            try {
                return fallback.fetchHistory(symbol, start, end);
            } catch (UpstreamException e2) {
                e2.addSuppressed(e);
                throw new UpstreamException(
                        "all sources failed: [" + e.getMessage() + "] [" + e2.getMessage() + "]",
                        e.isRetryable() || e2.isRetryable(),
                        e.isRateLimited() && e2.isRateLimited(),
                        e2);
            }
        }
    }
}
