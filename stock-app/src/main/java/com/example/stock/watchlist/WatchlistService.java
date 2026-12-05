package com.example.stock.watchlist;

import com.example.stock.cache.CacheClient;
import com.example.stock.cache.RedisGuard;
import com.example.stock.cache.RedisKeys;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.config.StockProperties;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.service.StockService;
import com.example.stock.rank.RankService;
import com.example.stock.rank.Snapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 自选股：MySQL 存数据，Redis SET 做缓存（Cache-Aside）。
 * <p>
 * 写操作：先更新数据库，再删除缓存，并在 500ms 后再删一次（延迟双删）。第二次删除针对的竞态是：
 * 读请求在写请求提交前读到了旧数据，又在写请求删缓存之后才把旧数据写回缓存。
 */
@Slf4j
@Service
public class WatchlistService {

    /** 空列表也要缓存（防穿透），但 Redis 的 SET 不能为空，所以放一个占位成员 */
    private static final String EMPTY = "__EMPTY__";
    private static final long SECOND_DELETE_DELAY_MS = 500;

    private final WatchlistMapper mapper;
    private final StockService stockService;
    private final RankService rankService;
    private final RedisGuard redisGuard;
    private final CacheClient cacheClient;
    private final ScheduledExecutorService cacheEvictScheduler;
    private final StockProperties.Cache cfg;

    public WatchlistService(WatchlistMapper mapper, StockService stockService, RankService rankService,
                            RedisGuard redisGuard, CacheClient cacheClient,
                            ScheduledExecutorService cacheEvictScheduler, StockProperties props) {
        this.mapper = mapper;
        this.stockService = stockService;
        this.rankService = rankService;
        this.redisGuard = redisGuard;
        this.cacheClient = cacheClient;
        this.cacheEvictScheduler = cacheEvictScheduler;
        this.cfg = props.cache();
    }

    public record WatchItem(String symbol, String name, LocalDate tradeDate, BigDecimal close, BigDecimal changePct) {
    }

    public List<WatchItem> list(long userId) {
        Set<String> symbols = symbols(userId);
        Map<String, Snapshot> snaps = rankService.latestSnapshots(symbols);
        return symbols.stream().map(sym -> {
            Snapshot s = snaps.get(sym);
            return s == null
                    ? new WatchItem(sym, stockService.getBySymbol(sym).getName(), null, null, null)
                    : new WatchItem(sym, s.name(), s.tradeDate(), s.close(), s.changePct());
        }).toList();
    }

    public void add(long userId, String symbol) {
        Stock stock = stockService.getBySymbol(symbol);
        // 先查数量再插入不是原子的，并发时可能略微超出上限；自选股场景可以接受
        if (mapper.countByUser(userId) >= cfg.watchlistMax()) {
            throw new BizException(ErrorCode.WATCHLIST_FULL, "自选股最多 " + cfg.watchlistMax() + " 只");
        }
        mapper.insertIgnore(userId, stock.getId());
        evict(userId);
    }

    public void remove(long userId, String symbol) {
        Stock stock = stockService.getBySymbol(symbol);
        mapper.delete(userId, stock.getId());
        evict(userId);
    }

    /** 读缓存，未命中查库并写回。返回按代码排序的集合 */
    private Set<String> symbols(long userId) {
        String key = RedisKeys.watchlist(userId);
        Set<String> cached = redisGuard.call(r -> r.opsForSet().members(key), () -> null);
        if (cached != null && !cached.isEmpty()) {
            TreeSet<String> result = new TreeSet<>(cached);
            result.remove(EMPTY);
            return result;
        }
        List<String> fromDb = mapper.selectSymbols(userId);
        redisGuard.run(r -> {
            r.opsForSet().add(key, fromDb.isEmpty() ? new String[]{EMPTY} : fromDb.toArray(String[]::new));
            r.expire(key, cacheClient.withJitter(cfg.watchlistTtl()));
        }, "cache watchlist " + userId);
        return new TreeSet<>(fromDb);
    }

    private void evict(long userId) {
        String key = RedisKeys.watchlist(userId);
        redisGuard.run(r -> r.delete(key), "evict watchlist " + userId);
        cacheEvictScheduler.schedule(
                () -> redisGuard.run(r -> r.delete(key), "delayed evict watchlist " + userId),
                SECOND_DELETE_DELAY_MS, TimeUnit.MILLISECONDS);
    }
}
