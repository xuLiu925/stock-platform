package com.example.stock.common.tracing;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

/**
 * 给 XXL-JOB 任务开一个根 span。
 * <p>
 * 调度中心是通过执行器自己的 Netty 端口回调任务的，不经过 Spring MVC，没有现成的观测，
 * 任务里提交到线程池的每只股票、发出的每条消息都会各自成为一条链路（20 只股票就是 20 条）。
 * 包一层 Observation 后，一次调度就是一条链路：job → 线程池任务 → 发消息 → 行情服务消费，按 traceId 能查到整次采集。
 */
public final class JobObservations {

    private JobObservations() {
    }

    public static void observe(ObservationRegistry registry, String jobName, Runnable job) {
        Observation.createNotStarted("xxl.job", registry)
                .contextualName("job " + jobName)
                .lowCardinalityKeyValue("job", jobName)
                .observe(job);
    }
}
