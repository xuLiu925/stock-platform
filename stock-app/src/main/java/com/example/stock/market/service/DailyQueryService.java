package com.example.stock.market.service;

import com.example.stock.cache.CacheClient;
import com.example.stock.cache.RedisGuard;
import com.example.stock.cache.RedisKeys;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.common.MarketClock;
import com.example.stock.common.PageResult;
import com.example.stock.common.PriceMath;
import com.example.stock.config.StockProperties;
import com.example.stock.market.entity.DailyRow;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.mapper.StockDailyMapper;
import com.example.stock.market.web.DailyBarVO;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class DailyQueryService {

    private static final TypeReference<PageResult<DailyBarVO>> PAGE_TYPE = new TypeReference<>() {
    };

    private final StockService stockService;
    private final StockDailyMapper dailyMapper;
    private final CacheClient cacheClient;
    private final RedisGuard redisGuard;
    private final StockProperties props;
    private final Clock clock;

    /**
     * 查询日线，按日期倒序分页。默认区间：最近一年。
     * <p>
     * 缓存 key 带上这只股票的版本号。采集写入后版本号 +1（见 {@link #evict}），旧缓存不再被读到、过期后自动清掉。
     * 这样不需要用 KEYS/SCAN 找出这只股票的所有分页缓存逐个删除。
     */
    public PageResult<DailyBarVO> queryDaily(String symbol, LocalDate start, LocalDate end, int page, int size) {
        Stock stock = stockService.getBySymbol(symbol);
        LocalDate e = end != null ? end : MarketClock.todayInNewYork(clock);
        LocalDate s = start != null ? start : e.minusYears(1);
        if (s.isAfter(e)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "start 不能晚于 end");
        }
        long stockId = stock.getId();
        String version = redisGuard.call(
                r -> Objects.requireNonNullElse(r.opsForValue().get(RedisKeys.dailyVersion(stockId)), "0"),
                () -> null);
        if (version == null) {
            return loadPage(stockId, s, e, page, size);   // Redis 不可用：直接查库
        }
        String key = RedisKeys.dailyPage(stockId, version, s, e, page, size);
        return cacheClient.getOrLoad(key, PAGE_TYPE, props.cache().dailyTtl(), () -> loadPage(stockId, s, e, page, size));
    }

    /**
     * 让这只股票的日线缓存失效：版本号 +1。在写库之后调用（先更新数据库，再让缓存失效）。
     * 如果此时 Redis 不可用，旧缓存会一直有效到 TTL 过期，所以 TTL 不能设得太长。
     */
    public void evict(long stockId) {
        redisGuard.run(r -> r.opsForValue().increment(RedisKeys.dailyVersion(stockId)), "evict daily cache " + stockId);
    }

    private PageResult<DailyBarVO> loadPage(long stockId, LocalDate s, LocalDate e, int page, int size) {
        long total = dailyMapper.countRange(stockId, s, e);
        long offset = (long) (page - 1) * size;
        List<DailyBarVO> records = offset >= total
                ? List.of()
                : dailyMapper.selectRange(stockId, s, e, offset, size).stream().map(DailyQueryService::toVO).toList();
        return new PageResult<>(total, page, size, records);
    }

    private static DailyBarVO toVO(DailyRow r) {
        return new DailyBarVO(r.getTradeDate(), r.getOpenPrice(), r.getHighPrice(), r.getLowPrice(),
                r.getClosePrice(), r.getVolume(),
                PriceMath.changePct(r.getClosePrice(), r.getPrevClose(), r.getSplitRatio()), r.getSource());
    }
}
