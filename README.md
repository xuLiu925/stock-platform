# 美股行情分析与策略回测平台

个人练习项目：Java 17 + Spring Boot 3.5 + MyBatis-Plus + MySQL 8，加一个 Python 采集小服务。
当前是**第一版（阶段 1）**：20 只美股的历史回补和每日更新、日线查询、慢查询优化实验。

> 不接实盘、不做自动下单。数据来自免费的非官方接口，仅供学习；回测结果不代表能赚钱。

## 架构

```
本地电脑                                  R730（/data/stock-platform，docker compose）
┌──────────────────────┐   SSH 隧道     ┌──────────────────────────────────────────┐
│ Spring Boot :8080    │ ─────────────▶ │ MySQL 8.0        127.0.0.1:23306          │
│  采集调度（线程池）  │                │ collector (FastAPI) 127.0.0.1:23800       │
│  日线查询接口        │                │   ├─ yahoo  (yfinance，主，含拆股/分红)   │
└──────────────────────┘                │   └─ sina   (AKShare，备用，只有 K 线)    │
                                        └──────────────────────────────────────────┘
```

- 中间件放在服务器上（本地电脑配置有限），端口只绑定 `127.0.0.1`，不对公网开放，本地通过 SSH 隧道访问。
- Python 服务只负责“取数并转成统一格式”，入库、重试、调度都在 Java 端。Java 只依赖 `MarketDataSource` 接口。

## 快速开始

1. **R730 上启动中间件**（首次需要在 `/data/stock-platform/.env` 里设置密码，模板见 `.env.example`）：
   ```bash
   bash scripts/deploy_r730.sh --up      # 在本地 Git Bash 执行：同步文件并 docker compose up
   ```
2. **本地开 SSH 隧道**（保持窗口开着）：
   ```powershell
   ssh -N -L 23306:127.0.0.1:23306 -L 23800:127.0.0.1:23800 jgsupply@100.72.3.82
   ```
3. **本地配置密码**：把 `stock-app/application-local.example.yml` 复制成 `application-local.yml`，填入 `.env` 里的 `MYSQL_PASSWORD`（该文件不进 Git）。
4. **启动应用**（工作目录是 `stock-app/`）：
   ```powershell
   cd stock-app; mvn spring-boot:run
   ```
   Flyway 自动建表，启动时把 `application.yml` 中的股票池写入 `stock` 表。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/collect/backfill?start=2015-01-01&symbols=AAPL,MSFT` | 历史回补，异步执行，立即返回批次号；不传 symbols 表示全部 |
| POST | `/api/collect/daily` | 每日增量：从库里最后一个交易日的下一天开始拉 |
| GET | `/api/collect/batches/{batchId}` | 查看批次中每只股票的状态、条数、重试次数、错误 |
| GET | `/api/stocks` | 股票列表 |
| GET | `/api/stocks/{symbol}/daily?start=&end=&page=1&size=100` | 日线（不复权），倒序分页，默认最近一年，size ≤ 500 |

```bash
curl "localhost:8080/api/stocks/AAPL/daily?start=2020-08-27&end=2020-09-01"
```
```json
{"code":0,"message":"ok","data":{"total":4,"page":1,"size":100,"records":[
  {"tradeDate":"2020-09-01","open":132.7600,"high":134.8000,"low":130.5300,"close":134.1800,"volume":151948100,"changePct":3.98,"source":"yahoo"},
  {"tradeDate":"2020-08-31","open":127.5800,"high":131.0000,"low":126.0000,"close":129.0400,"volume":225702700,"changePct":3.39,"source":"yahoo"},
  {"tradeDate":"2020-08-28","open":504.0500,"high":505.7700,"low":498.3100,"close":499.2300,"volume":46907500,"changePct":-0.16,"source":"yahoo"},
  ...]}}
