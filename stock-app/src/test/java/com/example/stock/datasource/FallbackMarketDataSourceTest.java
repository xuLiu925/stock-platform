package com.example.stock.datasource;

import com.example.stock.common.UpstreamException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FallbackMarketDataSourceTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 1);

    private static MarketDataSource ok(String name) {
        return new MarketDataSource() {
            public String name() { return name; }
            public HistoryData fetchHistory(String s, LocalDate a, LocalDate b) {
                return new HistoryData(s, name, List.of(), List.of());
            }
        };
    }

    private static MarketDataSource failing(String name, boolean retryable, boolean rateLimited) {
        return new MarketDataSource() {
            public String name() { return name; }
            public HistoryData fetchHistory(String s, LocalDate a, LocalDate b) {
                throw new UpstreamException(name + " down", retryable, rateLimited, null);
            }
        };
    }

    @Test
    void usesPrimaryWhenItWorks() {
        var ds = new FallbackMarketDataSource(ok("yahoo"), ok("sina"));
        assertThat(ds.fetchHistory("AAPL", D, D).source()).isEqualTo("yahoo");
    }

    @Test
    void fallsBackWhenPrimaryFails() {
        var ds = new FallbackMarketDataSource(failing("yahoo", true, true), ok("sina"));
        assertThat(ds.fetchHistory("AAPL", D, D).source()).isEqualTo("sina");
    }

    @Test
    void bothFailIsRetryableIfEitherIs() {
        var ds = new FallbackMarketDataSource(failing("yahoo", true, true), failing("sina", false, false));
        assertThatThrownBy(() -> ds.fetchHistory("AAPL", D, D))
                .isInstanceOf(UpstreamException.class)
                .satisfies(e -> {
                    UpstreamException ue = (UpstreamException) e;
                    assertThat(ue.isRetryable()).isTrue();
                    assertThat(ue.isRateLimited()).isFalse();
                    assertThat(ue.getMessage()).contains("yahoo down").contains("sina down");
                });
    }
}
