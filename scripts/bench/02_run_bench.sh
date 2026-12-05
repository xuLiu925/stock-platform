#!/usr/bin/env bash
# 慢查询对比测试。在 R730 的 /data/stock-platform 下执行：bash scripts/bench/02_run_bench.sh
# 先执行 01_gen_data.sql 造数据。结果写到 scripts/bench/results/，只记录实测数字。
#
# 三个阶段：A 无索引 → B 列顺序错误的索引 (trade_date, stock_id) → C 正确的索引 (stock_id, trade_date)
# 另外单独测深分页：LIMIT 大偏移量 vs 记住上一页最后 id（keyset）。
set -euo pipefail
cd "$(dirname "$0")/../.."

OUT_DIR=scripts/bench/results
mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/bench-$(date -u +%Y%m%dT%H%M%SZ).txt"

# 密码从容器自己的环境变量取，不出现在命令行和输出里
sql() {
  docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -ustock stock --table' <<<"$1"
}
# 计时：同一个会话里先预热 1 次，再连续执行 5 次，用 NOW(6) 统计平均/最小/最大毫秒数。
# 时间包含把结果传给容器内 mysql 客户端的开销（本机 socket，很小）。
timeit() {
  local q="$1" body="SET @sum := 0, @min := 999999999999, @max := 0; $1;"
  for _ in 1 2 3 4 5; do
    body+=" SET @t := NOW(6); $q; SET @d := TIMESTAMPDIFF(MICROSECOND, @t, NOW(6));"
    body+=" SET @sum := @sum + @d, @min := IF(@d < @min, @d, @min), @max := IF(@d > @max, @d, @max);"
  done
  body+=" SELECT CONCAT('avg=', ROUND(@sum / 5000, 1), ' ms  min=', ROUND(@min / 1000, 1), ' ms  max=', ROUND(@max / 1000, 1), ' ms');"
  docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -ustock stock -N' <<<"$body" | tail -1
}
run() {  # run <标签> <SQL>
  local label="$1" q="$2"
  echo "--- $label" | tee -a "$OUT"
  echo "$q" | tee -a "$OUT"
  sql "EXPLAIN $q" | tee -a "$OUT"
  echo "耗时（预热后 5 次）：$(timeit "$q")" | tee -a "$OUT"
  echo | tee -a "$OUT"
}

Q_RANGE="SELECT * FROM stock_daily_bench WHERE stock_id = 4242 AND trade_date BETWEEN '2024-01-01' AND '2024-12-31' ORDER BY trade_date DESC"
Q_LATEST="SELECT MAX(trade_date) FROM stock_daily_bench WHERE stock_id = 4242"

{
  echo "# 慢查询测试结果  $(date -u '+%Y-%m-%d %H:%M UTC')"
  echo "机器：$(lscpu | sed -n 's/^Model name: *//p' | head -1)，$(nproc) 线程，内存 $(free -g | awk '/Mem:/{print $2}') GB"
  echo "说明：MySQL 跑在 Docker 中，innodb_buffer_pool_size=2G，数据已预热（热缓存）；本机同时运行着其他服务"
} | tee "$OUT"
sql "SELECT VERSION() AS mysql_version, (SELECT COUNT(*) FROM stock_daily_bench) AS bench_rows,
     (SELECT ROUND((data_length+index_length)/1024/1024) FROM information_schema.tables
      WHERE table_schema='stock' AND table_name='stock_daily_bench') AS size_mb;" | tee -a "$OUT"
echo | tee -a "$OUT"

# 清理上次留下的索引，回到阶段 A
for idx in idx_date_stock uk_stock_date; do
  if [[ -n "$(sql "SHOW INDEX FROM stock_daily_bench WHERE Key_name='$idx'")" ]]; then
    sql "ALTER TABLE stock_daily_bench DROP INDEX $idx"
  fi
done

echo "========== 阶段 A：只有主键 ==========" | tee -a "$OUT"
run "A1 单只股票一年日线" "$Q_RANGE"
run "A2 单只股票最新交易日" "$Q_LATEST"

echo "========== 阶段 B：索引 (trade_date, stock_id)，列顺序错误 ==========" | tee -a "$OUT"
sql "ALTER TABLE stock_daily_bench ADD INDEX idx_date_stock (trade_date, stock_id)"
sql "ANALYZE TABLE stock_daily_bench" >/dev/null
run "B1 单只股票一年日线" "$Q_RANGE"
run "B2 单只股票最新交易日" "$Q_LATEST"
sql "ALTER TABLE stock_daily_bench DROP INDEX idx_date_stock"

echo "========== 阶段 C：唯一索引 (stock_id, trade_date)，与正式表一致 ==========" | tee -a "$OUT"
start=$(date +%s)
sql "ALTER TABLE stock_daily_bench ADD UNIQUE INDEX uk_stock_date (stock_id, trade_date)"
echo "建索引耗时：$(( $(date +%s) - start )) s" | tee -a "$OUT"
sql "ANALYZE TABLE stock_daily_bench" >/dev/null
run "C1 单只股票一年日线" "$Q_RANGE"
run "C2 单只股票最新交易日" "$Q_LATEST"

echo "========== 深分页 ==========" | tee -a "$OUT"
LAST_ID=$(sql "SELECT id FROM stock_daily_bench ORDER BY id LIMIT 4000000, 1" | sed -n '4p' | tr -dc '0-9')
run "D1 偏移量分页 LIMIT 4000000, 20" "SELECT * FROM stock_daily_bench ORDER BY id LIMIT 4000000, 20"
run "D2 keyset 分页 WHERE id > 上一页最后 id" "SELECT * FROM stock_daily_bench WHERE id > $LAST_ID ORDER BY id LIMIT 20"

echo "结果已写入 $OUT"
