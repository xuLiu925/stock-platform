#!/usr/bin/env bash
# 在 R730 的 /data/stock-platform 下执行：创建 xxl_job 库、专用账号 xxljob（只能访问 xxl_job 库），导入表结构和初始数据。
# 密码和令牌从 .env 读取，不会打印。库已存在时直接退出，不会覆盖。
set -euo pipefail
cd "$(dirname "$0")/../.."
# 不用 `. ./.env`：.env 里有带空格、没加引号的值（如 SEC_USER_AGENT），当成 shell 脚本执行会出错；只按行取需要的变量
env_get() { grep -m1 "^$1=" .env | cut -d= -f2-; }
MYSQL_ROOT_PASSWORD="$(env_get MYSQL_ROOT_PASSWORD)"
XXL_JOB_ACCESS_TOKEN="$(env_get XXL_JOB_ACCESS_TOKEN)"
XXL_JOB_DB_PASSWORD="$(env_get XXL_JOB_DB_PASSWORD)"

root_sql() {
  docker compose exec -T -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql mysql -uroot "$@"
}

if [[ -n "$(root_sql -N -e "SHOW DATABASES LIKE 'xxl_job'")" ]]; then
  echo "xxl_job 库已存在，跳过"; exit 0
fi

sed "s/__ACCESS_TOKEN__/${XXL_JOB_ACCESS_TOKEN}/" scripts/xxl-job/init.sql | root_sql
root_sql <<SQL
CREATE USER IF NOT EXISTS 'xxljob'@'%' IDENTIFIED BY '${XXL_JOB_DB_PASSWORD}';
GRANT ALL PRIVILEGES ON xxl_job.* TO 'xxljob'@'%';
SQL
echo "xxl_job 初始化完成：$(root_sql -N -e 'SELECT COUNT(*) FROM xxl_job.xxl_job_info') 个任务"
