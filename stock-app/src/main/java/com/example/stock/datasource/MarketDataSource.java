package com.example.stock.datasource;

import com.example.stock.common.UpstreamException;
import java.time.LocalDate;

/**
 * 行情数据源抽象。业务代码只依赖这个接口，换数据源（Tiingo、Polygon……）只需新增实现。
 * <p>
 * 约定：返回的价格一律是【不复权的原始价格】，日期是美东交易日，区间两端都包含。
 */
public interface MarketDataSource {

    String name();

    /**
     * @throws UpstreamException 上游失败；{@link UpstreamException#isRetryable()} 表示是否值得重试
     */
    HistoryData fetchHistory(String symbol, LocalDate start, LocalDate end);
}
