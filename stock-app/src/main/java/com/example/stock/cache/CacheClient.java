package com.example.stock.cache;

import com.example.stock.config.StockProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Cache-Aside 读缓存：先读 Redis，未命中再查数据库并写回。处理了三个经典问题：
 * <ul>
 *   <li>缓存击穿（热点 key 过期瞬间大量请求打到数据库）：只有拿到互斥锁的线程查库重建，其他线程短暂等待后重读缓存；</li>
 *   <li>缓存雪崩（大量 key 同时过期）：过期时间加随机抖动；</li>
 *   <li>缓存穿透（查不存在的数据）：空结果也缓存一个短时间的空标记。</li>
 * </ul>
 * Redis 不可用时直接执行 loader（降级为查数据库），不影响接口可用性。
 * <p>
 * 互斥锁是手写的 SET NX PX + Lua 校验删除（采集批次锁用的是 Redisson，两种写法都有）：
 * value 是随机 token，删除前校验 token，避免锁过期后误删别人的锁。
 */
@Slf4j
@Component
public class CacheClient {

    private static final String NULL_MARKER = "__NULL__";
    private static final RedisScript<Long> UNLOCK = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);
    private static final int WAIT_RETRIES = 20;
    private static final long WAIT_MILLIS = 50;

    private final StringRedisTemplate redis;
    private final RedisGuard guard;
    private final ObjectMapper objectMapper;
    private final StockProperties.Cache cfg;

    public CacheClient(StringRedisTemplate redis, RedisGuard guard, ObjectMapper objectMapper, StockProperties props) {
        this.redis = redis;
        this.guard = guard;
        this.objectMapper = objectMapper;
        this.cfg = props.cache();
    }

    public <T> T getOrLoad(String key, TypeReference<T> type, Duration ttl, Supplier<T> loader) {
        if (!guard.available()) {
            return loader.get();
        }
        boolean[] loaded = {false};
        Object[] result = {null};
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return decode(cached, type);
            }
            String lockKey = RedisKeys.mutex(key);
            String token = UUID.randomUUID().toString();
            for (int i = 0; i < WAIT_RETRIES; i++) {
                if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lockKey, token, cfg.rebuildLockTtl()))) {
                    try {
                        // 双重检查：等锁期间可能已经有别的线程重建好了
                        cached = redis.opsForValue().get(key);
                        if (cached != null) {
                            return decode(cached, type);
                        }
                        log.info("cache rebuild: {}", key);
                        T data = loader.get();
                        loaded[0] = true;
                        result[0] = data;
                        if (data == null) {
                            redis.opsForValue().set(key, NULL_MARKER, cfg.nullTtl());
                        } else {
                            redis.opsForValue().set(key, encode(data), withJitter(ttl));
                        }
                        return data;
                    } finally {
                        redis.execute(UNLOCK, List.of(lockKey), token);
                    }
                }
                sleep();
                cached = redis.opsForValue().get(key);
                if (cached != null) {
                    return decode(cached, type);
                }
            }
            log.warn("cache rebuild wait timed out, loading directly: {}", key);
            return loader.get();
        } catch (DataAccessException e) {
            guard.markDown(e);
            @SuppressWarnings("unchecked")
            T data = loaded[0] ? (T) result[0] : loader.get();
            return data;
        }
    }

    /** 过期时间加 0 ~ jitter 的随机值，避免同一批写入的 key 同时过期 */
    public Duration withJitter(Duration ttl) {
        long jitter = cfg.ttlJitter().toMillis();
        return jitter <= 0 ? ttl : ttl.plusMillis(ThreadLocalRandom.current().nextLong(jitter));
    }

    public String encode(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cache encode failed", e);
        }
    }

    public <T> T decode(String json, TypeReference<T> type) {
        if (NULL_MARKER.equals(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cache decode failed", e);
        }
    }

    public <T> T decode(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cache decode failed", e);
        }
    }

    private static void sleep() {
        try {
            Thread.sleep(WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for cache rebuild", e);
        }
    }
}
