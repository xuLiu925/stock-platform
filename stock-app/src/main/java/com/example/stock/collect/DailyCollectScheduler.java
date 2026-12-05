package com.example.stock.collect;

import com.example.stock.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 每日定时更新（美东时间收盘后）。默认关闭，stock.collect.schedule.enabled=true 时启用。
 * 单机 @Scheduled 的问题：多实例部署会重复执行、没有失败重试和执行记录，第 2 阶段换成 XXL-JOB。
 */
@Slf4j
@Configuration
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "stock.collect.schedule", name = "enabled", havingValue = "true")
public class DailyCollectScheduler {

    private final CollectService collectService;

    @Scheduled(cron = "${stock.collect.schedule.cron}", zone = "America/New_York")
    public void run() {
        try {
            log.info("scheduled daily collect submitted: {}", collectService.submitDaily());
        } catch (BizException e) {
            log.warn("scheduled daily collect skipped: {}", e.getMessage());
        }
    }
}
