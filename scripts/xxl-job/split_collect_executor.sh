#!/usr/bin/env bash
# 在 R730 的 /data/stock-platform 下执行：新建 collect-service 执行器并把采集任务挂过去（见 split_collect_executor.sql）。
# 令牌从 .env 读取，不会打印。可重复执行。
# 不用 `. ./.env`：.env 里有带空格、没加引号的值（如 SEC_USER_AGENT），当成 shell 脚本执行会出错；只按行取需要的两个变量。
set -euo pipefail
cd "$(dirname "$0")/../.."
env_get() { grep -m1 "^$1=" .env | cut -d= -f2-; }
MYSQL_ROOT_PASSWORD="$(env_get MYSQL_ROOT_PASSWORD)"
XXL_JOB_ACCESS_TOKEN="$(env_get XXL_JOB_ACCESS_TOKEN)"
[[ -n "$MYSQL_ROOT_PASSWORD" && -n "$XXL_JOB_ACCESS_TOKEN" ]] || { echo ".env 缺少 MYSQL_ROOT_PASSWORD 或 XXL_JOB_ACCESS_TOKEN" >&2; exit 1; }
sed "s/__ACCESS_TOKEN__/${XXL_JOB_ACCESS_TOKEN}/" scripts/xxl-job/split_collect_executor.sql \
  | docker compose exec -T -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql mysql -uroot xxl_job
docker compose exec -T -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql mysql -uroot -N xxl_job \
  -e "SELECT i.id, i.executor_handler, g.app_name, i.trigger_status FROM xxl_job_info i JOIN xxl_job_group g ON g.id = i.job_group ORDER BY i.id"
