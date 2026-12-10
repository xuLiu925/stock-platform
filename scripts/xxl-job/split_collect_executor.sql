-- 第 5 阶段：采集服务拆出后有了自己的执行器 collect-service。它沿用单体原来的端口 9999（反向隧道 127.0.0.1:29999），
-- 单体 stock-app 不再是执行器。新建执行器，把每日采集（id 1）、历史回补（id 2）移过去。
-- 原来的 stock-app 执行器（id 1）不删：保留历史调度日志的归属，以后没有任务挂在上面。
-- 可重复执行；token 由 split_collect_executor.sh 从 .env 填入。
INSERT IGNORE INTO `xxl_job_group`(`id`, `app_name`, `name`, `address_type`, `address_list`, `access_token`, `update_time`)
VALUES (3, 'collect-service', '采集服务执行器', 0, NULL, '__ACCESS_TOKEN__', now());
UPDATE `xxl_job_info` SET `job_group` = 3, `update_time` = now()
WHERE (`id` = 1 AND `executor_handler` = 'dailyCollectJob') OR (`id` = 2 AND `executor_handler` = 'backfillJob');
