# 美股行情分析与策略回测平台

个人练习项目：Java 17 + Spring Boot 3.5 + MyBatis-Plus + MySQL 8 + Redis 7 + XXL-JOB + RocketMQ 5 + Elasticsearch 8 + LangChain4j，加一个 Python 采集小服务。

- **阶段 1**：20 只美股的历史回补和每日更新、日线查询、慢查询优化实验
- **阶段 2**：Redis 缓存（穿透/击穿/雪崩、版本号失效、降级）、涨跌排行（ZSet）、自选股（缓存一致性）、Redisson 分布式锁、XXL-JOB 调度
- **阶段 3**：RocketMQ 异步回测（事务消息、消费幂等、重试和死信）、策略模式、多线程回测引擎
- **阶段 4**：SEC 公告（10-K / 10-Q / 8-K）入库和异步索引、Elasticsearch 关键词搜索、混合检索 + 本地大模型的带出处问答（RAG）

面试问答：[阶段 1](docs/interview/phase1.md)、[阶段 2](docs/interview/phase2.md)、[阶段 3](docs/interview/phase3.md)、[阶段 4](docs/interview/phase4.md)

> 不接实盘、不做自动下单。数据来自免费的非官方接口，仅供学习；回测结果不代表能赚钱。

## 架构

```
本地电脑                                  R730（/data/stock-platform，docker compose）
┌──────────────────────┐  SSH -L 正向    ┌──────────────────────────────────────────┐
│ gateway :8080 入口   │ ──────────────▶ │ MySQL 8.0           127.0.0.1:23306       │
│  JWT、Sentinel 限流  │                 │ Redis 7.4           127.0.0.1:26379       │
│ stock-app :8081 行情 │                 │ Kafka 3.9（KRaft）  127.0.0.1:23092       │
│  查询/排行/自选股    │                 │                                          │
│ alert-service :8085  │                 │                                          │
│  模拟行情、价格提醒  │                 │                                          │
│  消费 market-data    │                 │ collector (FastAPI) 127.0.0.1:23800       │
│ collect-service :8084│                 │ RocketMQ NameServer 127.0.0.1:23876       │
│  XXL-JOB 执行器 :9999│                 │ RocketMQ Broker     127.0.0.1:23911/23909 │
│ backtest-service:8083│                 │ RocketMQ 控制台     127.0.0.1:23881       │
│  事务生产者、消费者  │                 │ Elasticsearch 8     127.0.0.1:23920       │
│  日线经 Feign 取     │                 │ Kibana              127.0.0.1:23561       │
│ filing-service :8082 │                 │ Nacos               127.0.0.1:23848/24848 │
│  公告同步、索引、RAG │                 │ xxl-job-admin       127.0.0.1:28080       │
│  XXL-JOB 执行器 :9998│ ◀────────────── │   （主机网络，经 29999 / 29998 回调执行器）│
└──────────────────────┘  SSH -R 反向    │ Ollama（共用，非本项目部署）127.0.0.1:11434│
                29999 / 29998 → 本地     │   本地经 23434 访问                       │
                                         └──────────────────────────────────────────┘
```

- 中间件放在服务器上（本地电脑配置有限），端口只绑定 `127.0.0.1`，不对公网开放，本地通过 SSH 隧道访问。
- 所有服务注册到 Nacos，服务之间用 OpenFeign 调用；外部请求只走网关（8080），`/internal/**` 网关不转发。
- Python 服务只负责“取数并转成统一格式”，入库、重试、调度都在 Java 端。Java 只依赖 `MarketDataSource` 接口。

## 快速开始

1. **R730 上启动中间件**（首次需要在 `/data/stock-platform/.env` 里设置密码，模板见 `.env.example`）：
   ```bash
   bash scripts/deploy_r730.sh --up      # 在本地 Git Bash 执行：同步文件并 docker compose up
   ```
2. **本地开 SSH 隧道**（保持窗口开着）：
   ```powershell
   ssh -N -L 23306:127.0.0.1:23306 -L 23800:127.0.0.1:23800 -L 26379:127.0.0.1:26379 -L 28080:127.0.0.1:28080 -L 23876:127.0.0.1:23876 -L 23911:127.0.0.1:23911 -L 23909:127.0.0.1:23909 -L 23881:127.0.0.1:23881 -L 23920:127.0.0.1:23920 -L 23561:127.0.0.1:23561 -L 23434:127.0.0.1:11434 -L 23848:127.0.0.1:23848 -L 24848:127.0.0.1:24848 -L 23849:127.0.0.1:23849 -L 23092:127.0.0.1:23092 -L 23088:127.0.0.1:23088 -L 23941:127.0.0.1:23941 -R 127.0.0.1:29999:127.0.0.1:9999 -R 127.0.0.1:29998:127.0.0.1:9998 <user>@<r730>
   ```
   `-R` 让服务器上的调度中心能回调本地的 XXL-JOB 执行器（29999 → collect-service 的 9999，29998 → filing-service 的 9998）。管理界面：XXL-JOB <http://127.0.0.1:28080>，RocketMQ 控制台 <http://127.0.0.1:23881>（账号 admin，密码是 `.env` 的 `ROCKETMQ_DASHBOARD_PASSWORD`），Kibana <http://127.0.0.1:23561>（账号 elastic，密码是 `.env` 的 `ELASTIC_PASSWORD`），Nacos 控制台 <http://127.0.0.1:23849>（账号 nacos，第一次打开时设置密码）。
3. **本地配置密钥**：把 `stock-app/application-local.example.yml` 复制成 `application-local.yml`，填入 `.env` 里的 `MYSQL_PASSWORD`、`REDIS_PASSWORD`、`XXL_JOB_ACCESS_TOKEN`、`ES_APP_PASSWORD` 和 Nacos 管理员密码（该文件不进 Git）。抓 SEC 公告需要在 `.env` 里设置 `SEC_USER_AGENT`（名字和联系邮箱，SEC 的要求）。
   首次部署 XXL-JOB 时在服务器上执行 `bash scripts/xxl-job/init_db.sh` 建库；首次部署 RocketMQ 后执行 `bash scripts/rocketmq/create_topics.sh` 建 Topic（Broker 关闭了自动创建）。
