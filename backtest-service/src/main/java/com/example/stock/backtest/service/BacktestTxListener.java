package com.example.stock.backtest.service;

import com.example.stock.backtest.entity.BacktestTask;
import com.example.stock.backtest.mapper.BacktestTaskMapper;
import com.example.stock.backtest.config.BacktestRuntimeProperties;
import com.example.stock.common.config.RefreshableProperties;
import com.example.stock.backtest.config.BacktestRuntimeProperties.LocalTxFault;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.messaging.Message;

/**
 * 事务消息的本地事务和回查。
 * <pre>
 * 1. 生产者发半消息（Broker 存下来，但消费者看不到）
 * 2. 半消息发送成功后，执行 executeLocalTransaction：插入任务
 * 3. 返回 COMMIT → 消息对消费者可见；ROLLBACK → 消息丢弃
 * 4. 如果第 3 步没有到达 Broker（应用挂了、网络断了、返回 UNKNOWN），
 *    Broker 过一段时间调用 checkLocalTransaction 回查：任务在数据库里就 COMMIT，不在就 ROLLBACK
 * </pre>
 * 结果：“任务写进数据库”和“消息投递给消费者”要么都发生，要么都不发生。
 */
@Slf4j
@RocketMQTransactionListener
public class BacktestTxListener implements RocketMQLocalTransactionListener {

    private final BacktestTaskMapper taskMapper;
    private final ObjectMapper objectMapper;
    private final RefreshableProperties<BacktestRuntimeProperties> runtime;

    public BacktestTxListener(BacktestTaskMapper taskMapper, ObjectMapper objectMapper,
                              RefreshableProperties<BacktestRuntimeProperties> runtime) {
        this.taskMapper = taskMapper;
        this.objectMapper = objectMapper;
        this.runtime = runtime;
    }

    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message msg, Object arg) {
        BacktestTask task = (BacktestTask) arg;
        try {
            faultDelay(LocalTxFault.DELAY_BEFORE_INSERT, task.getId());
            taskMapper.insert(task);
            faultDelay(LocalTxFault.DELAY_AFTER_INSERT, task.getId());
            log.info("backtest task {} inserted, commit message", task.getId());
            return RocketMQLocalTransactionState.COMMIT;
        } catch (DuplicateKeyException e) {
            // 同一个幂等键并发提交：另一个请求已经插入了任务，这条消息不需要
            log.info("backtest task duplicate request {}/{}, rollback message", task.getUserId(), task.getRequestId());
            return RocketMQLocalTransactionState.ROLLBACK;
        } catch (RuntimeException e) {
            log.error("backtest task {} insert failed, rollback message", task.getId(), e);
            return RocketMQLocalTransactionState.ROLLBACK;
        }
    }

    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message msg) {
        long taskId = BacktestMessages.taskId(objectMapper, msg.getPayload());
        boolean exists = taskMapper.selectById(taskId) != null;
        log.warn("transaction check for backtest task {}: {}", taskId, exists ? "COMMIT" : "ROLLBACK");
        return exists ? RocketMQLocalTransactionState.COMMIT : RocketMQLocalTransactionState.ROLLBACK;
    }

    private void faultDelay(LocalTxFault point, long taskId) {
        BacktestRuntimeProperties cfg = runtime.get();   // 开关和时长取自同一份配置
        if (cfg.localTxFault() != point) {
            return;
        }
        Duration delay = cfg.localTxFaultDelay();
        log.warn("FAULT INJECTION: sleeping {} at {} for task {}", delay, point, taskId);
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
