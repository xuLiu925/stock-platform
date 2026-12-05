package com.example.stock.market.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.stock.cache.CacheClient;
import com.example.stock.cache.RedisGuard;
import com.example.stock.cache.RedisKeys;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class StockService {

    private final StockMapper stockMapper;
    private final StockProperties props;
    private final RedisGuard redisGuard;
    private final CacheClient cacheClient;

    /** 启动时把配置里的股票池写入 stock 表（upsert，可重复执行），并刷新 Redis 中的股票缓存 */
    @EventListener(ApplicationReadyEvent.class)
    public void initPool() {
        for (StockProperties.PoolItem item : props.pool()) {
            stockMapper.upsert(normalize(item.symbol()), item.name(), item.exchange());
        }
        log.info("stock pool initialized: {} symbols", props.pool().size());
        refreshCache();
    }

    /**
     * 全量重建 sp:stocks。先写临时 key 再 RENAME：RENAME 是原子的，读请求不会看到"删了一半"的哈希。
     */
    public void refreshCache() {
        List<Stock> stocks = listActive();
        Map<String, String> entries = new LinkedHashMap<>();
        stocks.forEach(s -> entries.put(s.getSymbol(), cacheClient.encode(s)));
        String tmp = RedisKeys.STOCKS + ":tmp";
        redisGuard.run(r -> {
            r.delete(tmp);
            r.opsForHash().putAll(tmp, entries);
            r.rename(tmp, RedisKeys.STOCKS);
        }, "refresh stock cache");
    }

    public List<Stock> listActive() {
        return stockMapper.selectList(Wrappers.<Stock>lambdaQuery()
                .eq(Stock::getStatus, 1)
                .orderByAsc(Stock::getSymbol));
    }

    /**
     * 按代码查股票。sp:stocks 既是缓存也是"合法代码集合"：哈希存在但没有这个代码，
     * 直接判定不存在，不查数据库（防缓存穿透）。只有哈希不存在（未初始化/被清掉）或 Redis 不可用时才查库。
     * 股票总数很少，用一个哈希就够了，不需要布隆过滤器。
     */
    public Stock getBySymbol(String symbol) {
        String s = normalize(symbol);
        Lookup lookup = redisGuard.call(r -> {
            Object json = r.opsForHash().get(RedisKeys.STOCKS, s);
            if (json != null) {
                return new Lookup(cacheClient.decode(json.toString(), Stock.class), true);
            }
            return Boolean.TRUE.equals(r.hasKey(RedisKeys.STOCKS)) ? new Lookup(null, true) : Lookup.UNKNOWN;
        }, () -> Lookup.UNKNOWN);

        Stock stock = lookup.known() ? lookup.stock() : selectBySymbol(s);
        if (stock == null) {
            throw new BizException(ErrorCode.STOCK_NOT_FOUND, "股票不存在: " + symbol);
        }
        return stock;
    }

    private Stock selectBySymbol(String symbol) {
        return stockMapper.selectOne(Wrappers.<Stock>lambdaQuery().eq(Stock::getSymbol, symbol));
    }

    public static String normalize(String symbol) {
        return symbol.trim().toUpperCase(Locale.ROOT);
    }

    /** known=true 表示缓存给出了确定答案（stock 为 null 即不存在）；false 表示需要查库 */
    private record Lookup(Stock stock, boolean known) {
        static final Lookup UNKNOWN = new Lookup(null, false);
    }
}
