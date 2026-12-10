package com.example.stock.backtest.client;

import com.example.stock.common.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 调行情服务（服务名见 stock.services.market，现在是单体 stock-app）。
 * 日线和拆股分红表归行情服务，回测不再直接读这两张表。直接用这个接口的地方很少，通过 {@link MarketData} 调用。
 */
@FeignClient(name = "${stock.services.market:stock-app}")
public interface MarketClient {

    @GetMapping("/api/stocks")
    ApiResponse<List<StockBrief>> listActive();

    /** 内部接口（网关不转发 /internal/**）：不复权日线 + 拆股分红，复权由回测引擎计算 */
    @GetMapping("/internal/market/stocks/{symbol}/series")
    ApiResponse<Series> series(@PathVariable("symbol") String symbol,
                               @RequestParam("from") LocalDate from,
                               @RequestParam("to") LocalDate to);

    record StockBrief(String symbol, String name) {
    }

    record BarRow(LocalDate d, BigDecimal o, BigDecimal h, BigDecimal l, BigDecimal c, long v) {
    }

    record ActionRow(LocalDate date, String type, BigDecimal value) {
    }

    record Series(String symbol, List<BarRow> bars, List<ActionRow> actions) {
    }
}
