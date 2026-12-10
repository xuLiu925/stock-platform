package com.example.stock.collect.config;

import lombok.extern.slf4j.Slf4j;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import com.example.stock.common.tracing.ContextPropagatingThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 采集服务自己的基础设施 Bean（拆分前在单体的 ExecutorConfig、RedisConfig 里）。
 */
@Slf4j
@Configuration
public class CollectInfraConfig {

    /**
     * 采集线程池。手动 new ThreadPoolExecutor 而不用 Executors 工厂方法：
     * newFixedThreadPool 的队列是无界的 LinkedBlockingQueue，任务堆积会 OOM。
     * <p>
     * 线程数为什么只有 4：瓶颈是上游限流（约 1 次/秒），不是 CPU。线程多了只会在限流器前排队，
     * 4 个线程足以让"请求上游"和"发消息"重叠起来。
     * <p>
     * 拒绝策略 CallerRunsPolicy：队列满时由提交任务的线程自己执行，起到反压作用，不丢任务。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor collectExecutor(CollectProperties props) {
        CollectProperties.Executor cfg = props.collect().executor();
        AtomicInteger seq = new AtomicInteger(1);
        // 带上提交线程的追踪上下文（见 ContextPropagatingThreadPoolExecutor）
        return new ContextPropagatingThreadPoolExecutor(cfg.coreSize(), cfg.maxSize(), 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(cfg.queueCapacity()), r -> {
            Thread t = new Thread(r, "collect-" + seq.getAndIncrement());
            t.setUncaughtExceptionHandler((th, ex) -> log.error("uncaught in {}", th.getName(), ex));
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** Redisson 只用来做“同一时间只有一个采集批次”的分布式锁。懒初始化：Redis 暂时不可用时也能启动 */
    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(RedisProperties redis) {
        Config config = new Config();
        config.setLazyInitialization(true);
        config.setLockWatchdogTimeout(30_000);
        config.useSingleServer()
                .setAddress("redis://" + redis.getHost() + ":" + redis.getPort())
                .setPassword(StringUtils.hasText(redis.getPassword()) ? redis.getPassword() : null)
                .setConnectTimeout(1000)
                .setTimeout(1000)
                .setRetryAttempts(1)
                .setConnectionMinimumIdleSize(1)
                .setConnectionPoolSize(4);
        return Redisson.create(config);
    }
}
