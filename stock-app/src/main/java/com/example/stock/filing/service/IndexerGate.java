package com.example.stock.filing.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 索引消费的暂停开关（“停写”）。两个用途：
 * 1. 重建索引、切换别名期间不让新数据写进旧索引；
 * 2. 问答实测时让出 CPU（向量化和大模型在同一台机器上抢 CPU，问答会超时）。
 * <p>
 * 暂停分两层：消费者停止从 Broker 拉消息（suspend）；已经拉到本地的少量消息在开始处理前等待恢复。
 * 正在处理的公告照常处理完，{@link #awaitIdle} 等它们结束。
 * <p>
 * 只对本实例生效。多实例部署时要用 Redis 之类的共享标志，每个实例各自暂停。
 */
@Slf4j
@Component
public class IndexerGate {

    private final Object lock = new Object();
    private volatile DefaultMQPushConsumer consumer;
    private boolean paused;
    private int active;

    void bind(DefaultMQPushConsumer consumer) {
        this.consumer = consumer;
    }

    public void pause() {
        synchronized (lock) {
            paused = true;
        }
        if (consumer != null) {
            consumer.suspend();
        }
        log.info("filing indexer paused");
    }

    public void resume() {
        synchronized (lock) {
            paused = false;
            lock.notifyAll();
        }
        if (consumer != null) {
            consumer.resume();
        }
        log.info("filing indexer resumed");
    }

    public record State(boolean paused, int active) {
    }

    public State state() {
        synchronized (lock) {
            return new State(paused, active);
        }
    }

    /** 开始处理一条消息前调用：暂停中就等待恢复 */
    void enter() throws InterruptedException {
        synchronized (lock) {
            while (paused) {
                lock.wait(1000);
            }
            active++;
        }
    }

    void exit() {
        synchronized (lock) {
            active--;
            lock.notifyAll();
        }
    }

    /** 等待正在处理的公告全部结束；超时返回 false */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        synchronized (lock) {
            while (active > 0) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return false;
                }
                lock.wait(Math.min(left, 1000));
            }
            return true;
        }
    }
}
