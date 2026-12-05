package com.example.stock.datasource;

import java.time.Duration;

/**
 * 最简单的间隔限流：任意两次 acquire 之间至少间隔 interval。多线程共享一个实例。
 * <p>
 * 只在锁内计算"我该在哪个时间点执行"，sleep 放在锁外，避免持锁睡眠拖住其他线程的计算。
 * 单机够用；拆成多实例后需要换成 Redis 等分布式限流（第 2 阶段）。
 */
public class RateLimiter {

    private final long intervalNanos;
    private long nextAt = 0L;

    public RateLimiter(Duration interval) {
        this.intervalNanos = interval.toNanos();
    }

    public void acquire() {
        long waitNanos;
        synchronized (this) {
            long now = System.nanoTime();
            long start = Math.max(now, nextAt);
            nextAt = start + intervalNanos;
            waitNanos = start - now;
        }
        if (waitNanos > 0) {
            try {
                Thread.sleep(waitNanos / 1_000_000, (int) (waitNanos % 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while rate limiting", e);
            }
        }
    }
}
