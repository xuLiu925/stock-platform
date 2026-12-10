package com.example.stock.filing.config;

import com.example.stock.common.config.RefreshableProperties;
import org.springframework.core.env.Environment;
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
 * 公告服务自己的基础设施 Bean（拆分前在单体的 ExecutorConfig、RedisConfig 里，和行情、回测共用一个文件）。
 */
@Slf4j
@Configuration
public class FilingInfraConfig {

    /**
     * 公告同步：单线程、队列长度 1。同步受 SEC 限流约束，并行没有意义；
     * 另外还有 Redis 锁保证同一时间只有一个同步，这里的 AbortPolicy 只是兜底。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor filingSyncExecutor() {
        AtomicInteger seq = new AtomicInteger(1);
        // 带上提交线程的追踪上下文（见 ContextPropagatingThreadPoolExecutor）
        return new ContextPropagatingThreadPoolExecutor(1, 1, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), r -> {
            Thread t = new Thread(r, "filing-sync-" + seq.getAndIncrement());
            t.setUncaughtExceptionHandler((th, ex) -> log.error("uncaught in {}", th.getName(), ex));
            return t;
        }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * 公告同步的分布式锁（锁的 key 是 lock:filing-sync，和单体时一样）。
     * 懒初始化：Redis 暂时不可用时服务也能启动，第一次用锁时才连接。
     */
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

    /** 运行时参数：Nacos 改了之后重新绑定、校验通过才替换（见 RefreshableProperties） */
    @Bean
    public RefreshableProperties<RagRuntimeProperties> ragRuntime(Environment env, jakarta.validation.Validator validator) {
        return new RefreshableProperties<>(env, validator, "stock.rag", RagRuntimeProperties.class);
    }
}
