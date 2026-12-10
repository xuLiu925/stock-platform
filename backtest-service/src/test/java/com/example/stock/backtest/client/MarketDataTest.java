package com.example.stock.backtest.client;

import com.example.stock.backtest.service.BacktestRunner;
import com.example.stock.common.ApiResponse;
import com.example.stock.common.BizException;
import feign.FeignException;
import feign.Request;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 行情服务的错误怎样翻译，决定回测任务重试还是直接失败 */
class MarketDataTest {

    private final MarketClient client = mock(MarketClient.class);
    private final MarketData data = new MarketData(client);
    private final LocalDate d = LocalDate.of(2024, 1, 2);

    private static FeignException error(int status) {
        Request req = Request.create(Request.HttpMethod.GET, "http://stock-app/x", Map.of(), null,
                StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("MarketClient#series", feign.Response.builder()
                .status(status).reason("x").request(req).headers(Map.of()).body("{}", StandardCharsets.UTF_8).build());
    }

    @Test
    void notFoundIsPermanent() {
        when(client.series(any(), any(), any())).thenThrow(error(404));
        assertThatThrownBy(() -> data.series("ZZZZ", d, d)).isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(BacktestRunner.isPermanent(e)).isTrue());
    }

    @Test
    void otherClientErrorIsPermanent() {
        when(client.series(any(), any(), any())).thenThrow(error(400));
        assertThatThrownBy(() -> data.series("AAPL", d, d))
                .satisfies(e -> assertThat(BacktestRunner.isPermanent(e)).isTrue());
    }

    @Test
    void serverErrorIsRetried() {
        when(client.series(any(), any(), any())).thenThrow(error(503));
        assertThatThrownBy(() -> data.series("AAPL", d, d))
                .satisfies(e -> assertThat(BacktestRunner.isPermanent(e)).isFalse());
    }

    @Test
    void requireSymbolsNormalizesAndDedups() {
        when(client.listActive()).thenReturn(ApiResponse.ok(List.of(
                new MarketClient.StockBrief("AAPL", "Apple"), new MarketClient.StockBrief("MSFT", "Microsoft"))));
        assertThat(data.requireSymbols(List.of("msft", " AAPL", "MSFT"))).containsExactly("MSFT", "AAPL");
        assertThatThrownBy(() -> data.requireSymbols(List.of("ZZZZ"))).isInstanceOf(BizException.class);
    }

    @Test
    void marketDownOnSubmitIs503() {
        when(client.listActive()).thenThrow(error(503));
        assertThatThrownBy(() -> data.requireSymbols(List.of("AAPL")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode().getHttpStatus().value()).isEqualTo(503));
    }
}
