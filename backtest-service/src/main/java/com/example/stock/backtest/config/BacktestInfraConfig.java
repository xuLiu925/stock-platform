package com.example.stock.backtest.config;

import com.example.stock.common.config.RefreshableProperties;
import org.springframework.core.env.Environment;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import com.example.stock.common.tracing.ContextPropagatingThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 回测服务自己的基础设施 Bean（拆分前在单体的 ExecutorConfig 里，和采集线程池放在一起）。
 */
@Slf4j
@Configuration
public class BacktestInfraConfig {

    /**
     * 回测线程池：一个回测任务里的多只股票并行计算。主要是 CPU 计算（拆分后还有一次调行情服务取数据），
     * 线程数按配置（默认 4）；队列满时 CallerRunsPolicy 让消费线程自己算，起到反压作用。
     * 和 RocketMQ 消费线程分开：消费线程只负责“领任务、等结果、写报告”，避免两类任务互相占满线程。
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor backtestExecutor(BacktestProperties props) {
        BacktestProperties.Executor cfg = props.backtest().executor();
        AtomicInteger seq = new AtomicInteger(1);
        // 带上提交线程的追踪上下文（见 ContextPropagatingThreadPoolExecutor）
        return new ContextPropagatingThreadPoolExecutor(cfg.coreSize(), cfg.maxSize(), 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(cfg.queueCapacity()), r -> {
            Thread t = new Thread(r, "backtest-" + seq.getAndIncrement());
            t.setUncaughtExceptionHandler((th, ex) -> log.error("uncaught in {}", th.getName(), ex));
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** 运行时参数：Nacos 改了之后重新绑定、校验通过才替换（见 RefreshableProperties） */
    @Bean
    public RefreshableProperties<BacktestRuntimeProperties> backtestRuntime(Environment env, jakarta.validation.Validator validator) {
        return new RefreshableProperties<>(env, validator, "stock.backtest", BacktestRuntimeProperties.class);
    }
}
