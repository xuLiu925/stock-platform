package com.example.stock.collect.client;

import com.example.stock.common.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

import java.time.LocalDate;
import java.util.List;

/**
 * 调行情服务（服务名见 stock.services.market）。股票表、日线表归行情服务，
 * 采集服务要知道“采哪些股票、每只从哪天开始采”，就问它。
 */
@FeignClient(name = "${stock.services.market:stock-app}")
public interface MarketClient {

    /** 内部接口（网关不转发 /internal/**）：股票池里每只股票的 ID、代码和库里最后一个交易日 */
    @GetMapping("/internal/market/collect-targets")
    ApiResponse<List<Target>> collectTargets();

    /** @param latestTradeDate 库里最后一个交易日，没有数据时为 null */
    record Target(long stockId, String symbol, LocalDate latestTradeDate) {
    }
}
