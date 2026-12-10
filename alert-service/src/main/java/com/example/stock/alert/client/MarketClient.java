package com.example.stock.alert.client;

import com.example.stock.common.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 调行情服务：最近一个交易日的收盘价，作为模拟行情的起点，也用来校验股票代码 */
@FeignClient(name = "${stock.services.market:stock-app}")
public interface MarketClient {

    @GetMapping("/internal/market/last-closes")
    ApiResponse<List<LastClose>> lastCloses();

    record LastClose(String symbol, LocalDate tradeDate, BigDecimal close) {
    }
}
