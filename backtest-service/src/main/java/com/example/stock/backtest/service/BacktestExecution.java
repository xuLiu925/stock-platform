package com.example.stock.backtest.service;

import com.example.stock.backtest.entity.BacktestReport;
import com.example.stock.backtest.entity.BacktestTask;
import com.example.stock.backtest.mapper.BacktestReportMapper;
import com.example.stock.backtest.mapper.BacktestTaskMapper;
import com.example.stock.backtest.config.BacktestProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 消费一条回测消息：领取任务 → 执行 → 写报告。
 * <p>
 * RocketMQ 保证“至少投递一次”，同一个任务可能收到多次（生产者重试、消费超时、重平衡）。
 * 这里不依赖消息去重，而是靠数据库里的任务状态做幂等：
 * <ul>
 *   <li>已经 SUCCESS / FAILED：直接确认消息，什么都不做；</li>
 *   <li>PENDING：条件更新领取，抢到的才执行；</li>
 *   <li>RUNNING 且未超过租约：别人正在执行，抛异常让消息稍后重试（如果对方挂了，租约到期后就能接手）。</li>
 * </ul>
 */
@Slf4j
@Service
public class BacktestExecution {

    private final BacktestTaskMapper taskMapper;
    private final BacktestReportMapper reportMapper;
    private final BacktestRunner runner;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final BacktestProperties.Backtest cfg;

    public BacktestExecution(BacktestTaskMapper taskMapper, BacktestReportMapper reportMapper, BacktestRunner runner,
                             TransactionTemplate tx, Clock clock, BacktestProperties props) {
        this.taskMapper = taskMapper;
        this.reportMapper = reportMapper;
        this.runner = runner;
        this.tx = tx;
        this.clock = clock;
        this.cfg = props.backtest();
    }

    /**
     * @throws RetryLaterException 需要 RocketMQ 稍后重投
     */
    public void handle(long taskId, int reconsumeTimes) {
        BacktestTask task = taskMapper.selectById(taskId);
        if (task == null) {
            // 事务消息保证了任务先于消息存在，正常不会走到这里
            log.error("backtest task {} not found, drop message", taskId);
            return;
        }
        if (task.isTerminal()) {
            log.info("backtest task {} already {}, duplicate message ignored", taskId, task.getStatus());
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (taskMapper.claim(taskId, now, now.minus(cfg.runningLease())) == 0) {
            throw new RetryLaterException("backtest task " + taskId + " is running elsewhere (lease "
                    + cfg.runningLease() + "), retry later");
        }
        int attempt = taskMapper.selectById(taskId).getAttempts();
        log.info("backtest task {} claimed, attempt {} (reconsumeTimes={})", taskId, attempt, reconsumeTimes);

        BacktestReport report;
        try {
            report = runner.run(task);
        } catch (RuntimeException e) {
            String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
            if (BacktestRunner.isPermanent(e)) {
                taskMapper.finish(taskId, attempt, BacktestTask.FAILED, truncate(msg), LocalDateTime.now(clock));
                log.warn("backtest task {} failed permanently: {}", taskId, msg);
                return;
            }
            taskMapper.release(taskId, attempt, truncate(msg));
            log.warn("backtest task {} attempt {} failed, will retry: {}", taskId, attempt, msg);
            throw new RetryLaterException("backtest task " + taskId + " failed: " + msg, e);
        }

        Boolean saved = tx.execute(status -> {
            try {
                reportMapper.insert(report);
            } catch (DuplicateKeyException e) {
                status.setRollbackOnly();
                return false;
            }
            if (taskMapper.finish(taskId, attempt, BacktestTask.SUCCESS, null, LocalDateTime.now(clock)) == 0) {
                // 执行期间任务被别人接手了（超过租约），这次的结果作废
                status.setRollbackOnly();
                return false;
            }
            return true;
        });
        if (Boolean.TRUE.equals(saved)) {
            log.info("backtest task {} done in {} ms, total return {}", taskId, report.getElapsedMs(), report.getTotalReturn());
        } else {
            log.warn("backtest task {} attempt {} was superseded, result discarded", taskId, attempt);
        }
    }

    /** 重试次数用完、消息进入死信队列后调用 */
    public void handleDeadLetter(long taskId) {
        int n = taskMapper.failFromDlq(taskId, LocalDateTime.now(clock));
        log.error("backtest task {} moved to DLQ, marked FAILED (updated={})", taskId, n);
    }

    private static String truncate(String s) {
        return s.length() <= 1000 ? s : s.substring(0, 1000);
    }

    public static class RetryLaterException extends RuntimeException {
        public RetryLaterException(String message) {
            super(message);
        }

        public RetryLaterException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
