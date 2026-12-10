# 第 5 阶段面试问答：拆微服务、网关、部署

进度：多模块改造、Nacos、拆出 filing / backtest / collect 三个服务（单体剩下的就是行情服务）、网关、Sentinel、Docker / CI、Kafka 价格提醒都已完成。服务已用容器部署在 R730 上（两个网关 + 五个服务 + Nginx）。

## 1. 拆分方案

现状（拆之前单体里各包的依赖）：

| 包 | 依赖 |
|---|---|
| backtest | 直接读 market 的 `StockDailyMapper`、`CorporateActionMapper`、`StockService` |
| collect | 直接写 market 的日线、拆股分红、采集日志表；写完清缓存、刷新排行 |
| rank / watchlist | 用 market 的 mapper 和 service |
| filing | 只依赖 common / config，和行情完全独立 |

目标：

| 服务 | 包含 | 拥有的表 |
|---|---|---|
| stock-common（jar） | 统一响应、错误码、全局异常、交易日时钟、价格计算 | — |
| collect-service | 采集、数据源主备、采集任务 | 采集日志 |
| market-service | 行情查询、排行、自选股、缓存 | stock、stock_daily、corporate_action |
| backtest-service | 回测（RocketMQ 事务消息 + 消费） | 回测任务、结果 |
| filing-service | 公告同步、ES、RAG | 公告、公告块 |
| gateway | Spring Cloud Gateway 统一入口 | — |

拆分顺序按依赖从少到多：filing（没有依赖）→ backtest（读行情改成 Feign）→ collect（写完通知改成消息）→ market 留在原处。每一步单体都能跑。

**Q：按什么拆？**
按数据归属和依赖方向拆，不按代码量。每张表只归一个服务写，其他服务要数据就调接口或者订阅消息。现在还是一个 MySQL 实例，但表的归属先定死，以后真要分库不用改代码。

**Q：共享一个数据库算微服务吗？**
算“共享实例、表按服务归属”。真正的问题不是一个实例，而是两个服务读写同一张表：表结构一改，两个服务都得跟着发版，就退化成“分布式单体”。所以回测不再直接读日线表，而是调行情服务的接口。

**Q：filing 为什么也单独拆？**
它和行情没有任何依赖，最容易拆；而且它依赖 ES 和大模型，一次问答几十秒、要限流，故障域和行情查询完全不同，放在一起，大模型卡住会拖住行情接口的线程。

## 2. Maven 多模块

- 根目录 `pom.xml` 是父工程（`packaging pom`）：模块列表 + `dependencyManagement` 统一版本，导入 Spring Cloud 2025.0.3、Spring Cloud Alibaba 2025.0.0.0 的 BOM。
- `stock-common` 是普通 jar：把 `common` 包整体搬过去（`git mv`，保留历史），包名不变，所以业务代码一行没改。全局异常处理也在里面，各服务的启动类都在 `com.example.stock` 下，组件扫描能扫到。
- `stock-common` 里 web、validation 依赖标成 `optional`：全局异常处理要编译 Spring MVC 的类，但不把 Tomcat 传给依赖方；以后的网关是 WebFlux，不依赖它。

**踩坑：导入 BOM 改了已有依赖的版本**
加上 Spring Cloud Alibaba 的 BOM 后，用 `mvn dependency:list` 对比改造前后的依赖：226 个里 10 个换了版本、1 个新增、1 个消失，`rocketmq-client` 从 5.3.2 降到 5.3.1，`fastjson` 从 1.2.83 换成了 2.x 的兼容包，guava 从 32 升到 33。代码照样能编译、测试也全过，不对比根本发现不了。
解决：在父工程 `dependencyManagement` 里直接写这几个依赖的版本，钉回原来的值。直接声明的版本优先于 import 进来的 BOM（同为 import 时先声明的优先）。再对比一次，只多了 stock-common 一项。

**Q：版本怎么选？**
Spring Cloud Alibaba 要和 Spring Cloud、Spring Boot 一一对应：Boot 3.5.x ↔ Spring Cloud 2025.0.x ↔ SCA 2025.0.x；2025.1.x 是给 Boot 4.0 的，不能看最新就用。Nacos 服务端用和 BOM 里 nacos-client 相同的 3.0.3。

**Q：公共模块会不会越来越大？**
会，这是常见的坑：什么都往 common 里放，最后每个服务都依赖一个巨大的包，改一行全部重新发版。规则：只放和业务无关、每个服务都要的东西（响应格式、错误码、时间工具）；实体类、Mapper 不放，服务之间交换数据用各自接口的 DTO。

## 3. Nacos 部署

- R730 上 docker compose 加 `nacos/nacos-server:v3.0.3`，单机模式、内置存储（数据在 `/data/stock-platform/nacos/`），堆 512M。
- 端口都只绑 127.0.0.1：23848（HTTP）、24848（gRPC）、23849（控制台）。
- 开启鉴权：匿名访问接口返回 403；令牌和服务端身份标识随机生成，只写在服务器 `.env` 里（不经过开发电脑，也不打印）。

**Q：为什么 gRPC 端口是 24848，不能随便选？**
Nacos 2.x 起客户端和服务端之间用 gRPC 长连接（注册、心跳、推送），客户端只配一个地址，gRPC 端口按“HTTP 端口 + 1000”自己算。应用连的是隧道的 23848，所以 gRPC 必须在 24848，映射到容器里的 9848。只转发 23848 的话，客户端会报连接失败。

**Q：为什么开鉴权？只监听本机也要吗？**
Nacos 出过多次未授权访问的漏洞，默认不开鉴权时任何能连上的人都能注册假服务、改配置。只监听本机降低了暴露面，但开鉴权的成本很低，养成习惯。3.x 的 Docker 镜像要求必须设置令牌和身份标识，否则不启动。

**Q：内存限制为什么是 1.5G，堆才 512M？**
实测限制 1G 时启动后容器内存就到了 886M：堆之外还有元空间、直接内存（gRPC 用 Netty）、线程栈。限制太紧会被 OOM Killer 直接杀掉，日志里看不到 Java 异常。

**Q：为什么用内置存储，不用 MySQL？**
单机、只做注册中心和少量配置，内置存储够用，也不依赖 MySQL 的启动顺序。集群模式必须用外置数据库（各节点共享配置数据）。

## 4. 注册到 Nacos

- `stock-app` 加 `spring-cloud-starter-alibaba-nacos-discovery`；`server-addr` 是 127.0.0.1:23848，账号 nacos，密码放 `application-local.yml`。
- 注册 IP 固定写 127.0.0.1：所有服务都在开发电脑上跑，不写的话会自动挑一块网卡（可能是 Tailscale 或局域网地址），换网络就连不上。
- `NACOS_ENABLED=false` 可以关掉注册，没开隧道时单体照常运行。

验证（2026-12-10）：启动日志 `nacos registry, DEFAULT_GROUP stock-app 127.0.0.1:8080 register finished`；用 Nacos 接口查实例列表：`127.0.0.1:8080`，healthy=true，ephemeral=true（临时实例）。接口照常返回。

