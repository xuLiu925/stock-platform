#!/usr/bin/env bash
# R730 每日备份 stock 库（不含慢查询测试表），保留 7 天。由 crontab 调用。
set -euo pipefail
cd /data/stock-platform
mkdir -p backups
f="backups/stock-$(date -u +%Y%m%d).sql.gz"
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysqldump -ustock --single-transaction --no-tablespaces \
  --ignore-table=stock.stock_daily_bench --ignore-table=stock.bench_days --ignore-table=stock.bench_stocks stock' \
  | gzip > "$f.tmp" && mv "$f.tmp" "$f"
find backups -name 'stock-*.sql.gz' -mtime +7 -delete
