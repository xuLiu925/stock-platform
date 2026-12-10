-- 第 5 阶段：公告服务拆出后有了自己的执行器 filing-service（端口 9998，调度中心经反向隧道 127.0.0.1:29998 回调）。
-- 新建执行器，把公告同步任务（id 3）从 stock-app 执行器移过去。可重复执行；token 由 split_filing_executor.sh 从 .env 填入。
INSERT IGNORE INTO `xxl_job_group`(`id`, `app_name`, `name`, `address_type`, `address_list`, `access_token`, `update_time`)
VALUES (2, 'filing-service', '公告服务执行器', 0, NULL, '__ACCESS_TOKEN__', now());
UPDATE `xxl_job_info` SET `job_group` = 2, `update_time` = now() WHERE `id` = 3 AND `executor_handler` = 'filingSyncJob';