**踩坑：密码错了应用直接起不来**
第一次启动时本地配置里还没有 Nacos 密码，日志 `ErrCode:403 ... User not found! Please check user exist or password is right!`，应用随即退出。原因是 Spring Cloud Alibaba 的注册默认 fail-fast：注册失败就让启动失败，而不是带着“没注册上”的状态继续跑。
这个默认值是合理的：服务起来了却没注册，网关和其他服务都找不到它，比直接起不来更难排查。本地开发时如果确实不需要注册，用 `NACOS_ENABLED=false` 显式关掉。

**Q：临时实例和持久实例有什么区别？**
临时实例（默认，ephemeral=true）靠客户端的 gRPC 长连接维持：连接断了（进程被杀、网络断）服务端就把实例删掉，不需要服务端主动探测。持久实例由服务端主动做健康检查，不健康只标记、不删除，适合 MySQL 这类不会自己注册的服务。业务服务用临时实例。

**Q：服务正常停止和被 kill -9，Nacos 里有什么不同？**
正常停止时 Spring 会调用注销，实例立刻消失；kill -9 来不及注销，要等服务端发现 gRPC 连接断开才删除。这段时间里调用方可能还拿到这个实例，所以调用方要有超时和重试（下一步 Feign 演练）。

## 5. 拆出 filing-service（第一个服务）

做法：
- `filing` 包整体 `git mv` 到新模块 `filing-service`，包名不变。启动类放在 `com.example.stock` 下，组件扫描覆盖 stock-common 里的全局异常处理和 XXL-JOB 执行器配置。端口 8082，单体还在 8080（加网关前分别访问）。
- **配置**：单体的 `StockProperties` 里行情、缓存、回测、公告、RAG 都在一起；公告服务只带自己用的 `FilingProperties`（collector / filing / rag），单体删掉 filing、rag 两段。
- **股票池**：以前直接读单体配置里的 pool；现在 stock 表归行情服务，公告服务用 OpenFeign 调 `GET /api/stocks`，服务名 `stock-app` 由 LoadBalancer 从 Nacos 解析成地址。超时设成连接 2 秒、读 5 秒。
- **数据库**：同一个 MySQL 实例和库，公告服务只读写 `sec_filing`、`sec_filing_content`。
- **Flyway**：公告服务用自己的历史表 `flyway_schema_history_filing`，原来的 V4、V5 合并成 V1（`CREATE TABLE IF NOT EXISTS`，带上 V5 加的列）。单体删掉 V4、V5，配置 `ignore-migration-patterns: "*:missing"`。
- **XXL-JOB**：执行器配置移到 stock-common（`@ConditionalOnClass`，依赖是 optional），每个服务是独立的执行器：公告服务 appname `filing-service`、端口 9998，调度中心经反向隧道 29998 回调。调度中心里新建执行器、把公告同步任务挂过去的 SQL 在 `scripts/xxl-job/split_filing_executor.sql`。
  执行时还踩了个小坑：脚本原来用 `. ./.env` 读密码，但 `.env` 里 `SEC_USER_AGENT` 的值带空格、没加引号，当成 shell 执行就报错（`set -e` 让脚本在执行 SQL 之前就退出了，没有改到一半）。改成按行 grep 需要的变量，`init_db.sh` 一起改了。执行后调度中心的注册表里两个执行器都在（`127.0.0.1:29999`、`127.0.0.1:29998`），从 R730 访问 29998 的心跳接口返回 200。
- **RocketMQ**：生产者组改成 `filing-producer`（单体里是回测的 `backtest-producer`）；消费者组、Topic 不变，所以拆分前没消费完的消息由公告服务接着消费。
- 评测脚本、压测脚本的地址改成环境变量 `FILING_BASE`，默认指向 8082。

验证（2026-12-10）：
- 两个服务都注册到 Nacos：`stock-app 127.0.0.1:8080`、`filing-service 127.0.0.1:8082`，都是 healthy。
- 单体 Flyway：`Successfully validated 5 migrations`、`Schema is up to date`，没有因为 V4、V5 缺失而失败。公告服务：新建历史表、基线 0、执行 V1（表已存在，不受影响）。公告 337 篇、全部 INDEXED，和拆分前一样。
- Feign：`POST /api/filings/sync?symbols=ZZZZ` 返回 `40400 不在股票池中: ZZZZ`，说明股票池是从行情服务查到的（本地已经没有 pool 配置）。
- RAG 检索评测（32 题）：Hit@1 84%、Hit@5 100%、MRR@5 0.92，和拆分前完全一致。

**踩坑：拆完后单体的 /api/filings 返回 500**
拆走以后单体里这个路径不存在了，期望 404，实际返回 500 并打了 ERROR 日志。原因是 Spring 6.1 起，找不到路径抛 `NoResourceFoundException`，全局异常处理没有单独处理它，落进了兜底的 `Exception` 分支。请求方法不对（`HttpRequestMethodNotSupportedException`）也一样。这个问题拆分前就有，只是没人访问不存在的路径。补了两个处理：40404 接口不存在、40500 方法不支持。

**Q：为什么股票池不直接在公告服务里再配一份？**
两份配置迟早不一致：行情服务加了一只股票，公告服务忘了改，就悄悄少抓。股票表归行情服务，别的服务要用就问它。代价是公告同步依赖行情服务：行情服务挂了同步直接失败（503），不退回本地列表。同步是每天一次的批处理，失败会报警、第二天自动重跑，比用一份过期的列表安全。

**Q：Feign 调用经过了哪些步骤？**
接口上的 `@FeignClient(name = "stock-app")` 在启动时生成代理；调用时 LoadBalancer 从 Nacos（客户端有本地缓存，Nacos 通过 gRPC 推送变化）取出 stock-app 的实例列表，按轮询选一个，拼成 `http://127.0.0.1:8080/api/stocks` 发请求，再把 JSON 解码成 `ApiResponse<List<StockBrief>>`。没有可用实例时直接抛异常，不会发请求。

**Q：两个服务共用一个库，Flyway 怎么分？**
各用各的历史表、各管各的脚本，版本号互不影响。已经执行过的脚本不能改内容（Flyway 校验 checksum），所以没有改单体历史表里的记录，而是让单体忽略“已执行但本地找不到”的脚本，公告服务用幂等的建表语句从 V1 开始。新库上两个服务不管谁先启动都能建出完整的表。

**Q：拆服务时 RocketMQ 消息会不会丢？**
消费者组和 Topic 没变，消费进度存在 Broker 上（按消费者组记录）。单体停掉、公告服务启动后，用同一个消费者组从上次的位置继续消费。要避免的是两个服务同时用同一个消费者组订阅不同的东西，那样消息会被分到不该消费的一方。

## 6. 拆出 backtest-service

和公告服务不同，回测原来**直接查行情的表**（`stock_daily`、`corporate_action`），这是拆分真正要改的地方。

