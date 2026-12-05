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
