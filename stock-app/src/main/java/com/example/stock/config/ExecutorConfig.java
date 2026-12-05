package com.example.stock.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Configuration
public class ExecutorConfig {

    /**
     * 采集线程池。手动 new ThreadPoolExecutor 而不用 Executors 工厂方法：
     * newFixedThreadPool 的队列是无界的 LinkedBlockingQueue，任务堆积会 OOM。
     * <p>
     * 线程数为什么只有 4：瓶颈是上游限流（约 1 次/秒），不是 CPU。线程多了只会在限流器前排队，
     * 4 个线程足以让"请求上游"和"写数据库"重叠起来。
     * <p>
     * 拒绝策略 CallerRunsPolicy：队列满时由提交任务的线程自己执行，起到反压作用，不丢任务。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor collectExecutor(StockProperties props) {
        StockProperties.Executor cfg = props.collect().executor();
        return new ThreadPoolExecutor(
                cfg.coreSize(), cfg.maxSize(),
                60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(cfg.queueCapacity()),
                namedThreadFactory("collect-"),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    /**
     * 回测线程池：一个回测任务里的多只股票并行计算。和采集不同，这里主要是 CPU 计算加少量查库，
     * 线程数按配置（默认 4）；队列满时 CallerRunsPolicy 让消费线程自己算，起到反压作用。
     * <p>
     * 和 RocketMQ 消费线程分开：消费线程只负责“领任务、等结果、写报告”，避免两类任务互相占满线程。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor backtestExecutor(StockProperties props) {
        StockProperties.Executor cfg = props.backtest().executor();
        return new ThreadPoolExecutor(
                cfg.coreSize(), cfg.maxSize(),
                60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(cfg.queueCapacity()),
                namedThreadFactory("backtest-"),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    /**
     * 公告同步：单线程、队列长度 1。同步受 SEC 限流约束，并行没有意义；
     * 另外还有 Redis 锁保证同一时间只有一个同步，这里的 AbortPolicy 只是兜底。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor filingSyncExecutor() {
        return new ThreadPoolExecutor(1, 1, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1),
                namedThreadFactory("filing-sync-"), new ThreadPoolExecutor.AbortPolicy());
    }

    /** 延迟双删的第二次删除用。单线程即可：任务只是一条 DEL */
    @Bean(destroyMethod = "shutdown")
    public ScheduledExecutorService cacheEvictScheduler() {
        return Executors.newSingleThreadScheduledExecutor(namedThreadFactory("cache-evict-"));
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    private static ThreadFactory namedThreadFactory(String prefix) {
        AtomicInteger seq = new AtomicInteger(1);
        return r -> {
            Thread t = new Thread(r, prefix + seq.getAndIncrement());
            t.setUncaughtExceptionHandler((th, ex) -> log.error("uncaught in {}", th.getName(), ex));
            return t;
        };
    }
}