做法：
- 行情服务加内部接口 `GET /internal/market/stocks/{symbol}/series?from=&to=`，一次返回不复权日线和拆股分红。路径统一以 `/internal` 开头，以后网关不转发这个前缀，外部访问不到。
- 返回**原始价格 + 公司行动**，复权仍由回测引擎自己算。行情服务不需要知道回测用哪种复权，数据约定（库里存不复权价，复权在使用时计算）也不变。
- 回测服务里 `MarketClient`（Feign 接口）外面包一层 `MarketData`，把对方的错误翻译成本项目的异常，决定任务重试还是直接失败。
- 回测配置拆成 `BacktestProperties`，线程池、Clock 搬过去；单体删掉回测的配置、线程池、RocketMQ 依赖。
- 回测表 V3 改成回测服务的 V1（`IF NOT EXISTS`），独立历史表 `flyway_schema_history_backtest`；单体的 `ignore-migration-patterns: "*:missing"` 同时盖住 V3、V4、V5。
- RocketMQ 的生产者组、消费者组、Topic 都不变。生产者组不变很重要：事务消息的回查是 Broker 按**生产者组**找一个在线实例去查本地事务状态，组名变了，拆分前留下的半消息就没人回查。

验证（2026-12-10，本地电脑跑三个服务，中间件在 R730）：
- 三个服务都注册到 Nacos；回测服务 Flyway 建历史表、基线 0、执行 V1（表已存在，无变化）。
- 同一组参数（布林带、20 只股票、2015-03-02 ~ 2026-12-04、手续费和滑点各 0.05%）拆分前后的报告**逐字节一致**：收益 1.004592、最大回撤 0.174277、1015 笔交易，净值曲线、成交、分股票统计三个 JSON 字段的 MD5 都相同。
- 5 只股票、2018 ~ 2026 的双均线：执行 702 ms（含 5 次 Feign 取数），提交到查到 SUCCESS 共 2.7 s（含 RocketMQ 投递和轮询间隔）。
- 停掉行情服务后提交回测：20 ms 返回 503 “行情服务暂时不可用”。行情服务正常停止时会从 Nacos 注销，LoadBalancer 拿不到实例直接失败，不用等连接超时。

**踩坑 1：Feign 把 LocalDate 拼成了 2015/1/16**
第一次端到端回测一直不结束。日志里请求是 `series?from=2015/1/16&to=2026/12/4`，行情服务按 ISO 格式解析失败返回 400。Spring Cloud OpenFeign 把 `@RequestParam` 转成字符串时，用的是没有配置日期格式的转换服务，`LocalDate` 按本地化短格式输出。修法是注册一个 `FeignFormatterRegistrar`，开启 ISO 格式（`DateTimeFormatterRegistrar.setUseIsoFormat(true)`）。单元测试 mock 了 Feign 接口，所以没发现，只有真正发 HTTP 请求才暴露。

**踩坑 2：对方返回 400，任务却一直在重试**
同一个问题还暴露了重试判断的漏洞：`FeignException.BadRequest` 不是 `BizException`，被当成临时失败，RocketMQ 10s / 30s / 1min 地重投。4xx 说明请求本身有问题，重试多少次结果都一样。改成：404 → 股票不存在（永久失败）；其他 4xx → `IllegalArgumentException`（永久失败，错误信息写进任务）；5xx、超时、连不上、没有实例 → 原样抛出，交给 RocketMQ 重投。补了 `MarketDataTest` 覆盖这几种情况。
修好重启后，那条一直在重试的消息第 4 次投递成功，结果和拆分前一致。这也说明消费重试 + 幂等领取的设计在拆服务时起了作用：bug 修好之前任务没丢，修好后自动完成。

**Q：回测为什么不继续直接读行情的表？反正是同一个库。**
直接读表意味着行情服务改表结构（比如以后日线分表、换存储、加缓存）时，必须同时改回测服务并一起发布，两个服务就拆不开。改成接口后，表是行情服务的内部实现，接口不变就互不影响。代价是多一次网络调用和序列化：20 只股票 10 年日线，每只一次调用、几十 KB，和回测计算比可以忽略；真成为瓶颈时可以改成批量接口或在回测侧缓存。

**Q：为什么返回不复权价，而不是直接返回复权后的价格？**
复权方式是使用方的事：回测里指标用后复权价、成交用原始价（拆股调整持股数、分红计入现金），两种价格都要。行情服务如果只给复权价，回测就算不对成交；如果按回测的需要给，行情服务就要懂回测的规则。给原始数据 + 公司行动，各服务按自己的口径计算，和库里的数据约定一致。

**Q：Feign 调用失败，回测任务怎么处理？**
按失败原因分：股票不存在、参数不对这类 4xx，重试也没用，任务直接标记 FAILED 并记录原因；行情服务挂了、超时、5xx 是临时的，抛异常让 RocketMQ 稍后重投（10s、30s、1min），3 次都失败进死信队列，死信消费者把任务标记 FAILED。提交接口则同步校验股票，行情服务不可用直接返回 503，不让用户以为任务已经在跑。

**Q：内部接口怎么保证外部访问不到？**
现在靠约定：路径以 `/internal` 开头，下一步做网关时路由只转发 `/api/**`，并显式拒绝 `/internal/**`；服务本身不直接对外。更严格的做法是服务间调用带签名或 token（网关不转发这个请求头），或者内部接口用单独的端口。这个项目先用路径约定，网关做好后验证外部访问 `/internal` 返回 404。

## 7. 拆出 collect-service：采集写库改成发消息

拆分前，采集线程取到数据后直接写 `stock_daily`、`corporate_action`，再清缓存、批次结束后重建排行。这些表归行情服务，所以拆开后采集服务**只负责取数**：

```
XXL-JOB / 手动接口 ──▶ collect-service ──Feign──▶ 行情服务 /internal/market/collect-targets（股票池 + 每只最后一个交易日）
                         │ 每只股票：取数（重试、主备切换、限流）
                         ▼
               RocketMQ market-data（一只股票一条，Key=代码）
                         ▼
               行情服务 MarketDataConsumer：upsert 日线和拆股分红 → 缓存版本号 +1 → 排行重建（防抖，合并成一次）
```

做法：
- 消息契约 `MarketDataMessage` 放在 stock-common，两边用同一个类；改字段只加不删。
- 采集服务同步发送，Broker 确认 SEND_OK 才把任务记为 SUCCESS；发送失败任务记 FAILED，下次每日更新从库里最后一天重新采。没有用事务消息：发送前没有要一起提交的本地写操作。
- 行情服务消费：写入是 upsert（唯一键 `stock_id + trade_date`），缓存失效是版本号 +1，重复消费无害，不需要去重表。失败抛异常，RocketMQ 重投，用完次数进死信队列。
- 排行重建：以前在批次结束时调用。拆开后行情服务不知道一个批次什么时候结束，改成**防抖**：每条消息把重建往后推 3 秒，最后一条处理完、安静 3 秒后只重建一次。
- XXL-JOB：采集任务跟着去了采集服务，执行器端口 9999 / 反向隧道 29999 改由采集服务使用，隧道命令不用改；调度中心里执行器换成 `collect-service`（`scripts/xxl-job/split_collect_executor.sql`）。单体不再依赖 xxl-job-core。
- `collect_task_log` 表归采集服务（独立 Flyway 历史表）。这张表原来在单体的 V1 里建，已执行的脚本不能改，所以全新的库要先启动行情服务再启动采集服务（采集服务的 V1 是 `IF NOT EXISTS`）。

