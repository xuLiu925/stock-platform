# 美股行情分析与策略回测平台

个人练习项目：Java 17 + Spring Boot 3.5 + MyBatis-Plus + MySQL 8 + Redis 7 + XXL-JOB，加一个 Python 采集小服务。

- **阶段 1**：20 只美股的历史回补和每日更新、日线查询、慢查询优化实验
- **阶段 2**：Redis 缓存（穿透/击穿/雪崩、版本号失效、降级）、涨跌排行（ZSet）、自选股（缓存一致性）、Redisson 分布式锁、XXL-JOB 调度

面试问答：[阶段 1](docs/interview/phase1.md)、[阶段 2](docs/interview/phase2.md)

> 不接实盘、不做自动下单。数据来自免费的非官方接口，仅供学习；回测结果不代表能赚钱。

## 架构

```
本地电脑                                  R730（/data/stock-platform，docker compose）
┌──────────────────────┐  SSH -L 正向    ┌──────────────────────────────────────────┐
│ Spring Boot :8080    │ ──────────────▶ │ MySQL 8.0           127.0.0.1:23306       │
│  采集调度（线程池）  │                 │ Redis 7.4           127.0.0.1:26379       │
│  查询/排行/自选股    │                 │ collector (FastAPI) 127.0.0.1:23800       │
│  XXL-JOB 执行器 :9999│ ◀────────────── │ xxl-job-admin       127.0.0.1:28080       │
└──────────────────────┘  SSH -R 反向    │   （主机网络，经 127.0.0.1:29999 回调执行器）│
                         29999 → 9999    └──────────────────────────────────────────┘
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
   ssh -N -L 23306:127.0.0.1:23306 -L 23800:127.0.0.1:23800 -L 26379:127.0.0.1:26379 -L 28080:127.0.0.1:28080 -R 127.0.0.1:29999:127.0.0.1:9999 jgsupply@100.72.3.82
   ```
   `-R` 让服务器上的调度中心能回调本地的 XXL-JOB 执行器。调度中心管理界面：<http://127.0.0.1:28080>。
3. **本地配置密钥**：把 `stock-app/application-local.example.yml` 复制成 `application-local.yml`，填入 `.env` 里的 `MYSQL_PASSWORD`、`REDIS_PASSWORD`、`XXL_JOB_ACCESS_TOKEN`（该文件不进 Git）。
   首次部署 XXL-JOB 时在服务器上执行 `bash scripts/xxl-job/init_db.sh` 建库。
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
| GET | `/api/stocks/{symbol}/daily?start=&end=&page=1&size=100` | 日线（不复权），倒序分页，默认最近一年，size ≤ 500。有 Redis 缓存 |
| GET | `/api/rank?metric=change\|volume&order=desc\|asc&limit=10&date=` | 涨跌幅 / 成交量排行，默认最近交易日 |
| GET | `/api/watchlist`（请求头 `X-User-Id`） | 自选股，附最新收盘价和涨跌幅 |
| POST / DELETE | `/api/watchlist/{symbol}`（请求头 `X-User-Id`） | 添加 / 删除自选股（每人最多 50 只） |

`X-User-Id` 是临时的用户标识（还没有登录系统），第 5 阶段由网关鉴权后注入。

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

错误码：`40000` 参数错误、`40400` 股票不存在、`40900` 已有采集批次在执行、`40901` 自选股已满、`50000` 内部错误、`50300` Redis 不可用导致无法获取采集锁。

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
- **并发控制**：同一时间只允许一个批次。阶段 1 用 `AtomicBoolean`（只管单进程），阶段 2 换成 Redisson 分布式锁 `sp:lock:collect`（看门狗续期），拿不到锁返回 409，Redis 不可用时返回 503（宁可不采也不重复采）。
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

## 阶段 2：Redis 与 XXL-JOB

### 缓存设计

| 场景 | Redis 结构 | 要点 |
|---|---|---|
| 日线查询 | String（JSON），键带版本号 `sp:daily:{stockId}:v{n}:...` | Cache-Aside；采集写库后 `INCR` 版本号，旧键自然过期，不用扫描删除 |
| 股票代码 | Hash `sp:stocks` | 有效代码集合，不存在的代码直接 404，不查库（防穿透） |
| 涨跌 / 成交量排行 | ZSet `sp:rank:{metric}:{date}` | 采集完成后写临时键，`MULTI` + `RENAME` 原子替换 |
| 自选股 | Set `sp:watch:{userId}` | 先写 MySQL，再删缓存，500 ms 后延迟双删；空列表存占位值 |

