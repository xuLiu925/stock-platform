# 第 5 阶段面试问答：拆微服务、网关、部署

进度：多模块改造、Nacos 部署、单体注册到 Nacos 已完成；拆服务、网关、故障演练、Docker / CI/CD、Kafka 还没做。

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