验证（2026-12-10，本地电脑跑四个服务，中间件在 R730）：
- 回补 AAPL、MSFT、INTC 的 11 月以后数据：3 条消息，行情服务各用 0.2 ~ 0.4 秒写完；排行只重建了 1 次。11-01 ~ 12-04 已有的 24 行里 23 行没有变化（upsert 值相同不更新 `updated_at`），12-04 那行被更新：它是 12-04 收盘后当晚采的，上游之后修正了成交量。
- 每日更新：17 只从 12-05 补到 12-09，3 只已是最新被跳过；之后 20 只股票都到 12-09，排行重建为 20 只。
- 演练：提交 6 只股票的回补后立刻停掉行情服务。6 个采集任务全部 SUCCESS；Broker 上 `market-data-consumer` 积压 3 条。行情服务重启后 3 条都补上，积压归零，排行重建 1 次。其中 PFE 那条在旧进程停止时正在消费，消费失败后进了 `%RETRY%market-data-consumer`，约 10 秒后重新投递成功。

**踩坑：用 GROUP_CONCAT 算 MD5 对比数据，前后“一样”是假的**
第一次对比时，条数从 24 变成 27，MD5 却完全相同。原因是 `GROUP_CONCAT` 默认只保留 1024 个字符（`group_concat_max_len`），多出来的被截掉了，前后算的都是前 1024 个字符。调大到 1000000 再算，并只比较重叠的日期区间。用哈希对比数据时，要先确认被哈希的内容是完整的。

**Q：为什么不让采集服务直接写日线表？反正是同一个库。**
那样两个服务写同一张表：表结构、校验规则（过滤明显错误的数据）、写完要清哪些缓存，都得两边同步改，行情服务的缓存一致性也保证不了（别人写了它不知道）。现在只有行情服务写，写库和清缓存在同一个地方。

**Q：为什么用消息，而不是 Feign 调行情服务的写接口？**
同步调用时，行情服务慢或者挂了，采集线程就跟着卡住或失败，而采集本身（请求上游、有限流）很贵，失败了要重新请求上游。用消息后，Broker 确认收下就算采集成功，行情服务恢复后自己补；演练里停掉行情服务，采集照常完成。代价是最终一致：任务显示 SUCCESS 时，数据可能还没写进库（正常几百毫秒），出问题时要去 RocketMQ 控制台看积压和死信。

**Q：一条消息几百 KB，会不会太大？**
回补 2015 年至今约 3000 根日线，JSON 约 300 KB；RocketMQ 默认消息上限 4 MB，超过 4 KB 的消息体客户端会自动压缩。真要回补更长时间，可以按年拆成多条消息，消费端是 upsert，拆开后顺序无所谓。

**Q：消息乱序会不会有问题？**
同一只股票可能同时有回补和每日更新两条消息，并发消费顺序不定。因为两条消息里同一天的数据相同（都来自上游），upsert 后结果一样，所以不需要顺序消息。如果以后消息里带“修正后的数据”，就要按股票代码做顺序消息，或者带版本号只接受更新的数据。

**Q：排行为什么用防抖，而不是采集服务最后发一条“批次结束”？**
消息是并发消费的，“批次结束”可能比数据消息先被处理，排行就会少几只股票；要保证顺序就得用顺序消息或者让行情服务数到齐了才重建（要知道批次里有几只），复杂很多。防抖的代价是最后一条消息之后要多等 3 秒，排行稍晚一点更新，对日线级别的排行没有影响。

## 8. 网关：统一入口和鉴权

做了什么：Spring Cloud Gateway（WebFlux）监听 8080，按路径转发到各服务，`lb://服务名` 经 Nacos 选实例。网关上做 JWT 校验、用户身份传递、屏蔽内部接口、请求 ID 和访问日志。

验证（2026-12-10，本地）：公开接口 200；自选股不带令牌 401，只带 `X-User-Id` 也是 401，带令牌 200；运维接口用普通用户令牌 403，管理员令牌正常转发；`/internal/...` 和 `/api/../internal/...` 在网关返回 404；伪造 `X-User-Id: 1` 加用户 902 的令牌提交回测，任务归 902。

**Q：下游服务怎么知道用户是谁？会不会被伪造？**
网关校验令牌后，先删掉请求里的 `X-User-Id`，再写入令牌里的 `sub`。下游只认这个请求头，不再验签。前提是下游端口不能被外部直接访问：本项目所有服务只监听 127.0.0.1。生产环境一般再加一层：服务间 mTLS 或者网关签一个内部令牌，下游校验来源。

**Q：为什么用 JWT，不用 Session？**
网关和服务都是无状态的，可以随意加实例；校验令牌只需要密钥，不用查 Redis。缺点是令牌发出去就收不回：要“踢人下线”就得维护黑名单（Redis 里存被吊销的 jti，令牌有效期内有效），或者把有效期缩短、配合刷新令牌。

**Q：HS256 和 RS256 怎么选？**
HS256 是对称密钥，签发方和所有校验方共用一个密钥，任何一个校验方泄露了密钥都能伪造令牌。RS256 用私钥签、公钥验，校验方只拿公钥。本项目只有网关校验、令牌用脚本签，HS256 足够；有了独立的认证服务之后应该换 RS256（网关通过 JWKS 地址拉公钥，支持密钥轮换）。

**Q：屏蔽 `/internal` 为什么要先规范化路径？**
只按前缀匹配的话，`/api/../internal/x`、`/api/%2e%2e/internal`、`//internal` 都能绕过。我的过滤器先解码、去掉 `.`、`..` 和空段，再判断任一段是不是 `internal`。更稳的做法是内部接口单独一个端口或者单独的服务名，网关根本不配到它的路由。

**Q：网关用 WebFlux，有什么要注意的？**
网关是事件循环模型，线程很少，过滤器里不能有阻塞调用（同步 JDBC、`Thread.sleep`、阻塞的 HTTP 客户端），否则一个慢请求就占住一个事件循环线程，整个网关吞吐下降。所以公共模块里基于 Servlet 的类（全局异常处理等）不能被网关扫描到，网关的包名特意和它们分开。

## 9. Sentinel：限流和熔断

做了什么：
- 网关限流：规则放 Nacos（dataId `gateway-flow-rules`），改了就实时推到网关。行情 300 QPS；公告搜索 150 QPS；问答按客户端 IP 每 60 秒 3 次（问答一次要几十秒 CPU）。超限返回 429 和 JSON。
- 回测服务调行情服务加熔断（资源 `market-series`）：慢调用比例（RT > 2 秒的比例超过 50%，至少 5 次）和异常比例两条规则，熔断 30 秒。

验证（2026-12-10，本地）：问答前 4 次通过，第 5 次 429（比配置多放过 1 次，推测是热点参数限流第一个窗口的计数方式）。把行情改成 5 QPS 后发 40 个并发请求，5 个 200、35 个 429；改回 300 后 40 个全部 200，不用重启。熔断单元测试：连续 5 次 503 后熔断打开，之后不再调用行情服务，异常按“可重试”处理；404 不会触发熔断。

**Q：限流算法有哪些？Sentinel 用的是什么？**
固定窗口（简单，但窗口边界会有 2 倍突发）、滑动窗口（Sentinel 默认的 QPS 统计，用环形数组存多个小窗口）、漏桶（匀速排队，Sentinel 的“排队等待”效果）、令牌桶（允许一定突发，Guava RateLimiter；Sentinel 的“预热”效果类似）。网关的热点参数限流（按 IP）用的是令牌桶。

