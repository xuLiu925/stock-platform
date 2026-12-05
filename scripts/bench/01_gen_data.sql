-- 慢查询测试数据：5000 只虚拟股票 × 约 1000 个交易日 ≈ 500 万行，写入独立的 stock_daily_bench 表，
-- 不污染真实数据。初始只建主键，不建 (stock_id, trade_date) 索引，用来演示"没有索引时有多慢"。
--
-- 在 R730 的 /data/stock-platform 下执行（密码取自容器环境变量，不会出现在命令行里）：
--   docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -ustock stock' < scripts/bench/01_gen_data.sql

DROP TABLE IF EXISTS stock_daily_bench;
CREATE TABLE stock_daily_bench (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    stock_id     BIGINT UNSIGNED NOT NULL,
    trade_date   DATE            NOT NULL,
    open_price   DECIMAL(14, 4)  NOT NULL,
    high_price   DECIMAL(14, 4)  NOT NULL,
    low_price    DECIMAL(14, 4)  NOT NULL,
    close_price  DECIMAL(14, 4)  NOT NULL,
    volume       BIGINT UNSIGNED NOT NULL,
    source       VARCHAR(16)     NOT NULL,
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 辅助表：交易日（2022-01-03 起的工作日，取 1000 天）和股票编号 1..5000
DROP TABLE IF EXISTS bench_days;
DROP TABLE IF EXISTS bench_stocks;
CREATE TABLE bench_days (d DATE PRIMARY KEY);
CREATE TABLE bench_stocks (stock_id INT PRIMARY KEY);

SET SESSION cte_max_recursion_depth = 10000;

INSERT INTO bench_days (d)
WITH RECURSIVE seq (n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM seq WHERE n < 1399)
SELECT DATE_ADD('2022-01-03', INTERVAL n DAY) FROM seq
WHERE WEEKDAY(DATE_ADD('2022-01-03', INTERVAL n DAY)) < 5
ORDER BY 1 LIMIT 1000;

INSERT INTO bench_stocks (stock_id)
WITH RECURSIVE seq (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 5000)
SELECT n FROM seq;

-- 按交易日顺序插入（每天所有股票），和真实采集的写入顺序一致：
-- 同一只股票的数据分散在整张表里，没有索引时只能全表扫描。
-- 价格用 stock_id 和日期算出一个确定的伪随机数，保证可重复。
INSERT INTO stock_daily_bench (stock_id, trade_date, open_price, high_price, low_price, close_price, volume, source)
SELECT s.stock_id, d.d,
       p.base, p.base * 1.02, p.base * 0.98, p.base * 1.005,
       100000 + (s.stock_id * 7919 + DATEDIFF(d.d, '2022-01-01') * 104729) % 9000000,
       'bench'
FROM bench_days d
CROSS JOIN bench_stocks s
CROSS JOIN LATERAL (
    SELECT ROUND(10 + (s.stock_id % 500) + 5 * SIN(DATEDIFF(d.d, '2022-01-01') / 20 + s.stock_id), 4) AS base
) p
ORDER BY d.d, s.stock_id;

ANALYZE TABLE stock_daily_bench;

SELECT COUNT(*) AS total_rows FROM stock_daily_bench;
SELECT ROUND((data_length + index_length) / 1024 / 1024) AS size_mb
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name = 'stock_daily_bench';
