package com.example.stock.collect.job;

import com.example.stock.collect.CollectService;
import com.example.stock.common.BizException;
import com.example.stock.common.tracing.JobObservations;
import io.micrometer.observation.ObservationRegistry;
import com.example.stock.collect.entity.CollectTaskLog;
import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.handler.annotation.XxlJob;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutionException;

/**
 * XXL-JOB 任务。采集批次本身是异步的，但这里要等批次跑完再汇报结果：
 * 否则任务"提交成功"就算成功，调度中心看不到真正的失败，失败重试和告警也就失去意义。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "xxl.job", name = "enabled", havingValue = "true")
public class CollectJobs {

    private final CollectService collectService;
    private final ObservationRegistry observations;

    /** 每日增量（调度中心：美东周一到周五 22:30） */
    @XxlJob("dailyCollectJob")
    public void daily() {
        JobObservations.observe(observations, "dailyCollectJob", () -> run(collectService::submitDaily));
    }

    /** 历史回补（手动触发），任务参数是起始日期，如 2015-01-01；为空则用默认起点 */
    @XxlJob("backfillJob")
    public void backfill() {
        JobObservations.observe(observations, "backfillJob", this::doBackfill);
    }

    private void doBackfill() {
        String param = XxlJobHelper.getJobParam();
        LocalDate start;
        try {
            start = StringUtils.hasText(param) ? LocalDate.parse(param.trim()) : null;
        } catch (RuntimeException e) {
            XxlJobHelper.handleFail("任务参数不是日期（yyyy-MM-dd）: " + param);
            return;
        }
        run(() -> collectService.submitBackfill(start, null));
    }

    private void run(java.util.function.Supplier<CollectService.BatchHandle> submit) {
        CollectService.BatchHandle handle;
        try {
            handle = submit.get();
        } catch (BizException e) {
            XxlJobHelper.handleFail(e.getMessage());   // 已有批次在跑 / Redis 不可用
            return;
        }
        CollectService.BatchSubmitted info = handle.info();
        XxlJobHelper.log("batch {} submitted: {} tasks, {} skipped, end={}",
                info.batchId(), info.submitted(), info.skipped(), info.rangeEnd());
        try {
            handle.done().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();   // 调度中心判定超时或手动终止时会中断任务线程
            XxlJobHelper.handleFail("interrupted, batch " + info.batchId() + " continues in background");
            return;
        } catch (ExecutionException e) {
            XxlJobHelper.log(e);
        }

        List<CollectTaskLog> logs = collectService.listBatch(info.batchId());
        long failed = logs.stream().filter(t -> "FAILED".equals(t.getStatus())).count();
        long success = logs.stream().filter(t -> "SUCCESS".equals(t.getStatus())).count();
        for (CollectTaskLog t : logs) {
            if ("FAILED".equals(t.getStatus()) || t.getErrorMsg() != null) {
                XxlJobHelper.log("{} {}: {}", t.getSymbol(), t.getStatus(), t.getErrorMsg());
            }
        }
        String summary = "batch " + info.batchId() + ": " + success + " success, " + failed + " failed, "
                + info.skipped() + " skipped";
        if (failed > 0) {
            XxlJobHelper.handleFail(summary);
        } else {
            XxlJobHelper.handleSuccess(summary);
        }
    }
}