**Q：限流在网关做还是在服务里做？**
都要。网关挡住外部的突发流量，保护整个系统；服务里保护自己的关键资源（比如问答同一时间只跑 1 个，回测线程池满了就拒绝），因为服务还会被其他服务调用，不经过网关。

**Q：熔断和重试一起用要注意什么？**
重试会放大流量：下游已经慢了，每个请求再重试 3 次，下游压力变 4 倍。所以先熔断：熔断打开后直接失败，不再调用；回测这边把“熔断打开”当成可重试错误，交给 RocketMQ 的延迟重试，过一段时间再来，而不是马上重试。404 这类业务错误不能算进熔断，不然一个不存在的股票代码就能把整个调用熔断掉。

**Q：规则为什么放 Nacos，不放配置文件？**
限流阈值经常要临时调整（大促、发现慢接口），改文件要重启。放 Nacos 后由 Sentinel 的数据源监听变更，秒级生效。缺点是控制台上改的规则不会写回 Nacos（官方控制台只推到客户端内存），所以本项目只改 Nacos，不用控制台改。

## 10. Docker 和 CI

做了什么：
- 一个通用的多阶段 `Dockerfile`：构建阶段用 Maven（BuildKit 缓存 `~/.m2`），`--build-arg MODULE=` 选模块；运行阶段用 JRE，Spring Boot 分层 jar（依赖层很少变，改代码只重建最后一层），非 root 用户，时区 UTC。
- `deploy/docker-compose.apps.yml`：六个服务在 R730 上跑容器，密码从服务器的 `.env` 读，必填项缺了 compose 直接报错（`${VAR:?}`）；健康检查用 actuator，`depends_on` 等行情服务健康了再启动依赖它的服务。
- GitHub Actions：`mvn verify` 跑全部单元测试，通过后逐个模块构建镜像（只构建不推送）。

验证：R730 上六个镜像都构建成功（550 ~ 718 MB）。第一次构建出来的镜像启动时报 “create Sentinel log base directory error”：用 `useradd --system` 建的用户没有家目录，而 Sentinel 和 Nacos 客户端把日志写在 `$HOME/logs`。改成建家目录后不再报错。容器还没有启动替换本地服务（要先在服务器 `.env` 里加 Nacos 密码和 JWT 密钥）。

**Q：为什么用多阶段构建？**
构建需要 JDK 和 Maven（几百 MB），运行只需要 JRE 和 jar。多阶段构建只把 jar 拷到运行镜像，镜像小，也不会把源码和构建工具带上线。

**Q：分层 jar 有什么用？**
普通的 fat jar 是一层，改一行代码整个 jar（几十 MB，大部分是依赖）都要重新推送。分层后依赖、Spring Boot 加载器、快照依赖、应用代码各一层，平时只有最后一层（几百 KB）变化，构建和拉取都快。

**Q：容器里 JVM 内存怎么设？**
JDK 10 以后 JVM 能识别容器的内存限制。我显式设 `-Xmx` 并留出一部分给元空间、线程栈、直接内存（堆大约是容器限制的一半到 60%），否则堆用满之前容器就被 OOM Killer 杀掉，日志里什么都看不到。另外加 `-XX:+ExitOnOutOfMemoryError`，OOM 了直接退出，让 Docker 重启，而不是半死不活地继续跑。

**Q：为什么用 host 网络？**
RocketMQ Broker 向 NameServer 注册的地址是 127.0.0.1:23911（为了让开发电脑经隧道访问），容器用桥接网络的话，容器里的 127.0.0.1 是容器自己，连不上 Broker。用 host 网络最简单，代价是端口隔离没了：XXL-JOB 执行器和 Sentinel 的命令端口只能监听所有网卡（见下面“部署时踩的坑”）。更好的做法是 Broker 配两个监听地址（内部和外部各一个）。

**Q：CI 为什么不自动部署？**
服务器在内网（只有 Tailscale 地址），GitHub 托管的机器连不到。要自动部署可以在服务器上装一个自托管 Runner，或者推镜像到仓库、服务器定时拉取（类似 Watchtower）。目前部署由开发电脑执行脚本，脚本只打包 Git 管理的文件（`git ls-files`），本地的密钥文件不会被带上去。

## 11. Kafka 价格提醒

做了什么：模拟行情 → `price-ticks` → 判断提醒 → `alert-notifications` → 写通知。行情是**模拟**的（以最近一个交易日的收盘价为起点，每秒每只股票一跳，几何随机游走），项目不接实时行情。

验证（2026-12-10，本地跑服务，Kafka 在 R730）：AAPL 收盘 352.27，设 “≥ 352.97” 的提醒，约 4 秒后在第 89 跳（模拟价 357.0462）触发；从这一跳的时间到通知写入数据库 1.18 秒（包含两次 Kafka 收发和一次数据库写入；跨两地的隧道，延迟主要在网络上）。往 `price-ticks` 写一条不是 JSON 的坏消息：重试后进了 `price-ticks.DLT`，消费位点继续前进，三个分区积压都是 0。

**Q：已经有 RocketMQ 了，为什么还要 Kafka？**
各用在擅长的地方。回测、索引用 RocketMQ：要事务消息、延迟重试、死信队列，消息量小但每条都重要。行情推送是高吞吐的流式数据，Kafka 按分区顺序写磁盘、消费者自己管理位点，吞吐更高；数据可以按时间保留并重放（例如新上线的消费者从头算一遍）。实际项目一般只选一个，这里是为了对照两种模型。

**Q：怎么保证同一只股票的行情按顺序处理？**
Key 用股票代码，同一个 Key 总是进同一个分区，一个分区同一时间只被消费组里的一个线程消费。所以同一只股票的行情是按顺序处理的，同一条提醒也不会被两个线程同时判断。分区数（3）就是并行度上限，加消费者超过 3 个也没用。

**Q：先发通知再改状态，还是先改状态再发通知？**
先发通知。先改状态的话，改完、发通知之前进程挂了，这条提醒就永远不会再被触发，用户收不到通知（丢消息）。先发通知的最坏情况是发了、状态没改，下一跳又发一次：通知表的 `alert_id` 是唯一键，`INSERT IGNORE` 只写入一次，用户只收到一条。这是“至少一次投递 + 消费端幂等”，不需要分布式事务。Kafka 也有事务（读-处理-写原子提交），但这里还要写数据库，Kafka 事务管不到数据库，所以还是靠幂等。

**Q：消息会不会丢？**
生产端：`acks=all` 加幂等生产者，Broker 确认写入才算成功，重试不会产生重复。通知消息同步等确认，没发出去就抛异常，这一跳会被重试。行情消息异步发送，丢一跳无所谓（下一秒就有新的）。消费端：关闭自动提交，监听方法正常返回后才提交位点，处理一半挂了会重新消费。Broker 端：单节点 1 副本，硬盘坏了会丢，生产环境至少 3 副本、`min.insync.replicas=2`。

**Q：一条坏消息会不会卡住整个分区？**
不处理的话会：反序列化失败的消息每次拉取都失败，位点不前进。我用 `ErrorHandlingDeserializer` 包住 JSON 反序列化，把异常交给错误处理器：重试 3 次（每次间隔 1 秒），还失败就发到 `原 Topic.DLT`，然后提交位点继续。参数错误这类重试也没用的异常直接进死信。演练里坏消息进了死信，分区照常消费。

