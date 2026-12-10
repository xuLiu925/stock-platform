package com.example.stock.datasource;

import com.example.stock.common.UpstreamException;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.LocalDate;

/**
 * 通过 Python 采集服务访问某一个上游（yahoo / sina）。同一个类、不同 source 参数就是不同的数据源。
 */
public class CollectorHttpDataSource implements MarketDataSource {

    private final String source;
    private final RestClient restClient;
    private final RateLimiter rateLimiter;

    public CollectorHttpDataSource(String source, RestClient restClient, RateLimiter rateLimiter) {
        this.source = source;
        this.restClient = restClient;
        this.rateLimiter = rateLimiter;
    }

    @Override
    public String name() {
        return source;
    }

    @Override
    public HistoryData fetchHistory(String symbol, LocalDate start, LocalDate end) {
        rateLimiter.acquire();
        try {
            HistoryData data = restClient.get()
                    .uri(b -> b.path("/v1/history")
                            .queryParam("symbol", symbol)
                            .queryParam("start", start)
                            .queryParam("end", end)
                            .queryParam("source", source)
                            .build())
                    .retrieve()
                    .body(HistoryData.class);
            if (data == null) {
                throw new UpstreamException(source + " returned empty body", true, false, null);
            }
            return data;
        } catch (RestClientResponseException e) {
            HttpStatusCode status = e.getStatusCode();
            boolean rateLimited = status.value() == 429;
            boolean retryable = rateLimited || status.is5xxServerError();
            throw new UpstreamException(source + " " + status.value() + ": " + e.getResponseBodyAsString(),
                    retryable, rateLimited, e);
        } catch (ResourceAccessException e) {
            // 连接失败、超时（比如采集服务没启动或 SSH 隧道断了）
            throw new UpstreamException(source + " io error: " + e.getMessage(), true, false, e);
        }
    }
}
