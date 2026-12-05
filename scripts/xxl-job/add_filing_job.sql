-- 第 4 阶段：公告同步任务。美东时间每天 23:00（在 22:30 的日线采集之后），阻塞策略丢弃后续，超时 2 小时。
-- 和 init.sql 一样插入为停止状态，部署后在界面上点“启动”。可重复执行。
INSERT IGNORE INTO `xxl_job_info`(`id`, `job_group`, `name`, `add_time`, `update_time`, `author`, `alarm_email`,
                           `schedule_type`, `schedule_conf`, `misfire_strategy`, `executor_route_strategy`,
                           `executor_handler`, `executor_param`, `executor_block_strategy`, `executor_timeout`,
                           `executor_fail_retry_count`, `glue_type`, `glue_source`, `glue_remark`, `glue_updatetime`,
                           `child_jobid`, `trigger_status`)
VALUES (3, 1, 'SEC 公告同步（参数可选：起始日期）', now(), now(), 'stock-platform', '', 'CRON', '0 0 23 * * ?',
        'FIRE_ONCE_NOW', 'FIRST', 'filingSyncJob', '', 'DISCARD_LATER', 7200, 0, 'BEAN', '', '', now(), '', 0);