**Q：提醒规则每一跳都查数据库吗？**
不查。20 只股票每秒 20 跳，每跳查一次库没必要。生效中的提醒按股票代码缓存在内存里，本实例新建 / 取消时立即刷新，另外每 5 秒全量刷新一次，接住其他实例的改动（别的实例新建的提醒最多晚 5 秒生效）。触发后先从缓存里删掉；就算下一跳又判断到了，数据库的条件更新（`WHERE status = 'ACTIVE'`）也只会成功一次。提醒很多时可以按价格排序（两个有序集合，ABOVE 按目标价升序、BELOW 降序），每一跳只看边界上满足条件的那部分。

**Q：判断和通知为什么分成两个消费组？**
通知渠道（短信、邮件、App 推送）慢而且可能失败，放在一起的话，通知慢会拖住行情判断，行情就积压了。分开后两边各自扩容、各自重试，互不影响。

**Q：模拟行情怎么生成？踩过什么坑？**
最初是纯几何随机游走（每跳 `p *= exp(σ·N(0,1))`）。服务跑了 6 小时（约 2.3 万跳）后，我在前端给 AAPL 设了 “≥ 300” 的提醒，一直不触发：模拟价已经从 352 漂到 258。随机游走的标准差随 √n 增长，跑得越久偏得越远。改成均值回归（离散的 OU 过程）：每跳加一个向收盘价回拉的项 `−κ·ln(p/锚点)`，长期标准差约 σ/√(2κ)，σ=0.2%、κ=0.001 时约 4.5%。重启后同一个提醒在第 1 跳就触发了。单元测试里对比了两种走法在 8.64 万跳内的最大偏离。

**Q：多实例部署时模拟行情会不会重复推？**
会，所以推送有开关（`stock.alert.simulator.enabled`），只让一个实例推。消费端不受影响：同一个消费组里的多个实例自动分配分区。真实场景里行情来自外部行情源，由专门的接入服务推送。

## 12. 前端和 Nginx

做了什么：Vue 3 + Vite + ECharts 的四个页面（行情 K 线和排行、回测报告和净值曲线、价格提醒、公告搜索）。Nginx 提供静态页面，`/api` 反向代理到两个网关实例。

**Q：Nginx 和 Spring Cloud Gateway 都能做反向代理，为什么两个都要？**
分工不同。Nginx 在最外面：静态资源、TLS、gzip、连接管理，对网关做负载均衡和故障切换，几乎不懂业务。网关在里面：按服务名路由（从 Nacos 拿实例）、鉴权、限流、熔断，需要懂业务规则，用 Java 写也方便和其他服务共用代码。网关本身是多实例的，前面总得有一个固定的入口把流量分给它们，这个入口就是 Nginx（云上一般是 SLB / ALB）。

**Q：Nginx 怎么把请求分给两个网关？一个挂了会怎样？**
`upstream` 里两个实例，默认轮询。`max_fails=2 fail_timeout=10s`：10 秒内失败 2 次就暂时摘掉，10 秒后再试。`proxy_next_upstream error timeout http_502 http_503`：一个实例连不上或返回 502 / 503，换另一个重试。POST 这类非幂等请求，Nginx 默认只在连接都没建立起来时才重试（这时请求肯定没发出去），避免重复提交。问答接口单独关掉重试，否则一次超时会让推理再跑一遍。

**Q：经过 Nginx 后，后端怎么拿到用户真实 IP？踩过什么坑？**
Nginx 用 `proxy_set_header X-Real-IP $remote_addr` 写入真实 IP，注意是覆盖不是追加，客户端自己带的头不算数。网关原来按 TCP 对端地址限流（问答每个 IP 每分钟 3 次），前面加了 Nginx 后对端都是 127.0.0.1，所有用户会共用 3 次。
第一反应是开 Spring 的 `server.forward-headers-strategy=framework`，按 `X-Forwarded-For` 改写对端地址。本地一测，带这个头的问答请求全部 500：改写出来的是“未解析”的 `InetSocketAddress`（`getAddress()` 为 null），Sentinel 1.8.9 取 IP 时直接调 `getAddress().getHostAddress()`，空指针。我自己的访问日志也是同样的写法，一起出错。
最后的做法：不改写对端地址；Sentinel 规则改成按请求头 `X-Real-IP` 计数（`parseStrategy=2`）；网关加一个 WebFilter，没有这个头时（直接访问网关的本地开发）用对端地址补上。实测（2026-12-10，本地）：IP A 第 5 次开始 429，IP B 和不带头的请求各自独立计数。信任这个头的前提是网关只能被 Nginx 和本机访问。

**Q：静态资源怎么做缓存？发版后用户会不会拿到旧页面？**
Vite 打包出的 js / css 文件名带内容哈希，内容变了文件名就变，所以 `/assets/` 设一年的强缓存（`immutable`）。`index.html` 设 `no-cache`（每次都向服务器确认），发版后它引用的是新文件名，用户刷新一次就拿到新版本。另外前端用 history 路由，`/backtest` 这种路径服务器上没有对应文件，`try_files $uri $uri/ /index.html` 统一返回 index.html 交给前端路由处理。

**Q：Nginx 配置里有什么容易踩的坑？**
`add_header` 的继承：location 里只要写了一个 `add_header`，server 级别的 `add_header` 就全部不生效了，所以安全响应头要在每个写了 `add_header` 的 location 里重复写一遍。还有 `proxy_pass` 带不带结尾的 `/` 行为不同（带了会替换掉匹配的前缀），长连接要配 `proxy_http_version 1.1` 并清掉 `Connection` 头。

**Q：前端有哪些安全上的考虑？**
公告搜索的高亮片段来自 SEC 原文，ES 只给关键词加 `<em>`，不能直接 `v-html`，否则原文里的标签会被执行（XSS）。做法是先整段转义，再只把 `<em>` 放回来。令牌目前存 localStorage，一旦有 XSS 就能被读走，正式做法是登录接口下发 HttpOnly + SameSite 的 Cookie（这时要防 CSRF）。外链加 `rel="noopener noreferrer"`。

## 13. 部署到 R730：踩的坑和演练

部署：`scripts/deploy_apps.sh --up` 把 Git 管理的文件同步到服务器，构建镜像后 `docker compose up -d --wait`（等健康检查全部通过才返回）。两个网关、五个服务、Nginx 共 8 个容器，HTTP 端口都只监听 127.0.0.1。

**坑 1：本地能启动，容器里 Flyway 校验失败**
stock-app 的 V3~V5 随服务拆走了，历史表里还有记录。我当时配了 `ignore-migration-patterns: "*:missing"`，本地一直正常。容器里第一次启动就报 “applied migration not resolved locally: 3”。
原因有两层：一是本地 `target/classes` 里还留着 V3~V5 的旧产物（`git mv` 移走了源文件，但没有 `mvn clean`），本地启动时 Flyway 其实找得到这三个脚本，忽略规则从来没生效过；二是这几条记录的版本号比本地最大的 V2 还高，Flyway 把它们归为 future，不是 missing，报错文字一样。改成 `*:future` 后，我先用同一个镜像一次性起容器验证，再重新部署。教训：发布前要用干净的构建（CI 或 `mvn clean`）验证；以后本服务新增迁移必须从 V6 开始编号。