4. **构建并启动应用**：第 5 阶段起是 Maven 多模块（根目录 `pom.xml` 管理版本，`stock-common` 是公共代码），先在根目录安装一次，再在 `stock-app/` 启动（IDEA 里打开根目录的 `pom.xml`，运行配置的工作目录仍是 `stock-app/`）：
   ```powershell
   mvn install -DskipTests
   ```
   ```powershell
   cd stock-app; mvn spring-boot:run
   ```
   没开隧道或不想注册到 Nacos 时，设环境变量 `NACOS_ENABLED=false`。
   公告服务单独启动（端口 8082，本地密钥同样放 `filing-service/application-local.yml`，格式同上）：
   ```powershell
   cd filing-service; mvn spring-boot:run
   ```
   回测服务同理（端口 8083，`backtest-service/application-local.yml` 只需要数据库和 Nacos 密码）。它通过 Nacos 找行情服务取日线，所以要先启动 stock-app：
   ```powershell
   cd backtest-service; mvn spring-boot:run
   ```
   采集服务同理（端口 8084，XXL-JOB 执行器 9999；`collect-service/application-local.yml` 需要数据库、Redis、Nacos 密码和 XXL-JOB 令牌），同样要先启动 stock-app：
   ```powershell
   cd collect-service; mvn spring-boot:run
   ```
   价格提醒服务（端口 8085，`alert-service/application-local.yml` 需要数据库和 Nacos 密码；Kafka 走隧道 23092）。同一时间只能有一个实例推模拟行情，服务器上已经部署了的话，本地启动前设 `STOCK_ALERT_SIMULATOR_ENABLED=false`：
   ```powershell
   cd alert-service; mvn spring-boot:run
   ```
   最后启动网关（端口 8080，`gateway/application-local.yml` 写 `gateway.auth.jwt-secret`（至少 32 个字符的随机串）和 Nacos 密码）：
   ```powershell
   cd gateway; mvn spring-boot:run
   ```
   Flyway 自动建表，启动时把 `application.yml` 中的股票池写入 `stock` 表。

## 接口

统一从网关 `http://localhost:8080` 访问，网关按路径转发：行情、排行、自选股 → `stock-app`（8081）；采集 → `collect-service`（8084）；回测 → `backtest-service`（8083）；公告搜索和问答 → `filing-service`（8082）；价格提醒 → `alert-service`（8085）。

鉴权（网关上做，JWT HS256）：
- 行情、排行、公告搜索和问答公开；
- 自选股、回测、价格提醒要登录：请求头 `Authorization: Bearer <token>`。表格里写的 `X-User-Id` 由网关根据令牌的 `sub` 填写，客户端自己传的会被网关删掉；
- 采集、公告同步 / 重建索引等运维接口要管理员令牌（`scope` 含 `admin`），普通用户 403。