- **击穿**：热点键重建用互斥锁（`SET NX PX` + Lua 校验删除），其余请求短暂等待后读缓存，等不到就直接查库。
- **雪崩**：TTL 加随机抖动（6 h 再加 0–30 min）。
- **穿透**：代码白名单 + 空值缓存（60 s）。
- **降级**：`RedisGuard` 捕获 Redis 异常后 10 s 内直接走数据库；Lettuce 配置断线时立即拒绝命令（不排队）、重连间隔 100 ms–2 s。
- **调度**：XXL-JOB 调度中心在 R730，执行器在本地应用里（`dailyCollectJob` 周一到周五美东 22:30；`backfillJob` 手动触发，参数为起始日期）。调度中心时区设为 America/New_York，CRON 按美东时间写，夏令时自动处理。

### 实测（2026-12-05）

**测试条件**：客户端和应用都在本地（i9-12900H，16 GB，Win11），Redis / MySQL 在 R730，经 SSH 隧道（RTT p50 12.1 ms）；
脚本 [`scripts/bench/api_bench.py`](scripts/bench/api_bench.py)，预热 20 次；并发 20 的组各 1000 个请求。“走 MySQL”是停掉 Redis 后由降级逻辑查库。数字包含隧道开销，只能在同一条件下对比。

| 接口 | 并发 | 走 Redis | 走 MySQL（Redis 已停） |
|---|---|---|---|
| 日线（AAPL 一年，100 条） | 1 | p50 32.9 ms | p50 45.5 ms |
| 日线（AAPL 一年，100 条） | 20 | QPS 573 | QPS 416 |
| 涨跌排行前 10 | 20 | QPS 799，p50 23 ms | QPS 104，p50 187 ms |

| 故障演练 | 结果 |
|---|---|
| 热点键失效后 50 个并发请求（3 轮） | 每轮只重建 1 次，0 次等待超时 |
| 压测中停掉 Redis 再启动 | 停前 / 停机中 / 恢复后 99 / 222 / 226 个请求，**0 错误**，p50 40 / 47 / 43 ms；Redis 恢复后 1.7 s 重连，9.1 s 后重新走缓存（降级窗口） |
| 修复前同样演练 | Lettuce 断线时命令排队、重连退避最长 30 s，恢复很慢 → 改为拒绝命令 + 短重连间隔 |
| 杀掉执行器后触发任务 | 调度失败（Connection reset），14 s 后自动重试一次仍失败，记为告警；注册表 90 s 后才剔除失效地址。未配置告警邮件 |

## 目录

```
docker-compose.yml        MySQL + Redis + XXL-JOB 调度中心 + 采集服务（部署在 R730）
collector-py/             Python 采集服务（FastAPI + yfinance + AKShare）
stock-app/                Spring Boot 应用
  datasource/             MarketDataSource 接口、HTTP 实现、主备切换、限流
  collect/                采集调度、写库、分布式锁
  market/                 实体、Mapper、查询服务和接口
  cache/                  Redis 键、缓存工具（互斥重建、空值）、降级开关
  rank/                   涨跌 / 成交量排行
  watchlist/              自选股
  job/                    XXL-JOB 执行器和任务
  resources/db/migration  Flyway 建表脚本
scripts/deploy_r730.sh    同步到 R730（不覆盖 .env 和数据目录）
scripts/xxl-job/          XXL-JOB 建库脚本（官方 3.5.0 表结构 + 本项目的执行器和任务）
scripts/bench/            慢查询实验、接口压测
```

## 已知限制 / 后续

- 节假日没有维护交易日历：上游返回空即可，代价是节假日的增量任务会带一条“数据只到某天”的说明。
- 股票池从配置文件移除股票时不会自动停用。
- 采集服务是单点（见故障演练）。
- Redis、XXL-JOB 调度中心都是单实例，没有哨兵 / 集群；执行器经 SSH 反向隧道注册，隧道断了调度就失败。
- 用户标识暂用请求头 `X-User-Id`，没有鉴权（第 5 阶段由网关处理）。
- XXL-JOB 失败告警还没配邮件。
- 备份：`scripts/backup_mysql.sh`（mysqldump，保留 7 天，已在 R730 上试跑成功）；需在 R730 的 crontab 中加入每日任务（见下方“需要手动完成”）。备份与 `/data` 系统备份同在一台机器上，不算异地，但数据可重新采集。

## 需要手动完成

1. **修改 XXL-JOB 调度中心默认密码**：打开 <http://127.0.0.1:28080>，用 `admin` / `123456` 登录后立即修改（右上角“修改密码”）。
2. 在 R730 上执行 `crontab -e`，加入一行（每天 02:40 UTC 备份）：
```
40 2 * * * /data/stock-platform/scripts/backup_mysql.sh >> /data/stock-platform/backups/backup.log 2>&1
```
