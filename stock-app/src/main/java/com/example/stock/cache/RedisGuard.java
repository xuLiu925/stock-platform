package com.example.stock.cache;

import com.example.stock.config.StockProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Redis 降级保护：Redis 出错时执行兜底逻辑（通常是直接查数据库），并在一段时间内跳过 Redis。
 * <p>
 * 为什么要"熔断"一段时间：Redis 挂了以后每次访问都要等到超时（500ms）才失败，
 * 如果每个请求都去试一次，接口整体就慢了 500ms。打开熔断后直接走数据库，过一段时间再试探。
 */
@Slf4j
@Component
public class RedisGuard {

    private final StringRedisTemplate redis;
    private final long openMillis;
    private volatile long openUntil = 0L;
    /** 是否处于降级状态（用于在恢复时打一条日志） */
    private volatile boolean degraded = false;

    public RedisGuard(StringRedisTemplate redis, StockProperties props) {
        this.redis = redis;
        this.openMillis = props.cache().breakerOpen().toMillis();
    }

    public boolean available() {
        return System.currentTimeMillis() >= openUntil;
    }

    public <T> T call(Function<StringRedisTemplate, T> op, Supplier<T> fallback) {
        if (!available()) {
            return fallback.get();
        }
        try {
            T result = op.apply(redis);
            recovered();
            return result;
        } catch (DataAccessException e) {
            markDown(e);
            return fallback.get();
        }
    }

    public void run(Consumer<StringRedisTemplate> op, String what) {
        if (!available()) {
            log.warn("redis unavailable, skipped: {}", what);
            return;
        }
        try {
            op.accept(redis);
            recovered();
        } catch (DataAccessException e) {
            markDown(e);
            log.warn("redis op failed, skipped: {}", what);
        }
    }

    public void markDown(Exception e) {
        openUntil = System.currentTimeMillis() + openMillis;
        if (!degraded) {
            degraded = true;
            log.warn("redis unavailable, falling back to database: {}", e.toString());
        }
    }

    private void recovered() {
        if (degraded) {
            degraded = false;
            log.info("redis recovered, cache enabled again");
        }
    }
}
