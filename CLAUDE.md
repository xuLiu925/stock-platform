# 美股行情分析与策略回测平台（个人项目）

## 背景
- 开发者：三年经验的 Java 后端，准备回国找 Java 开发工作。
- 目的：用一个项目练习简历中的技术，应对面试。
- 请用中文交流。每完成一步，解释关键设计和可能的面试追问。

## 功能模块
| 模块 | 功能 | 技术 |
|---|---|---|
| 行情采集 | 每日更新、历史回补 | 线程池、XXL-JOB、yfinance / AKShare（Python 小服务） |
| 行情查询 | K 线、涨跌排行、自选股 | Spring Boot、MySQL、Redis |
| 策略回测 | 异步生成收益和回撤报告 | RocketMQ、多线程、策略模式 |
| 价格提醒 | 模拟行情推送并通知 | Kafka |
| 公告搜索与问答 | 关键词搜索、带出处的问答（SEC 公告） | Elasticsearch、LangChain4j、RAG |
| 网关和部署 | 统一入口、自动部署 | Spring Cloud、Nginx、Docker、CI/CD |

## 架构
Java 17、Spring Boot 3（3.5.x）、MyBatis-Plus。先做单体应用加一个采集小服务，跑通后再拆为采集、行情、回测服务。

## 部署
- 中间件（MySQL，以后的 Redis/RocketMQ/ES/Kafka）和 Python 采集服务跑在 R730（/data/stock-platform，docker compose）。
- Spring Boot 在本地 IDEA 运行，通过 SSH 隧道连 R730：`ssh -N -L 23306:127.0.0.1:23306 -L 23800:127.0.0.1:23800 jgsupply@100.72.3.82`
- 端口用 23xxx 段（13xxx 已被 phoebe-dev 占用），只绑定 127.0.0.1。部署遵守 r730 skill 和 /data/README-R730.md 登记表。

## 阶段
1. Spring Boot、MySQL、线程池、慢查询优化
2. Redis
3. RocketMQ 异步回测
4. Elasticsearch 和 RAG
5. 拆微服务、网关、部署，最后加 Kafka
每阶段：跑通功能、故意制造一次故障、写一页面试问答。XXL-JOB 在第 2 阶段引入。

## 第一版交付
- 项目结构和 docker-compose.yml（MySQL）
- 股票表和日线表（唯一键保证重复采集不产生重复数据）
- 20 只美股的采集和历史回补
- 日线查询接口
- 慢查询测试数据脚本和 README

## 数据约定
- 日线存【不复权原始价格】，trade_date 是美东交易日；拆股/分红存 corporate_action，复权在使用时计算。
- Yahoo 返回的是拆股调整价，采集服务里换算回原始价；新浪本身是原始价。两个源口径一致才能互为备用。
- 时间一律用时区 ID（America/New_York），不写死时差；数据库和 JVM 用 UTC。

## 约束
- 不接实盘、不做自动下单；回测不代表能赚钱。回测需考虑未来数据、幸存者偏差、手续费和滑点。
- 性能数字只记录实测结果，并写明测试条件。
- 这是个人项目，不写成任何公司的工作经历。
- 密钥不提交到 Git。部署到服务器前先确认，且与服务器上已有服务隔离，不直接暴露公网。
- yfinance、AKShare 免费、无需 API key，但都是非官方接口，可能随上游网站变化：锁死版本、控制请求频率、数据源用接口封装便于替换。
- 不绕过上游的人机验证（Stooq 已因此放弃）。