**坑 2：只监听 127.0.0.1 的约定被两个组件打破**
部署后用 `ss -ltn` 检查，HTTP 端口都是 127.0.0.1，但 Sentinel 的命令端口和 XXL-JOB 执行器端口是 `*`。从开发电脑经 Tailscale 一试，两个都能连上：Sentinel 命令端口没有认证，能直接改限流规则；XXL-JOB 执行器有访问令牌。看字节码确认两者都不支持指定监听地址（Sentinel 是 `new ServerSocket(port, backlog)`，XXL-JOB 是 Netty 的 `bind(port)`）。
处理：Sentinel 的规则本来就从 Nacos 读，用不到命令端口，直接排除 `sentinel-transport-simple-http` 依赖，端口消失，限流仍然生效（实测第 5 次问答请求返回 429）。XXL-JOB 执行器必须有端口（调度中心要回调），只能靠主机防火墙拦外部连接。
第一次加的 `ufw deny 23997:23998/tcp` 没用：`iptables -L INPUT` 一看，第 1 条是 Tailscale 自己的 `ts-input` 链，对从 `tailscale0` 进来的流量直接 ACCEPT，ufw 的规则排在后面轮不到（局域网一直是挡住的，因为 INPUT 默认 DROP、ufw 只放行 SSH 和 443）。最后在 `raw` 表的 PREROUTING 里丢弃这两个端口的 Tailscale 流量：raw 表在 filter 表（`ts-input` 所在）之前处理，tailscaled 也不管它，重启不会被冲掉。实测外部连接超时，本机访问和调度中心的注册都正常。
教训：配置文件里写的“只监听本机”、防火墙里加的规则，都要部署后用 `ss` 和从外部实际连接来验证；多个组件都改 iptables 时（Docker、Tailscale、ufw），要看清楚链的先后顺序。

**Q：iptables 的几张表和处理顺序？**
进入本机的包依次经过 raw（PREROUTING，最早，常用来跳过连接跟踪或尽早丢包）→ mangle → nat（PREROUTING，目的地址转换）→ 路由判断 → mangle / filter（INPUT）。同一个链里规则从上到下匹配，命中 ACCEPT / DROP 就结束。所以谁的规则先插入、插在第几条，决定了谁说了算。

**演练：停掉一个网关**
在 R730 上以约每秒 20 个请求访问 Nginx，3 秒后 `docker stop` 一个网关（SIGTERM，优雅停机 2.5 秒）：300 个请求全部成功，Nginx 记了 53 次连接失败，都换到另一个网关重试成功了。网关重新启动后自动回到 upstream（被摘掉 10 秒后 Nginx 会再试）。

**Q：`docker stop` 时 Spring Boot 做了什么？**
Docker 先发 SIGTERM，默认等 10 秒再 SIGKILL。Spring Boot（3.4 起默认优雅停机）收到后：Web 服务器停止接收新请求，等进行中的请求处理完；Spring 容器关闭时 Nacos 客户端注销实例，MQ 消费者停止拉取。所以入口必须是 `exec java`（Dockerfile 里用了 `exec`），让 Java 成为 1 号进程直接收到信号；如果被 `sh` 包着而没有 `exec`，信号到不了 Java，10 秒后被强杀，就会出现前面本地重启时“十几秒 500”的问题。

## 14. 链路追踪

**做了什么**：Micrometer Tracing（Brave 实现）+ Zipkin。每个服务引入 `micrometer-tracing-bridge-brave` 和 `zipkin-reporter-brave`，采样率 1.0，异步批量上报到 R730 上的 Zipkin（127.0.0.1:23941，内存存储）。HTTP 服务端、Feign、RestClient、网关、Kafka 是 Spring 现成的观测，打开即可；下面三处会断链，要自己补。

| 断链的地方 | 原因 | 做法 |
|---|---|---|
| RocketMQ | rocketmq-spring 没接入 Micrometer | 客户端的 `SendMessageHook` / `ConsumeMessageHook`：发送前开 PRODUCER span、把 `traceparent` 写进消息用户属性；消费前取出来开 CONSUMER span 并放到当前线程。用 BeanPostProcessor 注册到 RocketMQTemplate 和每个监听容器上，业务代码不改 |
| 线程池 | 追踪上下文在 ThreadLocal 里，换线程就丢 | 继承 ThreadPoolExecutor 覆盖 `execute`：提交时用 context-propagation 拍快照，执行前恢复、执行后清理 |
| XXL-JOB | 调度经执行器自己的 Netty 端口进来，没有观测 | 任务方法外面包一层 `Observation`，一次调度一条链路 |

实测（容器部署，经 Nginx 提交回测，3 只股票）：一条链路 13 个 span，网关 → 回测服务 → Feign 查股票 → 发 RocketMQ → 消费者 → 线程池里 3 个并行的 Feign → 行情服务。

**踩的坑**：
1. 线程池包装了还是断：回测消费者里的 3 个 Feign 调用各自成了孤立链路。原因是 context-propagation 默认只认识 Observation（HTTP、Feign 打开的都是 Observation），而 RocketMQ 消费钩子里是直接 `Tracer.withSpan` 打开的 span，快照不带它。注册 Micrometer Tracing 自带的 `ObservationAwareSpanThreadLocalAccessor` 后解决（Spring Boot 3.5 不会自动注册）。
2. 注册这个访问器的 Bean 一开始用了 `@ConditionalOnBean(Tracer.class)`：普通配置类先于自动配置处理，那时 Tracer 还没注册，条件永远不成立。改成 `ObjectProvider` 在所有单例创建后再取。
3. 用 `RestClient.builder()` 静态方法创建的客户端没有观测，调用 Python 采集服务在链路里看不到；改用 Spring Boot 注入的 `RestClient.Builder`。
4. 噪音：健康检查每 15 秒一次，网关的 Spring Security 观测还会给每个健康检查生成 4 个 span 的孤立链路；模拟行情每秒约 14 条 tick，一分钟 841 条链路，几个小时就会把内存存储（30 万个 span）挤满。用 `ObservationPredicate` 过滤掉 `/actuator`、`@Scheduled` 和 `price-ticks` 的收发，网关关掉 Spring Security 的观测。

**Q：traceId 是怎么在服务之间传的？**
HTTP 调用时客户端把 W3C 标准的 `traceparent` 头（版本-traceId-父 spanId-采样标志）加到请求上，服务端取出来，以它为父开自己的 span。消息队列同理，放在消息头 / 用户属性里。进程内靠 ThreadLocal（WebFlux 里靠 Reactor Context，`spring.reactor.context-propagation: auto` 在切换线程时恢复到 ThreadLocal）。

**Q：span 的 kind 有什么用？**
CLIENT / SERVER 成对出现在一次远程调用的两端，PRODUCER / CONSUMER 成对出现在消息的两端。Zipkin 靠它画服务依赖图、算网络耗时（CLIENT 的耗时减去 SERVER 的耗时 ≈ 网络和排队）。消息的 CONSUMER 可以在 PRODUCER 结束很久以后才开始，所以不用 CLIENT / SERVER。

