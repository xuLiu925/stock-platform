package com.example.stock.common.tracing;

import io.micrometer.context.ContextSnapshotFactory;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 提交任务时把当前线程的上下文（链路追踪的当前 span、日志 MDC 里的 traceId）一起带到线程池的工作线程里。
 * <p>
 * 为什么需要：追踪上下文存在 ThreadLocal 里，任务换了线程就丢了。采集接口把 20 只股票交给线程池并行处理，
 * 不处理的话，工作线程里发的 RocketMQ 消息都会变成新的链路，和触发它的那个 HTTP 请求连不起来。
 * <p>
 * 做法：execute 时用 Micrometer 的 context-propagation 给当前线程的上下文拍个快照，任务执行前恢复、执行后清理
 * （清理很重要：线程池的线程会复用，不清理的话下一个任务会带着上一个任务的 traceId）。
 * submit / invokeAll 最终都会调用 execute，所以只覆盖这一个方法；CallerRunsPolicy 在提交线程里执行，本来就有上下文。
 * 继承 ThreadPoolExecutor 而不是包装成 ExecutorService，是为了不改动注入它的地方（类型仍是 ThreadPoolExecutor）。
 */
public class ContextPropagatingThreadPoolExecutor extends ThreadPoolExecutor {

    private static final ContextSnapshotFactory SNAPSHOTS = ContextSnapshotFactory.builder().build();

    public ContextPropagatingThreadPoolExecutor(int core, int max, long keepAlive, TimeUnit unit,
                                                BlockingQueue<Runnable> queue, ThreadFactory factory,
                                                RejectedExecutionHandler handler) {
        super(core, max, keepAlive, unit, queue, factory, handler);
    }

    @Override
    public void execute(Runnable command) {
        super.execute(SNAPSHOTS.captureAll().wrap(command));
    }
}
