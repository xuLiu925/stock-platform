package com.example.stock.market.web;

import com.example.stock.common.ApiResponse;
import com.example.stock.market.service.CollectTargetService;
import com.example.stock.market.service.LastCloseService;
import com.example.stock.market.service.PriceSeriesService;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 服务之间调用的内部接口，路径统一以 /internal 开头：网关不转发 /internal/**，外部访问不到。
 * <p>
 * 例：GET /internal/market/stocks/AAPL/series?from=2020-01-01&amp;to=2024-12-31
 */
@Validated
@RestController
@RequestMapping("/internal/market")
@RequiredArgsConstructor
public class InternalMarketController {

    private final PriceSeriesService priceSeriesService;
    private final CollectTargetService collectTargetService;
    private final LastCloseService lastCloseService;

    /** 价格提醒服务用：最近一个交易日每只股票的收盘价（模拟盘中行情的起点） */
    @GetMapping("/last-closes")
    public ApiResponse<List<LastCloseService.LastClose>> lastCloses() {
        return ApiResponse.ok(lastCloseService.list());
    }

    /** 采集服务用：股票池里每只股票的 ID、代码和库里最后一个交易日（决定每日更新从哪天开始） */
    @GetMapping("/collect-targets")
    public ApiResponse<List<CollectTargetService.Target>> collectTargets() {
        return ApiResponse.ok(collectTargetService.list());
    }

    @GetMapping("/stocks/{symbol}/series")
    public ApiResponse<PriceSeriesService.Series> series(
            @PathVariable String symbol,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from 不能晚于 to");
        }
        return ApiResponse.ok(priceSeriesService.load(symbol, from, to));
    }
}
