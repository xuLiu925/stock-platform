package com.example.stock.cache;

import java.time.LocalDate;

/**
 * 所有 Redis key 集中定义，统一前缀 sp:（stock-platform），避免和同一个 Redis 里的其他数据冲突，也方便排查。
 */
public final class RedisKeys {

    private RedisKeys() {
    }

    /** HASH：symbol -> Stock JSON。也是"合法代码集合"，用来挡住缓存穿透 */
    public static final String STOCKS = "sp:stocks";

    /** 采集批次分布式锁（Redisson） */
    public static final String COLLECT_LOCK = "sp:lock:collect";

    /** 最近一个有行情的交易日 */
    public static final String RANK_LATEST_DATE = "sp:rank:latest";

    /** STRING：某只股票日线缓存的版本号，采集写入后 INCR，旧版本的缓存自然失效 */
    public static String dailyVersion(long stockId) {
        return "sp:daily:ver:" + stockId;
    }

    public static String dailyPage(long stockId, String version, LocalDate start, LocalDate end, int page, int size) {
        return "sp:daily:" + stockId + ":v" + version + ":" + start + ":" + end + ":" + page + ":" + size;
    }

    /** 缓存重建互斥锁 */
    public static String mutex(String key) {
        return "sp:mutex:" + key;
    }

    /** ZSET：member=symbol，score=涨跌幅 / 成交量 */
    public static String rank(String metric, LocalDate date) {
        return "sp:rank:" + metric + ":" + date;
    }

    /** HASH：symbol -> 当日行情快照 JSON（排行和自选股展示用） */
    public static String rankInfo(LocalDate date) {
        return "sp:rank:info:" + date;
    }

    /** SET：某个用户的自选股代码 */
    public static String watchlist(long userId) {
        return "sp:watch:" + userId;
    }
}
