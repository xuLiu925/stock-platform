package com.example.stock.rank;

import com.example.stock.cache.CacheClient;
import com.example.stock.cache.RedisGuard;
import com.example.stock.cache.RedisKeys;
import com.example.stock.common.PriceMath;
import com.example.stock.config.StockProperties;
import com.example.stock.market.entity.DayChangeRow;
import com.example.stock.market.mapper.StockDailyMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 涨跌排行：每个交易日两个 ZSET（涨跌幅、成交量），member 是代码，score 是数值；
 * 另有一个哈希存当天的行情快照用于展示。采集批次完成后重建，也可以在查询时按需重建。
 * Redis 不可用时从数据库计算并在内存排序。
 */
@Slf4j
@Service
public class RankService {

    private final StockDailyMapper dailyMapper;
    private final RedisGuard redisGuard;
    private final CacheClient cacheClient;
    private final Duration rankTtl;

    public RankService(StockDailyMapper dailyMapper, RedisGuard redisGuard, CacheClient cacheClient,
                       StockProperties props) {
        this.dailyMapper = dailyMapper;
        this.redisGuard = redisGuard;
        this.cacheClient = cacheClient;
        this.rankTtl = props.cache().rankTtl();
    }

    public record RankItem(int rank, String symbol, String name, BigDecimal close, BigDecimal changePct,
                           Long volume) {
    }

    public record RankResult(LocalDate tradeDate, RankMetric metric, boolean desc, List<RankItem> items) {
    }

    public RankResult top(RankMetric metric, boolean desc, int limit, LocalDate date) {
        LocalDate d = date != null ? date : latestTradeDate();
        if (d == null) {
            return new RankResult(null, metric, desc, List.of());
        }
        List<RankItem> items = redisGuard.call(r -> fromRedis(r, metric, desc, limit, d), () -> null);
        if (items == null) {
            items = fromDatabase(metric, desc, limit, d);
        }
        return new RankResult(d, metric, desc, items);
    }

    /** 查自选股等场景用：取一批代码在最近交易日的快照，查不到的代码不返回 */
    public Map<String, Snapshot> latestSnapshots(Collection<String> symbols) {
        LocalDate d = latestTradeDate();
        if (d == null || symbols.isEmpty()) {
            return Map.of();
        }
        Map<String, Snapshot> fromCache = redisGuard.call(r -> {
            if (!Boolean.TRUE.equals(r.hasKey(RedisKeys.rankInfo(d)))) {
                rebuild(d);
            }
            List<Object> values = r.opsForHash().multiGet(RedisKeys.rankInfo(d), new ArrayList<>(symbols));
            Map<String, Snapshot> m = new LinkedHashMap<>();
            for (Object v : values) {
                if (v != null) {
                    Snapshot s = cacheClient.decode(v.toString(), Snapshot.class);
                    m.put(s.symbol(), s);
                }
            }
            return m;
        }, () -> null);
        if (fromCache != null) {
            return fromCache;
        }
        Map<String, Snapshot> m = new LinkedHashMap<>();
        snapshots(d).stream().filter(s -> symbols.contains(s.symbol())).forEach(s -> m.put(s.symbol(), s));
        return m;
    }

