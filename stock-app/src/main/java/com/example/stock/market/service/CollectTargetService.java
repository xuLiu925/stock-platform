package com.example.stock.market.service;

import com.example.stock.market.mapper.StockDailyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * 给采集服务用：要采哪些股票、每只库里最后一个交易日。
 * 拆服务前采集直接查 stock 表和 stock_daily 表；拆开后这两张表只归行情服务。
 * 每只股票一次 MAX(trade_date)，走唯一索引 (stock_id, trade_date)，20 只股票很快。
 */
@Service
@RequiredArgsConstructor
public class CollectTargetService {

    private final StockService stockService;
    private final StockDailyMapper dailyMapper;

    public record Target(long stockId, String symbol, LocalDate latestTradeDate) {
    }

    public List<Target> list() {
        return stockService.listActive().stream()
                .map(s -> new Target(s.getId(), s.getSymbol(), dailyMapper.selectLatestTradeDate(s.getId())))
                .toList();
    }
}
