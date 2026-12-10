package com.example.stock.market.service;

import com.example.stock.market.mapper.StockDailyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 给价格提醒服务用：最近一个交易日每只股票的收盘价（不复权），作为模拟盘中行情的起点。
 * 复用排行用的查询（最近交易日的行情 + 前一日收盘），20 只股票一条 SQL。
 */
@Service
@RequiredArgsConstructor
public class LastCloseService {

    private final StockDailyMapper dailyMapper;

    public record LastClose(String symbol, LocalDate tradeDate, BigDecimal close) {
    }

    public List<LastClose> list() {
        LocalDate latest = dailyMapper.selectMaxTradeDate();
        if (latest == null) {
            return List.of();
        }
        return dailyMapper.selectDayChanges(latest).stream()
                .map(r -> new LastClose(r.getSymbol(), latest, r.getClosePrice()))
                .toList();
    }
}