开发时用脚本签发令牌（密钥读环境变量 `GATEWAY_JWT_SECRET` 或 `gateway/application-local.yml`）：
```powershell
$env:TOKEN = python scripts/dev_token.py --user 1          # 加 --admin 签发管理员令牌
curl.exe -H "Authorization: Bearer $env:TOKEN" localhost:8080/api/watchlist
```

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/collect/backfill?start=2015-01-01&symbols=AAPL,MSFT` | 历史回补，异步执行，立即返回批次号；不传 symbols 表示全部。`/api/collect/**` 都在 collect-service（8084） |
| POST | `/api/collect/daily` | 每日增量：从库里最后一个交易日的下一天开始拉 |
| GET | `/api/collect/batches/{batchId}` | 查看批次中每只股票的状态、条数、重试次数、错误 |
| GET | `/api/stocks` | 股票列表 |
| GET | `/api/stocks/{symbol}/daily?start=&end=&page=1&size=100` | 日线（不复权），倒序分页，默认最近一年，size ≤ 500。有 Redis 缓存 |
| GET | `/api/rank?metric=change\|volume&order=desc\|asc&limit=10&date=` | 涨跌幅 / 成交量排行，默认最近交易日 |
| GET | `/api/watchlist`（请求头 `X-User-Id`） | 自选股，附最新收盘价和涨跌幅 |
| POST / DELETE | `/api/watchlist/{symbol}`（请求头 `X-User-Id`） | 添加 / 删除自选股（每人最多 50 只） |

| POST | `/api/backtests`（请求头 `X-User-Id`，可选 `Idempotency-Key`） | 提交回测，立即返回 202 和任务 ID；同一个幂等键重复提交返回 200 和原任务 |
| GET | `/api/backtests/{id}?curve=false`（请求头 `X-User-Id`） | 任务状态和报告；`curve=true` 附带每日净值曲线 |
| GET | `/api/backtests?limit=20`（请求头 `X-User-Id`） | 我最近的回测任务 |
| POST | `/api/alerts`（请求头 `X-User-Id`） | 新建价格提醒，`{"symbol":"AAPL","direction":"ABOVE\|BELOW","targetPrice":360}`；每人最多 20 条生效中的提醒 |
| GET / DELETE | `/api/alerts`、`/api/alerts/{id}`（请求头 `X-User-Id`） | 我的提醒 / 取消提醒 |
| GET | `/api/alerts/notifications`（请求头 `X-User-Id`） | 收到的提醒通知（基于**模拟行情**，不是真实价格） |
| GET | `/api/backtests/strategies` | 可用策略和默认参数 |

| GET | `/api/filings?symbol=&form=&status=&page=1&size=20` | 公告列表（MySQL）；以下 `/api/filings/**` 都在 filing-service（8082） |
| GET | `/api/filings/search?q=share repurchase&symbol=AAPL&form=&from=&to=&size=10&cursor=` | 关键词搜索，带高亮；下一页把返回的 `nextCursor` 传回来（search_after） |
| POST | `/api/filings/ask` | 带出处的问答，body：`{"question":"...","symbol":"AAPL","form":"10-K","from":"2026-01-01","to":null}`，只有 question 必填 |
| POST | `/api/filings/ask/stream` | 同上，SSE 流式：`sources` → `token`（多次）→ `done` 或 `error` |
| POST | `/api/filings/retrieve?topK=60&rewrite=false` | 只检索不回答（评测用）：body 同 ask，返回融合后的段落全文和 BM25 / 向量各自的名次；`topK` 最大 60，`rewrite` 不传按配置 |
| POST | `/api/filings/sync?symbols=AAPL,MSFT&since=2025-12-01` | 抓取公告（异步，202）；平时由 XXL-JOB 任务 `filingSyncJob` 执行 |
| POST | `/api/filings/{id}/reindex`、`/api/filings/resend-stale` | 重建一篇公告的索引；立即执行一次补偿扫描 |
| POST | `/api/filings/reindex-outdated?symbol=` | 重建用旧向量模型或旧切块规则建的索引（不传 symbol 表示全部） |
| GET | `/api/filings/index` | 别名指向的索引、各状态的公告数 |
| POST | `/api/filings/indexer/pause`、`/api/filings/indexer/resume` | 暂停 / 恢复索引消费 |
| POST | `/api/filings/index/rebuild?version=2` | 停写 → 按新 mapping 重建 → 切换别名 |

`X-User-Id` 是临时的用户标识（还没有登录系统），第 5 阶段由网关鉴权后注入。

```bash
curl "localhost:8080/api/stocks/AAPL/daily?start=2020-08-27&end=2020-09-01"   # 经网关；直连行情服务是 8081
```
```json
{"code":0,"message":"ok","data":{"total":4,"page":1,"size":100,"records":[
  {"tradeDate":"2020-09-01","open":132.7600,"high":134.8000,"low":130.5300,"close":134.1800,"volume":151948100,"changePct":3.98,"source":"yahoo"},
  {"tradeDate":"2020-08-31","open":127.5800,"high":131.0000,"low":126.0000,"close":129.0400,"volume":225702700,"changePct":3.39,"source":"yahoo"},
  {"tradeDate":"2020-08-28","open":504.0500,"high":505.7700,"low":498.3100,"close":499.2300,"volume":46907500,"changePct":-0.16,"source":"yahoo"},
  ...]}}
```
2020-08-31 AAPL 一拆四：价格是原始价，涨跌幅按拆股换算前收盘价，显示真实的 +3.39%，而不是“跌 74%”。

```bash
curl -X POST localhost:8080/api/backtests -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"strategy":"ma_cross","params":{"short":20,"long":60},"symbols":["AAPL","MSFT"],"start":"2016-01-04","end":"2026-12-04"}'
```
可选字段：`initialCash`（默认 100000）、`feeRate`、`slippageRate`（默认都是 0.0005）。策略：`ma_cross`（双均线）、`bollinger`（布林带均值回归）、`buy_hold`（买入持有）。

错误码：`40000` 参数错误、`40400` 股票不存在、`40402` 回测任务不存在、`40900` 已有采集批次在执行、`40901` 自选股已满、`40403` 公告不存在、`40902` 公告同步进行中、`40903` 等待正在索引的公告超时（重建索引）、`42900` 问答繁忙（同一时间只处理 1 个）、`50000` 内部错误、`50300` 依赖不可用（Redis 不可用导致无法获取采集锁，或 RocketMQ 不可用导致无法提交回测，或 Elasticsearch 不可用）。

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

## 阶段 3：RocketMQ 异步回测

```
POST /api/backtests ──▶ 发半消息 ──▶ 本地事务：插入任务(PENDING) ──▶ COMMIT（失败 ROLLBACK；没收到结果时 Broker 回查任务表）
                                                                        │
         backtest-task（4 个队列，Tag=submit）◀─────────────────────────┘
                 │  消费者 4 线程
                 ▼
  条件更新领取任务(RUNNING, attempts+1) ──▶ 线程池并行回测每只股票（策略 + 买入持有基准）──▶ 报告和状态同一事务写入（校验 attempts）
                 │ 抛异常
                 ▼
  10s / 30s / 1min 重投，3 次后进入 %DLQ%backtest-consumer ──▶ 死信消费者标记 FAILED
```

- **一致性**：事务消息保证“任务入库”和“消息投递”同时成功或同时失败；任务 ID 用雪花算法提前生成，回查时按 ID 查库。
- **幂等**：靠任务状态的条件更新，不依赖消息去重；RUNNING 超过 60 秒的租约可被接手，完成时校验 `attempts`，过期的执行者写不进结果。
- **回测口径**：第 t 天收盘出信号、第 t+1 天开盘价成交；指标用后复权价，成交用原始价，拆股调整持股数、分红计入现金；默认手续费、滑点各万分之五；策略访问未来数据会直接抛异常（有单元测试）。
- **幸存者偏差**：股票池是现在的大盘股，报告里有说明，每份报告都附买入持有基准。

### 实测（2026-12-05）

**测试条件**：应用在本地（i9-12900H，16 GB，Win11，`-Xmx512m`），RocketMQ 5.5.0（单 Broker，堆 512 MB）和 MySQL 在 R730，经 SSH 隧道（RTT p50 约 12 ms）。
每个任务 20 只股票、2015-03-02 ~ 2026-12-04；脚本 [`scripts/bench/backtest_bench.py`](scripts/bench/backtest_bench.py)。

| 测试 | 结果 |
|---|---|
| 单个任务，回测线程池 1 线程 / 4 线程 | 中位数 945 ms / 317 ms |
| 一次提交 40 个任务 | 提交 8.5 s（客户端串行），12.0 s 全部完成，约 3.3 个任务/秒，0 失败 |
| 停掉消费者提交 30 个任务后恢复 | 堆积 30 条，消费者启动后 9.4 s 消费完 |

| 故障演练 | 结果 |
|---|---|
| 策略固定抛异常 | 约 10 s、40 s、100 s 重试，101 s 进入死信队列，任务 FAILED 并保留错误原因 |
| 回测执行中杀进程 | 重启后重投的消息在租约内领取失败，租约过期后第 2 次执行接手，约 80 s 后完成，只有 1 份报告 |
| 插入任务后、提交事务前杀进程 | 重启 26 s 后 Broker 回查返回 COMMIT，任务正常执行（修复前一直回查失败，见下） |
| 半消息发出、插入任务前杀进程 | 重启 15 s 后回查返回 ROLLBACK，库里没有任务，消息未投递 |
| 停掉 Broker 后提交 | 0.7～1.1 s 返回 503，不留下任务 |

演练中发现并修复的问题：
1. **Broker 直接内存配小**：曾把 `MaxDirectMemorySize` 设为 256 MB，并发提交 40 个任务时 11 次事务提交请求报 `OutOfDirectMemoryError`（Netty 按 40 个 CPU 线程建内存池），之后的回查也失败，任务一直 PENDING。恢复默认 1 GB 后，Broker 重启 47 s 内回查把 11 条消息全部提交。
2. **新启动的生产者收不到回查**：生产者只给发过消息的 Topic 所在 Broker 发心跳，重启后还没发消息时 Broker 回查报 `channel is null`。启动时主动拉路由、发心跳（`ProducerWarmup`）后解决。

## 阶段 4：Elasticsearch 公告搜索与 RAG 问答

```
filingSyncJob / POST /api/filings/sync
  └─ 采集服务从 SEC EDGAR 取公告列表和正文（HTML → 按章节切好的纯文本）
       └─ 事务内写 sec_filing(FETCHED) + sec_filing_content ──提交后──▶ filing-index 消息
            └─ 消费者 2 线程：切块 → bge-m3 向量化 → bulk 写 ES（别名 sec_chunks）→ 标记 INDEXED
                 └─ 重投 3 次失败进 %DLQ%filing-indexer → 标记 FAILED；补偿任务重发 FETCHED 太久的
问答：问题向量化 → BM25 + kNN 两路检索 → RRF 融合、去重取前 5 → qwen 按 [编号] 引用作答 → 校验引用
```

- **一致性**：MySQL 是权威数据，ES 是派生数据，可以从 MySQL 重建；用状态字段 + 补偿扫描保证消息最终发出，消费端按 `公告编号#块序号` 覆盖写，幂等。
- **索引**：english 分析器、1024 维 dense_vector、`dynamic: strict`；业务只认别名，改 mapping 时停写、reindex、原子切换别名。
- **问答**：中文问题靠多语言向量检索找到英文原文；只给 5 段资料，回答里不存在的引用编号会被删掉并给出警告；向量模型不可用时退回关键词检索（熔断 30 秒），大模型不可用时只返回原文段落。
- **模型**：R730 上共用的 Ollama（CPU 推理，无显卡）。bge-m3 和 qwen3.6:35b 的派生模型 `stock-bge-m3`、`stock-qwen` 把线程数限定在一个 NUMA 节点内，详见面试问答第 6 节。

### 实测（2026-12-05）

**测试条件**：应用在本地（i9-12900H，16 GB，`-Xmx512m`），ES 8.19.26（单节点，堆 2 GB）和 Ollama 在 R730（Xeon E5-2650 v3 两路，无显卡），经 SSH 隧道访问；测问答和搜索时暂停了索引消费。脚本 [`scripts/bench/rag_bench.py`](scripts/bench/rag_bench.py)。

| 测试 | 结果 |
|---|---|
| 全量索引 | 337 篇公告、28971 块、414 MB（切块规则第 2 版；第 1 版 25871 块、373 MB）；向量化约 1.8~2.0 块/秒（2 线程），0 失败 |
| 按新切块规则全量重建 | 336 篇、28184 块，3 小时 55 分钟，0 失败；重建期间搜索不中断 |
| 关键词搜索，10 并发 / 20 并发 | 241 / 288 QPS，p99 77 / 120 ms，0 错误（ES 内部约 16 ms） |
| 重建索引 + 切换别名（同时 10 并发压测搜索） | 2605 个文档 5.6 s，8000 个请求 0 错误 |
| 问答，一次性返回 | 7 个问题总耗时 31~72 s，中位数 47.7 s；检索约 0.1 s，其余是大模型（加查询改写之前测的） |
| 查询改写 | 每次 4.4~5.6 s（约 130 个 token 进、20 个出）；6 个问题复测，包括之前答不出的摩根大通分部净利润，都和原文一致 |
| 问答，流式 | 资料 0.1 s 返回；新问题第一个字约 33 s（读提示词） |

人工核对发现 1 个错误答案（摩根大通把分部数字当成公司数字，切块丢了表头），已改成表格感知切块（每块重复表头）并验证，详见面试问答第 6 节。
全量重建后抽查：苹果 2026 财年大中华区净销售额（823.78 亿美元，增长 28%）正确；摩根大通“资产与财富管理分部净利润”回答“没有找到”：先查出切块丢了分部名（切块规则第 3 版），再查出检索被问题里的公司名、日期冲淡、去重误删了同一张表的其他块（加了查询改写、改了去重），现在能答对（18.43 亿美元）。

### 评测（2026-12-10）

36 题评测集（20 家公司，中文 22 道、英文 10 道，其中 4 道公告里没有答案），每题答案都在原文里人工核对过。脚本 [`scripts/eval/rag_eval.py`](scripts/eval/rag_eval.py)，测试条件同上。

| 指标 | 结果 |
|---|---|
| | 不改写 | 改写 | 改写 + 期间过滤（当前） |
|---|---|---|---|
| 检索 Hit@5（gold 段落在放进提示词的 5 段里） | 84% | 97% | **100%** |
| 检索 MRR@5 | 0.54 | 0.65 | **0.92** |
| 中文题 BM25 前 20 名命中 | 50% | 91% | 100% |
| 端到端答对（32 道有答案的题） | — | 30/32 | **32/32** |
| 无答案的题正确拒答 / 错误拒答 | — | 4/4 / 0 | 4/4 / 0 |
| 检索接口单题耗时中位数 | — | 5.0 s | 12.7 s |

改写时大模型同时识别问题点名的期间（“2026 财年”“2026 年第三季度”“截至 9 月 30 日”），代码按公司最近一份 10-K 的报告期末算出截止日，三路检索都按 `report_date` 过滤；“最近一个季度”这类相对说法不过滤，过滤后没有结果就取消重查。修好了微软全年股息题（之前只检索到三个季度的 10-Q，模型把三次 0.91 美元加起来答成 2.73，现在答 3.64）。代价是改写变慢（CPU 上中位数约 12 秒）。
第一版评测集标注不全（同一个数字在利润表、分部表、新闻稿里出现多次，只标了一处），补全后 Hit@5 从 88% 变成 97%。详见[面试问答第 10、11 节](docs/interview/phase4.md#10-评测集2026-12-10)。

故障演练（ES 宕机、向量模型和大模型不可用、错误引用、切换别名、重复同步）的过程和结果见 [面试问答第 7 节](docs/interview/phase4.md#7-故障演练)。

## 阶段 5：拆微服务、网关、部署、Kafka

计划拆成 collect / market / backtest / filing 四个服务加 Spring Cloud Gateway，用 Spring Cloud Alibaba（Nacos 注册和配置、OpenFeign、Sentinel）。每张表只归一个服务写：回测读行情改成调接口，采集写完改成发消息通知行情服务。拆分方案和理由见[面试问答](docs/interview/phase5.md)。

已完成：
- Maven 多模块：根目录父工程统一版本，公共代码抽到 `stock-common`。导入 Spring Cloud Alibaba BOM 会把 `rocketmq-client` 从 5.3.2 降到 5.3.1、换掉 fastjson 和 guava 的版本，已在父工程里钉回（`mvn dependency:list` 对比，改造前后只差 stock-common 一项）。
- R730 上部署 Nacos 3.0.3（单机、内置存储、开启鉴权），端口 23848 / 24848 / 23849，只绑 127.0.0.1。
- `stock-app` 接入 Nacos 注册（`NACOS_ENABLED=false` 可关闭）。
- 拆出第一个服务 **filing-service**（8082）：公告同步、ES、RAG 整体搬走。股票池改为用 OpenFeign 经 Nacos 调行情服务查询；配置只留公告用得到的部分；Flyway 用独立历史表；XXL-JOB 用独立执行器（9998，反向隧道 29998）。拆分后 RAG 检索评测和拆分前完全一致（Hit@5 100%，MRR@5 0.92）。
- 拆出 **backtest-service**（8083）：回测不再直接查 `stock_daily`、`corporate_action`，改成调行情服务的内部接口 `GET /internal/market/stocks/{symbol}/series`（不复权日线 + 拆股分红一次返回，复权仍由回测引擎算）。生产者组、消费者组、Topic 不变。同一组参数（20 只股票、2015-03-02 ~ 2026-12-04、布林带）拆分前后的报告逐字节一致（净值曲线、成交、分股票统计的 MD5 都相同）。
- 拆出 **collect-service**（8084）：采集服务只负责取数，取到的数据按股票发 RocketMQ 消息 `market-data`，行情服务消费后写日线（upsert）、清缓存，排行防抖合并成一次重建。股票池和每只股票最后一个交易日改为调行情服务的内部接口。XXL-JOB 执行器端口 9999 / 反向隧道 29999 改由采集服务使用。演练：批次进行中停掉行情服务，6 只股票的采集照常完成，未消费的 3 条消息留在 Broker，行情服务重启后自动补上（其中一条正在消费时进程被停，经重试队列重新投递）。
- **网关**（Spring Cloud Gateway，8080，行情服务让出 8080 改为 8081）：按路径转发到各服务（`lb://` 经 Nacos 找实例）；JWT 校验（oauth2-resource-server，HS256），按路径分公开 / 登录 / 管理员三级；删掉客户端传来的 `X-User-Id`，按令牌重新写入；路径规范化后任一段是 `internal` 就返回 404（`/api/../internal` 也挡住）；每个请求一个 `X-Request-Id` 并记访问日志。实测：伪造 `X-User-Id: 1` 加用户 902 的令牌提交回测，任务归 902，用户 1 查不到。
- **Sentinel**：网关限流规则放 Nacos（`gateway-flow-rules`），改了实时生效：行情 300 QPS、公告搜索 150 QPS、问答每个 IP 每分钟 3 次，超限返回 429 JSON。实测把行情改成 5 QPS，40 个并发请求 5 个成功、35 个 429，改回 300 后 40 个全成功。回测服务调行情服务加熔断（资源 `market-series`，慢调用比例和异常比例两条规则，规则也在 Nacos），熔断打开后不再调用、按“可重试”处理，404 不计入熔断。
- **Docker / CI**：一个通用的多阶段 `Dockerfile`（`--build-arg MODULE=`，BuildKit 缓存 Maven 仓库，Spring Boot 分层 jar，非 root 运行）；`deploy/docker-compose.apps.yml` 在 R730 上跑六个服务（host 网络，因为 Broker 宣告地址是 127.0.0.1；Nacos 命名空间 `r730` 和本地开发的实例隔开）。R730 上已用容器运行（2026-12-10）：两个网关、五个服务、Nginx 共 8 个容器，开发电脑经隧道打开 <http://localhost:23088>。GitHub Actions：`mvn verify` 跑全部 69 个单元测试，然后逐个模块构建镜像（不推送）。不做自动部署：服务器没有公网 IP，由开发电脑执行 `scripts/deploy_apps.sh --up`。
- **链路追踪**：Micrometer Tracing（Brave）+ Zipkin 3.6.1（R730，127.0.0.1:23941，内存存储），开发电脑经隧道打开 <http://localhost:23941>。HTTP、Feign、网关、Kafka 用 Spring 自带的观测；自己补了三处会断链的地方：RocketMQ（客户端的发送 / 消费钩子，把 W3C `traceparent` 放进消息属性）、线程池（提交任务时用 context-propagation 带上当前 span）、XXL-JOB 任务（包一层 Observation 作为根 span）。健康检查、`@Scheduled`、每秒十几条的行情 tick 不记录。日志里带 `[服务名,traceId-spanId]`，按 traceId 能在各服务日志里搜到同一个请求。
- **Nacos 配置中心**：每个服务导入 `stock-common.yaml`（共用：日志级别）和 `<服务名>.yaml`（运行时参数），`optional:` 导入，Nacos 不可用时用 `application.yml` 的默认值启动。命名空间按环境隔离（本地 public，R730 容器 r730）。放进去的只有运行时能改的参数：回测每次最多几只股票和故障演练开关、问答检索的 top-k / 候选数 / 是否改写、提醒上限和模拟行情的波动率；线程池、地址、超时这些启动时就用掉的不放，密钥也不放（配置中心是明文）。配置文件在 `scripts/nacos/config/`，用 `python scripts/nacos/publish_config.py` 发布（两个命名空间都发）。运行时参数用 `stock-common` 里的 `RefreshableProperties`：收到变化后绑定出一个新的 record，校验通过才整体替换，不通过保留旧值。
- **Kafka 价格提醒**（alert-service，8085）：R730 上加 Kafka 3.9.1（KRaft 单节点，127.0.0.1:23092）。模拟行情（围绕最近交易日收盘价、均值回归的随机游走，每秒每只股票一跳）→ `price-ticks`（3 分区，Key 为股票代码）→ 消费组 `alert-evaluator` 判断提醒 → `alert-notifications`（Key 为用户 ID）→ 消费组 `alert-notifier` 写通知表（按 `alert_id` 唯一键去重）。触发时先发通知再改状态，最坏重复通知、不会漏。消费失败重试 3 次后转到 `<topic>.DLT`。

实测（2026-12-10，本地电脑跑七个服务，中间件在 R730，经 SSH 隧道）：
- 价格提醒：AAPL 收盘 352.27，设 “≥ 352.97” 的提醒，约 4 秒后触发（第 89 跳，模拟价 357.0462）；从这一跳的时间到通知写入数据库 1.18 秒。“≤ 176.13” 那条保持生效中；不存在的股票返回 40400；不带令牌 401。两个消费组积压都是 0。
- 容器部署后经 Nginx 全流程：回测（3 只股票、2018 年至今、布林带）526 ms 完成，价格提醒触发并写入通知，公告搜索 10 ms。
- 故障演练（网关宕机）：在 R730 上以约每秒 20 个请求访问 Nginx，3 秒后 `docker stop` 掉一个网关（优雅停机用了 2.5 秒）：300 个请求全部 200，Nginx 日志里 53 次连接失败都换到另一个网关重试成功。
- 链路追踪（2026-12-10，容器部署，经 Nginx）：提交一次回测（3 只股票）是一条 13 个 span 的链路，跨网关、回测服务、行情服务：网关 → 回测服务提交接口 → Feign 查股票 → 发 RocketMQ → 消费者 → 线程池里 3 个并行的 Feign 取行情 → 行情服务。补线程池传递之前，这 3 个 Feign 调用各自是一条孤立的链路。采集回补（1 只股票）一条链路：网关 → 采集服务 → 调 Python 采集服务 216 ms → 发 `market-data` → 行情服务消费。去掉 tick 之前 alert-service 每分钟 841 条链路，去掉之后只剩触发提醒的通知链路。
- 配置中心（2026-12-10，R730 容器）：在 Nacos 把回测的 `max-symbols` 从 20 改成 2，约 0.7 秒后提交 3 只股票的回测返回“一次最多回测 2 只股票”（含一次提交请求的时间），日志 `Refresh keys changed: [stock.backtest.max-symbols]`。把故障演练开关改成 `DELAY_AFTER_INSERT`（3 秒），下一次提交用时 3.09 秒，改回 `NONE` 后 0.08 秒。日志级别改成 debug 后 alert-service 开始输出 DEBUG 日志，改回后停止。
  - 发现的问题：一开始用 Spring Cloud 自带的 `@ConfigurationProperties` 刷新（setter 重新绑定），把 `max-symbols` 改成 0，日志报校验错误，但值已经被写进去了，接口开始返回“一次最多回测 0 只股票”。改成 `RefreshableProperties` 后，0 和 `abc` 都被拒绝（日志写明 `stock.backtest.maxSymbols=0: must be greater than 0`），接口仍按旧值 2 处理。
- 故障演练（坏消息）：往 `price-ticks` 写一条不是 JSON 的消息，反序列化失败后进了 `price-ticks.DLT`，消费位点照常前进，分区没有被卡住。

## 前端

`frontend/`：Vue 3 + Vite + ECharts，不用组件库。四个页面：行情（K 线、均线、成交量、排行、自选股）、回测（提交、轮询状态、净值曲线和基准对比、最大回撤区间）、价格提醒（新建、取消、通知每 3 秒刷新）、公告搜索（关键词高亮）。

```powershell
cd frontend; npm install; npm run dev     # http://localhost:5173，/api 经 Vite 代理到网关 8080
```
右上角粘贴 `python scripts/dev_token.py --user 1` 签发的令牌即可使用需要登录的功能。

几个设计点：
- 同源：开发时 Vite 代理、部署后 Nginx 反向代理 `/api` 到网关，浏览器看来都是同一个源，不需要 CORS。
- 部署：`deploy/nginx/Dockerfile` 先用 Node 构建，再把 `dist/` 放进 Nginx 镜像。Nginx 监听 R730 的 127.0.0.1:23088，轮询两个网关实例（23080、23086），一个挂了自动换另一个；开发电脑加隧道 `-L 23088:127.0.0.1:23088` 后打开 <http://localhost:23088>。
- 公告高亮片段来自 SEC 原文，先整段 HTML 转义，再只放行 `<em>`，避免 `v-html` 带来的 XSS。
- 回测提交带 `Idempotency-Key`，重复点击或超时重试不会提交两个任务。
- 页面按路由懒加载，ECharts 按需引入、单独打包（约 560 KB，gzip 后 187 KB）。
- 涨红跌绿（国内习惯）。令牌暂存 localStorage（有被 XSS 读走的风险，正式做法是登录接口下发 HttpOnly Cookie）。

## 目录

```
pom.xml                   父工程：模块列表，统一管理 Spring Boot / Spring Cloud / Spring Cloud Alibaba 和各依赖的版本
docker-compose.yml        MySQL + Redis + XXL-JOB 调度中心 + RocketMQ + ES + Kibana + Nacos + Kafka + 采集服务（部署在 R730）
deploy/nginx/             Nginx 配置（静态页面、/api 反向代理到两个网关、问答长超时）和前端 + Nginx 镜像
Dockerfile                所有 Java 服务共用的多阶段构建（--build-arg MODULE=<模块名>），分层 jar、非 root 用户
deploy/docker-compose.apps.yml  在 R730 上用容器跑六个 Java 服务（host 网络，Nacos 命名空间 r730，端口 23080 ~ 23085）
.github/workflows/ci.yml  CI：编译、单元测试、逐个模块构建镜像（不推送、不自动部署）
gateway/                  网关（8080）：路由、JWT 鉴权、屏蔽 /internal、请求 ID 和访问日志、Sentinel 限流（规则在 Nacos）
frontend/                 前端（Vue 3 + Vite + ECharts）
alert-service/            价格提醒（8085）：模拟行情 → Kafka price-ticks → 判断提醒条件 → alert-notifications → 写通知
rocketmq-conf/            Broker 配置
collector-py/             Python 采集服务（FastAPI + yfinance + AKShare；sec.py 抓 SEC 公告）
stock-common/             公共代码（统一响应、错误码、全局异常处理、美东交易日时钟、价格计算、XXL-JOB 执行器配置），各服务共用
stock-app/                行情服务（8081，拆分后留下的部分）：行情查询、排行、自选股、缓存；消费 market-data 写日线
  market/                 实体、Mapper、查询服务和接口；/internal/market/** 给其他服务调用（网关不转发）
  cache/                  Redis 键、缓存工具（互斥重建、空值）、降级开关
  rank/                   涨跌 / 成交量排行
  watchlist/              自选股
  market/ingest/          消费采集服务的行情数据：写库（upsert）、清缓存、合并排行重建（防抖）
  resources/db/migration  Flyway 建表脚本
collect-service/          采集服务（8084）：XXL-JOB 调度（执行器 9999）、数据源主备和限流；取到的数据发 RocketMQ 给行情服务
  datasource/             MarketDataSource 接口、HTTP 实现、主备切换、限流
  collect/                采集调度、分布式锁、MarketDataPublisher（发 market-data 消息）
  collect/client/         MarketClient（Feign 查股票池和每只股票最后一个交易日）
  collect/job/            XXL-JOB 任务（每日更新、历史回补）
  resources/db/migration  采集任务表（独立的 Flyway 历史表 flyway_schema_history_collect）
backtest-service/         回测服务（8083）：提交（事务消息）、消费执行、报告；日线通过 Feign 向行情服务获取
  backtest/engine/        回测引擎（纯计算，不依赖 Spring）：K 线、防未来数据的价格序列、指标、组合合并
  backtest/strategy/      策略（双均线、布林带、买入持有、故障演练用策略）和注册表
  backtest/service/       提交（事务消息）、本地事务和回查、消费、死信、执行和生产者预热
  backtest/client/        MarketClient（Feign）和 MarketData（把行情服务的错误翻译成“重试 / 不重试”）
  resources/db/migration  回测表（独立的 Flyway 历史表 flyway_schema_history_backtest）
filing-service/           公告服务（8082）：SEC 公告同步、ES 索引、搜索和 RAG 问答；股票池通过 Feign 向行情服务查询
  filing/client/          采集服务的 SEC 接口；MarketClient（Feign 调行情服务查股票池）
  filing/config/          公告服务自己的配置（FilingProperties）、线程池、Redisson
  filing/job/             XXL-JOB 公告同步任务（执行器 filing-service）
  resources/db/migration  公告表（独立的 Flyway 历史表 flyway_schema_history_filing）
  filing/service/         公告同步、切块、索引消费（暂停开关）、死信
  filing/search/          ES 索引管理（别名、重建）、关键词搜索
  filing/rag/             向量化（熔断）、混合检索（RRF）、问答、引用校验
  resources/es/           索引 mapping（v1、v2）
scripts/deploy_r730.sh    同步到 R730（不覆盖 .env 和数据目录）
scripts/deploy_apps.sh    把源码同步到 R730 并构建 Java 服务镜像；--up 启动容器
scripts/dev_token.py      签发开发用 JWT
scripts/nacos/            Sentinel 规则（网关限流、回测熔断）和发布到 Nacos 的脚本
scripts/xxl-job/          XXL-JOB 建库脚本（官方 3.5.0 表结构 + 本项目的执行器和任务）
scripts/rocketmq/         创建 Topic（回测、公告索引、行情数据，以及可读的死信 Topic）
scripts/bench/            慢查询实验、接口压测、回测压测、搜索和问答压测（rag_bench.py）
scripts/eval/             RAG 评测集（rag_eval_set.json）、评测脚本（rag_eval.py）和每次评测的结果（results/）
```

## 已知限制 / 后续

- 节假日没有维护交易日历：上游返回空即可，代价是节假日的增量任务会带一条“数据只到某天”的说明。
- 股票池从配置文件移除股票时不会自动停用。
- 采集服务是单点（见故障演练）。
- Redis、XXL-JOB 调度中心都是单实例，没有哨兵 / 集群；执行器经 SSH 反向隧道注册，隧道断了调度就失败。
- 网关只校验令牌，没有登录 / 注册和用户表（令牌用脚本签发）；对称密钥（HS256），所有校验方都要持有同一个密钥，改成非对称（RS256）后服务只需要公钥。下游服务信任网关写的 `X-User-Id`，绕过网关直连服务端口就能伪造，所以服务端口只绑 127.0.0.1。
- 服务被强制停止（没有从 Nacos 注销）后的十几秒里，网关仍会把请求转给已停止的实例，返回 500（连接被拒绝）。实测于重启 alert-service 时。
- 价格提醒的行情是模拟的随机游走，不是真实行情；Kafka 单节点、1 副本、没开认证（只监听 127.0.0.1）。提醒规则缓存每 5 秒刷新，其他实例新建的提醒最多晚 5 秒生效。
- 两个网关实例各自在内存里计数限流，实际放行量约为配置值的 2 倍（集群限流要部署 Sentinel Token Server）。
- 容器部署（`deploy/docker-compose.apps.yml`）用 host 网络：XXL-JOB 执行器（23997、23998）只能监听所有网卡，部署后实测经 Tailscale 能连上（有访问令牌保护）。局域网一直是挡住的（ufw 默认拒绝），但 Tailscale 的 `ts-input` 链排在 ufw 前面、放行所有经 `tailscale0` 进来的连接，所以 ufw 规则对 Tailscale 无效；改为在 `raw` 表 PREROUTING 丢弃这两个端口的 Tailscale 流量，实测外部超时、本机调度正常。Sentinel 的命令端口同样监听所有网卡且没有认证，已经去掉（不引入 `sentinel-transport-simple-http`，规则只从 Nacos 读）。CI 不自动部署（服务器没有公网 IP）。
- XXL-JOB 失败告警还没配邮件。
- 配置中心的内容以仓库里的 `scripts/nacos/config/` 为准，在控制台上改过要同步回来；没有用 Nacos 的灰度发布和历史版本回滚做演练。Sentinel 规则仍在 public 命名空间，本地开发和 R730 共用一份。被拒绝的错误配置只记日志，没有告警。
- 链路追踪采样率 100%，Zipkin 用内存存储（最多 30 万个 span，重启清空），没有按错误 / 慢请求的尾部采样；网关访问日志里的 `X-Request-Id` 和 traceId 是两套编号（日志行里两者都有）。
- RocketMQ 单 NameServer、单 Broker，没有开 ACL（只监听 127.0.0.1）；异步刷盘，断电可能丢最近的消息，没有“超时未完成任务”的补偿扫描。
- 回测只做多、日线级别，不考虑停牌和涨跌停，没有仓位管理和再平衡。
- ES 单节点、无副本、没有快照；HTTP 没开 TLS（只监听 127.0.0.1）。只抓最近一年的公告，8-K 只取前两个 EX-99 附件。
- 问答是纯 CPU 推理，一次几十秒，同一时间只处理 1 个；没有重排序、没有多轮对话。评测集只有 36 题、一个人标注，答对与否按数字匹配判断（查不出“数字对、期间说错”）。
- 期间过滤只处理问题里明确写出的期间；“去年”“最近一个季度”这类相对时间不过滤。问财年时要传 `symbol`（要按公司的财年末算日期），财年不在年底结束的公司问“2025 年”有歧义，也不过滤。
- 章节拆分依赖独占一行的 “Item 1A.” 标题，摩根大通 10-Q 这类版式不同的公告大部分落在 “Cover” 里。
- 只有摩根大通的 30 篇公告按切块规则第 3 版重建过，其余仍是第 2 版（`reindex-outdated` 可以补齐）。
- 查询改写后 BM25 只用英文关键词，但原问题仍参与一路向量检索，问题里夹带的指令还会影响这一路（见面试问答第 4 节）。
- 索引和问答在同一台机器上抢 CPU：问答实测、重建索引前先暂停索引消费。
- RocketMQ 5.5.0 的 `TransactionalOpBatchService` 在事务消息之后会空转占满一个核（上游已在开发分支修复），记录为已知问题，见面试问答第 8 节。
- 应用日志的时间按本机时区显示；业务代码、JDBC、JSON 都用 UTC。
- RocketMQ 镜像的日志时间写死东八区（logback 配置），与其他服务的 UTC 日志对照时要换算。
- 备份：`scripts/backup_mysql.sh`（mysqldump，保留 7 天，已在 R730 上试跑成功）；需在 R730 的 crontab 中加入每日任务（见下方“需要手动完成”）。备份与 `/data` 系统备份同在一台机器上，不算异地，但数据可重新采集。

## 需要手动完成

0. **XXL-JOB 执行器端口的拦截规则要持久化**（需要 sudo，2026-12-10 已临时生效）：把 `-A PREROUTING -i tailscale0 -p tcp --dport 23997:23998 -j DROP` 作为 `*raw ... COMMIT` 段追加到 `/etc/ufw/before.rules` 和 `before6.rules` 末尾，开机时由 ufw 加载。验证：从开发电脑 `curl -m 4 http://<r730>:23997/` 应该超时。
0. **服务器上已经跑着容器时在本地开发**：本地启动的服务设 `XXL_JOB_ENABLED=false`、`STOCK_ALERT_SIMULATOR_ENABLED=false`，避免和服务器上的实例抢采集任务、重复推行情；本地实例注册在 Nacos 的 public 命名空间，和服务器上的 r730 互相发现不到。发版：`bash scripts/deploy_apps.sh --up [服务名…]`。
1. **修改 XXL-JOB 调度中心默认密码**：打开 <http://127.0.0.1:28080>，用 `admin` / `123456` 登录后立即修改（右上角“修改密码”）。
2. 在 R730 上执行 `crontab -e`，加入一行（每天 02:40 UTC 备份）：
```
40 2 * * * /data/stock-platform/scripts/backup_mysql.sh >> /data/stock-platform/backups/backup.log 2>&1
```