```
2020-08-31 AAPL 一拆四：价格是原始价，涨跌幅按拆股换算前收盘价，显示真实的 +3.39%，而不是“跌 74%”。

错误码：`40000` 参数错误、`40400` 股票不存在、`40900` 已有采集批次在执行、`50000` 内部错误。

## 表设计

| 表 | 关键设计 |
|---|---|
| `stock` | `uk_symbol`。日线用 `stock_id` 关联而不是存代码：美股会改名（2022 年 FB → META），改名只需改一行 |
| `stock_daily` | **唯一键 `uk_stock_date (stock_id, trade_date)`**，批量 `INSERT ... AS new ON DUPLICATE KEY UPDATE`，重复采集不产生重复行；同时是“单股 + 日期区间”查询的索引。价格 `DECIMAL(14,4)`，`source` 记录来源 |
| `corporate_action` | 拆股、分红，唯一键 `(stock_id, action_date, action_type)`，复权时使用 |
| `collect_task_log` | 每次采集每只股票一行：区间、状态、条数、重试次数、实际数据源、错误信息 |

### 价格口径：统一存不复权原始价

- **新浪**返回原始价；**Yahoo** 的历史价已按拆股调整，采集服务用拆股记录换算回原始价（价格 × 之后所有拆股比例之积）。
  实测换算后两者价格逐笔一致（如 AAPL 2020-08-28 收盘均为 499.23），成交量因各家统计口径略有差异。
- 为什么不存复权价：复权价会随每次新的拆股/分红整体改变，存下来就会过期。原始价写入后永远不变，复权在使用时用 `corporate_action` 计算。
- 两个数据源口径一致，才能互为备用；否则切换数据源会把两种口径混进同一张表。
- Yahoo 把公司分拆也记为“拆股”：PFE 2020-11-17 比例 1.054 实际是 Upjohn 分拆（并入 Viatris）。已核对库中 PFE 价格与新浪原始价一致；按该因子复权也符合股东的真实收益。

### 时间

- `trade_date` 是**美东交易日**；数据库、JVM、容器都用 UTC；代码用 `ZoneId.of("America/New_York")`，不写死时差（美欧夏令时切换日期不同）。
- 实测 **Yahoo 的当日日线在收盘后约 5 小时（美东 21:15 左右）才出现**，新浪更早。因此“最近一个可用交易日”按美东 22:00 判断，定时任务设在 22:30。
  返回数据没覆盖到区间最后一天时，任务仍记为成功，但在 `error_msg` 中写明“数据只到哪天”；下次增量会自动补上。

## 采集设计

- **线程池**：手动创建 `ThreadPoolExecutor`（核心 4、有界队列 200、`CallerRunsPolicy`、命名线程）。瓶颈是上游限流不是 CPU，4 个线程足以让请求和写库重叠。
- **限流**：Java 端每 1 秒最多 1 次请求；Python 端还有一层进程内全局限流（单 worker）。
- **重试**：超时、5xx 指数退避（2s、4s）；被限流（429）退避 30s 起；参数错误不重试。
- **备用数据源**：`FallbackMarketDataSource`（组合模式）在 Yahoo 失败时切到新浪。
- **并发控制**：同一时间只允许一个批次（`AtomicBoolean`），重复提交返回 409。
- **写入**：每 500 行一条 upsert；不把整只股票包在一个大事务里，因为写入幂等，失败重跑即可。
- **版本锁死**：AKShare 1.20.46 把美股函数改了名，yfinance 也常随 Yahoo 变化，所以 `requirements.txt` 锁定版本。
- Stooq 曾计划作为备用源，但它现在要求浏览器做 JavaScript 人机验证，不绕过，已放弃；东方财富从德国访问首次请求即被限流，未采用。

### 实测（2026-12-05，R730 上的 MySQL，本地 Spring Boot 经 SSH 隧道）

| 项目 | 结果 |
|---|---|
| 20 只股票 2015-01-01 起历史回补 | 59,960 行日线 + 615 条拆股/分红，**19.8 s**（两次分别 19,847 ms、19,865 ms） |
| 同样参数重复回补 | 行数仍为 59,960，唯一键无重复；数据未变的行 `updated_at` 不变 |
| 故障演练：停掉采集服务后回补 2 只股票 | 每只重试 3 次（间隔 2s、4s），约 10 s 后记为 FAILED，错误原因完整记录 |

故障演练暴露的问题：两个数据源都经过同一个采集服务，采集服务挂了备用源也一起失效（单点）。改进方向：采集服务多实例，或 Java 端直连一个备用源。

## 慢查询实验

脚本：[`scripts/bench/01_gen_data.sql`](scripts/bench/01_gen_data.sql) 造数据，[`scripts/bench/02_run_bench.sh`](scripts/bench/02_run_bench.sh) 跑对比。完整输出（含每条 EXPLAIN）：[`scripts/bench/results-2026-12-05.txt`](scripts/bench/results-2026-12-05.txt)。

**测试条件**：R730，Intel Xeon E5-2650 v3 @ 2.30GHz（40 线程），107 GB 内存；MySQL 8.0.46（Docker），`innodb_buffer_pool_size=2G`；
独立表 `stock_daily_bench`，5000 只虚拟股票 × 1000 个交易日 = **500 万行**（约 484 MB，加唯一索引后约 620 MB），按交易日顺序插入（与真实采集一致）。
每条查询先预热 1 次，再在同一会话中执行 5 次，用 `NOW(6)` 计时；热缓存；同机还运行着其他服务。

| 查询 | 只有主键 | 索引 (trade_date, stock_id) | 唯一索引 (stock_id, trade_date) |
|---|---|---|---|
| 单只股票一年日线（262 行） | 2,566 ms（全表扫描 + filesort） | 2,495 ms（优化器放弃该索引，仍全表扫描） | **5.0 ms**（range，Backward index scan） |
| 单只股票最新交易日 `MAX(trade_date)` | 1,144 ms（全表扫描） | 9.2 ms（skip scan） | **0.2 ms**（Select tables optimized away） |

| 深分页（按主键） | 耗时 |
|---|---|
| `ORDER BY id LIMIT 4000000, 20` | 1,895 ms（要先读过 400 万行再丢弃） |
| `WHERE id > 上一页最后 id ORDER BY id LIMIT 20`（keyset） | **1.2 ms** |

建唯一索引 (stock_id, trade_date) 耗时约 10 s（500 万行）。慢查询日志（`long_query_time=0.5`）中，无索引的区间查询 `Rows_examined: 5000262`、`Rows_sent: 262`。

观察：
- 列顺序错误的索引对“单股 + 日期区间”几乎没用：日期区间命中约 1/4 的索引项，优化器判断回表代价高于全表扫描。
- 同一个错误索引却让 `MAX(trade_date) WHERE stock_id=?` 从 1.1 s 降到 9 ms，因为 MySQL 8.0.13+ 的 skip scan 可以跳过前导列。
- `AUTO_INCREMENT` 实测会被 upsert 消耗：3 次回补后 `max(id)=59960`，`AUTO_INCREMENT=161893`。主键必须用 BIGINT。

## 目录

```
docker-compose.yml        MySQL + 采集服务（部署在 R730）
collector-py/             Python 采集服务（FastAPI + yfinance + AKShare）
stock-app/                Spring Boot 应用
  datasource/             MarketDataSource 接口、HTTP 实现、主备切换、限流
  collect/                采集调度、写库、定时任务（默认关闭，第 2 阶段换 XXL-JOB）
  market/                 实体、Mapper、查询服务和接口
  resources/db/migration  Flyway 建表脚本
scripts/deploy_r730.sh    同步到 R730（不覆盖 .env 和数据目录）
scripts/bench/            慢查询实验
```

## 已知限制 / 后续

- 节假日没有维护交易日历：上游返回空即可，代价是节假日的增量任务会带一条“数据只到某天”的说明。
- 股票池从配置文件移除股票时不会自动停用。
- 采集服务是单点（见故障演练）。
- 备份：`scripts/backup_mysql.sh`（mysqldump，保留 7 天，已在 R730 上试跑成功）；需在 R730 的 crontab 中加入每日任务（见下方“需要手动完成”）。备份与 `/data` 系统备份同在一台机器上，不算异地，但数据可重新采集。

## 需要手动完成

在 R730 上执行 `crontab -e`，加入一行（每天 02:40 UTC 备份）：
```
40 2 * * * /data/stock-platform/scripts/backup_mysql.sh >> /data/stock-platform/backups/backup.log 2>&1
```