**Q：线程池传递上下文，为什么执行后一定要清理？**
线程池的线程会复用。不清理的话，下一个没有上下文的任务会带着上一个任务的 traceId，日志和链路都会串。快照的 `wrap` 用 try-with-resources 恢复和清理。
另外 InheritableThreadLocal 不能解决线程池的问题：它只在创建线程时复制一次，线程复用后拿到的是最早那个任务的值。阿里的 TransmittableThreadLocal 是同一个思路（提交时捕获、执行时回放）。

**Q：采样率怎么定？100% 会怎样？**
上报是异步批量的，主要成本是存储和上报流量。生产环境一般按 1%~10% 头部采样（入口决定，下游跟随 `traceparent` 里的采样标志，保证一条链路要么全记、要么全不记）。头部采样的缺点是出错的请求不一定被采到；要“错误和慢请求全量、其余抽样”需要尾部采样，在 OpenTelemetry Collector 里等整条链路到齐再决定，Zipkin / Brave 做不到。

**Q：Zipkin 挂了会影响业务吗？**
不会。span 先放内存队列，后台线程批量发送，发送失败丢弃并记录日志，队列满了也是丢 span，不阻塞业务线程。代价是这段时间的链路丢了。

**Q：链路追踪和日志、指标是什么关系？**
指标告诉你“有问题”（P99 变高、错误率上升），链路告诉你“慢在哪一段、哪个服务”，日志告诉你“具体发生了什么”。三者靠 traceId 串起来：日志格式里带 traceId，从 Zipkin 找到慢链路后按 traceId 去各服务日志里搜。

**Q：为什么用 Zipkin 不用 SkyWalking？**
SkyWalking 是 Java Agent 字节码增强，不用改代码，自带存储、告警和拓扑，国内用得多；Micrometer Tracing 是 Spring Boot 3 官方的方案（Sleuth 的继任者），和 Spring 的观测体系（指标、链路共用一套 Observation）集成好，可以换成 OpenTelemetry 导出到任何后端。这个项目要讲清楚“链路是怎么传的、哪里会断”，手动补 RocketMQ 和线程池正好能说明原理；用 Agent 的话这些都被自动增强了。

## 15. Nacos 配置中心

**做了什么**：每个服务在 `spring.config.import` 里导入 `optional:nacos:stock-common.yaml`（共用）和 `optional:nacos:${spring.application.name}.yaml`（本服务），后导入的覆盖先导入的，都覆盖 `application.yml`。命名空间按环境分（本地 public，R730 容器 r730）。放进 Nacos 的只有“运行时改了有意义”的参数：

| 服务 | 参数 | 用途 |
|---|---|---|
| 共用 | `logging.level.*` | 排查问题时临时开 debug，不用重启 |
| backtest-service | `max-symbols`、`local-tx-fault(-delay)` | 限流式的业务开关；故障演练开关，演练不再需要重启 |
| filing-service | `top-k`、`candidates`、`rewrite-enabled` | 调检索参数；改写模型出问题时降级成用原问题检索 |
| alert-service | `max-active-per-user`、模拟行情波动率和回拉系数 | 业务上限、模拟参数 |

线程池大小、地址、超时、模型名不放：它们在创建线程池 / 客户端时就用掉了，改了也要重启，放进配置中心反而让人以为改了就生效。密钥不放：Nacos 里是明文。

**踩的坑：Spring Cloud 自带的刷新，校验拦不住非法值。**
Nacos 推送变化 → `ContextRefresher` 更新 Environment → 发 `EnvironmentChangeEvent` → `ConfigurationPropertiesRebinder` 对 `@ConfigurationProperties` Bean 销毁再初始化，靠 setter 在原对象上重新绑定。问题有三个：
1. record（构造器绑定）没有 setter，刷新不了，而且不报错；
2. 先赋值、后校验：实测把 `max-symbols` 改成 0，日志报校验错误，但值已经写进去了，接口开始返回“一次最多回测 0 只股票”；
3. 多个字段逐个赋值，业务线程可能读到一半新一半旧的组合（例如故障开关是新的、停顿时长还是旧的）。

改法（`stock-common` 的 `RefreshableProperties<T>`）：监听 `EnvironmentChangeEvent`，变化的 key 落在自己的前缀下时，用 `Binder` + `ValidationBindHandler` 绑定出一个**新的 record**，校验通过才用 volatile 引用整体替换，失败就记录具体字段、保留旧值。业务代码每次用时调 `get()`，一次请求里只取一次（判断和提示用同一个值）。实测 0 和 `abc` 都被拒绝，接口仍按旧值处理。

**Q：配置推送是怎么做到秒级的？**
Nacos 2.x 以后客户端和服务端之间是 gRPC 长连接：客户端启动时订阅配置（上报 dataId + group + 内容的 MD5），配置变了服务端主动推一个“变更通知”，客户端再来拉新内容、比对 MD5，然后回调监听器。1.x 是 HTTP 长轮询（客户端发一个挂起 30 秒的请求，期间有变化立即返回）。本项目实测发布到生效约 0.7 秒。

**Q：Nacos 挂了会怎样？**
启动时：`optional:` 导入拿不到配置就用 `application.yml` 的默认值启动（不加 `optional:` 则启动失败，看业务更怕“带着默认值跑”还是“起不来”）。运行中：客户端在本地磁盘有快照（`~/nacos/config`），连不上服务端时用快照，已经生效的配置不受影响，只是改不了。

**Q：@RefreshScope 和 @ConfigurationProperties 刷新有什么区别？**
`@RefreshScope` 的 Bean 外面是一个代理，刷新时把缓存的实例丢掉，下次调用重新创建（适合 `@Value` 注入、需要按新配置重建的对象，比如客户端）；代价是创建时机变得不确定，final 类（record）没法被代理。`@ConfigurationProperties` 是原对象重新绑定，不重建 Bean。本项目两者都没用，原因见上面的坑。

**Q：配置变更怎么保证安全？**
1. 校验：客户端拒绝非法值（本项目），发布前格式检查（`publish_config.py` 用 PyYAML 解析）；
2. 灰度：Nacos 支持按 IP 灰度发布（Beta），先推给一台实例观察；
3. 回滚：Nacos 保留历史版本，可以一键回滚；
4. 权限和审计：开鉴权（本项目已开），谁改了什么有记录；
5. 配置即代码：以仓库里的文件为准，改动走代码评审，控制台只用于紧急操作（改完要同步回仓库）。

**Q：命名空间、Group、Data ID 怎么规划？**
命名空间隔离环境（dev / test / prod，或者本项目的本地 / R730），不同命名空间的配置和服务实例互相看不见；Group 区分用途（本项目 `DEFAULT_GROUP` 放业务配置，`SENTINEL_GROUP` 放限流规则）；Data ID 一个服务一份，加一份共享配置。

**Q：配置中心和 Apollo 比？**
Apollo（携程）配置管理更完善：灰度、权限、审计、多集群、发布审批都是一等功能，有独立的 Portal；Nacos 把注册中心和配置中心合在一起，部署简单，Spring Cloud Alibaba 集成好，本项目已经用它做注册中心，所以选 Nacos。
