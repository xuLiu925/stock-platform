package com.example.stock.market.web;

import com.example.stock.common.ApiResponse;
import com.example.stock.common.PageResult;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.service.DailyQueryService;
import com.example.stock.market.service.StockService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

@Validated
@RestController
@RequestMapping("/api/stocks")
@RequiredArgsConstructor
public class StockController {

    private final StockService stockService;
    private final DailyQueryService dailyQueryService;

    @GetMapping
    public ApiResponse<List<Stock>> list() {
        return ApiResponse.ok(stockService.listActive());
    }

    /**
     * 例：GET /api/stocks/AAPL/daily?start=2020-08-01&end=2020-09-30&page=1&size=20
     */
    @GetMapping("/{symbol}/daily")
    public ApiResponse<PageResult<DailyBarVO>> daily(
            @PathVariable String symbol,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @RequestParam(defaultValue = "1") @Min(1) @Max(10000) int page,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int size) {
        return ApiResponse.ok(dailyQueryService.queryDaily(symbol, start, end, page, size));
    }
}