    /**
     * 重建某个交易日的排行。先写临时 key，再在 MULTI/EXEC 里 RENAME 覆盖正式 key：
     * 读请求要么看到完整的旧排行，要么看到完整的新排行。
     * 并发重建也没关系：结果相同，最后一次 RENAME 生效。
     */
    public void rebuild(LocalDate date) {
        List<Snapshot> snaps = snapshots(date);
        if (snaps.isEmpty()) {
            return;
        }
        String changeKey = RedisKeys.rank(RankMetric.CHANGE.key(), date);
        String volumeKey = RedisKeys.rank(RankMetric.VOLUME.key(), date);
        String infoKey = RedisKeys.rankInfo(date);
        Set<ZSetOperations.TypedTuple<String>> change = new java.util.HashSet<>();
        Set<ZSetOperations.TypedTuple<String>> volume = new java.util.HashSet<>();
        Map<String, String> info = new LinkedHashMap<>();
        for (Snapshot s : snaps) {
            if (s.changePct() != null) {
                change.add(ZSetOperations.TypedTuple.of(s.symbol(), s.changePct().doubleValue()));
            }
            volume.add(ZSetOperations.TypedTuple.of(s.symbol(), s.volume().doubleValue()));
            info.put(s.symbol(), cacheClient.encode(s));
        }
        redisGuard.run(r -> {
            String suffix = ":tmp";
            r.delete(List.of(changeKey + suffix, volumeKey + suffix, infoKey + suffix));
            if (!change.isEmpty()) {
                r.opsForZSet().add(changeKey + suffix, change);
            }
            r.opsForZSet().add(volumeKey + suffix, volume);
            r.opsForHash().putAll(infoKey + suffix, info);
            r.execute(new SessionCallback<List<Object>>() {
                @Override
                @SuppressWarnings({"unchecked", "rawtypes"})
                public List<Object> execute(RedisOperations ops) throws DataAccessException {
                    ops.multi();
                    if (!change.isEmpty()) {
                        ops.rename(changeKey + suffix, changeKey);
                        ops.expire(changeKey, rankTtl);
                    }
                    ops.rename(volumeKey + suffix, volumeKey);
                    ops.expire(volumeKey, rankTtl);
                    ops.rename(infoKey + suffix, infoKey);
                    ops.expire(infoKey, rankTtl);
                    return ops.exec();
                }
            });
            LocalDate latest = dailyMapper.selectMaxTradeDate();
            if (latest != null) {
                r.opsForValue().set(RedisKeys.RANK_LATEST_DATE, latest.toString(), rankTtl);
            }
        }, "rebuild rank " + date);
        log.info("rank rebuilt for {}: {} stocks", date, snaps.size());
    }

    public LocalDate latestTradeDate() {
        String cached = redisGuard.call(r -> r.opsForValue().get(RedisKeys.RANK_LATEST_DATE), () -> null);
        return cached != null ? LocalDate.parse(cached) : dailyMapper.selectMaxTradeDate();
    }

    private List<RankItem> fromRedis(org.springframework.data.redis.core.StringRedisTemplate r,
                                     RankMetric metric, boolean desc, int limit, LocalDate d) {
        String key = RedisKeys.rank(metric.key(), d);
        if (!Boolean.TRUE.equals(r.hasKey(key))) {
            rebuild(d);
        }
        Set<String> members = desc
                ? r.opsForZSet().reverseRange(key, 0, limit - 1)
                : r.opsForZSet().range(key, 0, limit - 1);
        if (members == null || members.isEmpty()) {
            return List.of();
        }
        List<Object> infos = r.opsForHash().multiGet(RedisKeys.rankInfo(d), new ArrayList<>(members));
        List<RankItem> items = new ArrayList<>();
        int rank = 1;
        for (Object v : infos) {
            if (v != null) {
                items.add(toItem(rank++, cacheClient.decode(v.toString(), Snapshot.class)));
            }
        }
        return items;
    }

    private List<RankItem> fromDatabase(RankMetric metric, boolean desc, int limit, LocalDate d) {
        Function<Snapshot, BigDecimal> score = metric == RankMetric.CHANGE
                ? Snapshot::changePct
                : s -> BigDecimal.valueOf(s.volume());
        Comparator<Snapshot> cmp = Comparator.comparing(score);
        List<Snapshot> sorted = snapshots(d).stream()
                .filter(s -> score.apply(s) != null)
                .sorted(desc ? cmp.reversed() : cmp)
                .limit(limit)
                .toList();
        List<RankItem> items = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            items.add(toItem(i + 1, sorted.get(i)));
        }
        return items;
    }

    private List<Snapshot> snapshots(LocalDate d) {
        List<DayChangeRow> rows = dailyMapper.selectDayChanges(d);
        return rows.stream()
                .map(r -> new Snapshot(r.getSymbol(), r.getName(), d, r.getClosePrice(),
                        PriceMath.changePct(r.getClosePrice(), r.getPrevClose(), r.getSplitRatio()),
                        r.getVolume()))
                .filter(s -> Objects.nonNull(s.close()))
                .toList();
    }

    private static RankItem toItem(int rank, Snapshot s) {
        return new RankItem(rank, s.symbol(), s.name(), s.close(), s.changePct(), s.volume());
    }
}
