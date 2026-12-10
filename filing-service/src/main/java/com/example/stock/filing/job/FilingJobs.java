package com.example.stock.filing.job;

import com.example.stock.common.BizException;
import com.example.stock.common.tracing.JobObservations;
import io.micrometer.observation.ObservationRegistry;
import com.example.stock.filing.service.FilingSyncService;
import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.handler.annotation.XxlJob;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "xxl.job", name = "enabled", havingValue = "true")
public class FilingJobs {

    private final FilingSyncService syncService;
    private final ObservationRegistry observations;

    /**
     * 公告同步（调度中心：美东每天 23:00）：抓新公告，再补发卡在 FETCHED 的索引消息。
     * 参数可选：起始日期 yyyy-MM-dd，默认最近 lookback-days 天。
     */
    @XxlJob("filingSyncJob")
    public void sync() {
        JobObservations.observe(observations, "filingSyncJob", this::doSync);
    }

    private void doSync() {
        String param = XxlJobHelper.getJobParam();
        LocalDate since;
        try {
            since = StringUtils.hasText(param) ? LocalDate.parse(param.trim()) : null;
        } catch (RuntimeException e) {
            XxlJobHelper.handleFail("任务参数不是日期（yyyy-MM-dd）: " + param);
            return;
        }
        FilingSyncService.SyncSummary s;
        try {
            s = syncService.syncNow(null, since);
        } catch (BizException e) {
            XxlJobHelper.handleFail(e.getMessage());
            return;
        }
        s.symbols().stream().filter(r -> r.error() != null || r.failed() > 0)
                .forEach(r -> XxlJobHelper.log("{}: failed={} error={}", r.symbol(), r.failed(), r.error()));
        int resent = syncService.resendStale();
        String summary = "since " + s.since() + ": added " + s.added() + ", failed " + s.failed() + ", resent " + resent;
        boolean listFailed = s.symbols().stream().anyMatch(r -> r.error() != null);
        if (s.failed() > 0 || listFailed) {
            XxlJobHelper.handleFail(summary);
        } else {
            XxlJobHelper.handleSuccess(summary);
        }
    }
}
