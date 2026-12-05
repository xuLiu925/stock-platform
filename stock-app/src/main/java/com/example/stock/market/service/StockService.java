package com.example.stock.market.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.config.StockProperties;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.mapper.StockMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class StockService {

    private final StockMapper stockMapper;
    private final StockProperties props;

    /** 启动时把配置里的股票池写入 stock 表（upsert，可重复执行） */
    @EventListener(ApplicationReadyEvent.class)
    public void initPool() {
        for (StockProperties.PoolItem item : props.pool()) {
            stockMapper.upsert(normalize(item.symbol()), item.name(), item.exchange());
        }
        log.info("stock pool initialized: {} symbols", props.pool().size());
    }

    public List<Stock> listActive() {
        return stockMapper.selectList(Wrappers.<Stock>lambdaQuery()
                .eq(Stock::getStatus, 1)
                .orderByAsc(Stock::getSymbol));
    }

    public Stock getBySymbol(String symbol) {
        Stock stock = stockMapper.selectOne(Wrappers.<Stock>lambdaQuery().eq(Stock::getSymbol, normalize(symbol)));
        if (stock == null) {
            throw new BizException(ErrorCode.STOCK_NOT_FOUND, "股票不存在: " + symbol);
        }
        return stock;
    }

    public static String normalize(String symbol) {
        return symbol.trim().toUpperCase(Locale.ROOT);
    }
}
