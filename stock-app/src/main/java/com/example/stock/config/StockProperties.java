package com.example.stock.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * application.yml 中 stock.* 配置。启动时校验，配置写错直接启动失败，而不是运行时才发现。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record StockProperties(@Valid @NotNull Collector collector,
                              @Valid @NotNull Collect collect,
                              @Valid @NotNull Cache cache,
                              @Valid @NotNull Backtest backtest,
                              @Valid @NotNull Filing filing,
                              @Valid @NotNull Rag rag,
                              @Valid @NotEmpty List<PoolItem> pool) {

    public record Collector(@NotBlank String baseUrl,
                            @NotBlank String primarySource,
                            String fallbackSource,
                            @NotNull Duration connectTimeout,
                            @NotNull Duration readTimeout,
                            @NotNull Duration minInterval,
                            int maxAttempts,
                            @NotNull Duration backoffBase,
                            @NotNull Duration rateLimitedBackoff) {
    }

    public record Collect(@NotNull LocalDate defaultStart,
                          int batchSize,
                          @Valid @NotNull Executor executor) {
    }

    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }

    /**
     * @param dailyTtl       日线查询缓存的过期时间（失效主要靠版本号，TTL 只是兜底）
     * @param ttlJitter      过期时间随机抖动上限，防雪崩
     * @param nullTtl        空结果缓存时间，防穿透
     * @param rebuildLockTtl 缓存重建互斥锁的过期时间，防击穿
     * @param breakerOpen    Redis 出错后跳过 Redis 的时长
     * @param watchlistTtl   自选股缓存过期时间
     * @param watchlistMax   每个用户最多自选股数量
     * @param rankTtl        排行 ZSET 过期时间
     */
    public record Cache(@NotNull Duration dailyTtl,
                        @NotNull Duration ttlJitter,
                        @NotNull Duration nullTtl,
                        @NotNull Duration rebuildLockTtl,
                        @NotNull Duration breakerOpen,
                        @NotNull Duration watchlistTtl,
                        int watchlistMax,
                        @NotNull Duration rankTtl) {
    }

    /**
     * @param maxSymbols          一个回测任务最多几只股票
     * @param earliestStart       最早可回测日期（数据从这天开始）
     * @param runningLease        任务 RUNNING 超过这个时间视为执行者已挂，可以被重新领取
     * @param maxTradesStored     报告里最多保存多少条成交明细
     * @param localTxFault        故障演练：本地事务（插入任务）前后故意停顿，用来在半消息已发出时杀进程
     * @param localTxFaultDelay   上面停顿的时长
     * @param executor            单个任务内多只股票并行计算的线程池
     */
    public record Backtest(int maxSymbols,
                           @NotNull LocalDate earliestStart,
                           @NotNull Duration runningLease,
                           int maxTradesStored,
                           @NotNull LocalTxFault localTxFault,
                           @NotNull Duration localTxFaultDelay,
                           @Valid @NotNull Executor executor) {
    }

    /**
     * @param forms          抓取哪些公告类型
     * @param lookbackDays   只抓最近多少天的公告
     * @param readTimeout    调采集服务下载正文的超时
     * @param chunkSize      切块大小（字符数，约 250 token）
     * @param chunkOverlap   相邻块重叠的字符数，避免一句话被切断后两边都检索不到
     * @param embedBatchSize 每次请求向量模型的块数
     * @param indexAlias     业务代码只认别名，真实索引名带版本号（sec_chunks_v1），换 mapping 时切别名
     * @param indexVersion   别名不存在时创建哪个版本的索引（mapping 在 resources/es/ 下）
     * @param resendAfter    抓取后超过这个时间仍未索引，补偿任务重新发消息
     */
    public record Filing(@NotEmpty List<String> forms,
                         int lookbackDays,
                         @NotNull Duration readTimeout,
                         int chunkSize,
                         int chunkOverlap,
                         int embedBatchSize,
                         @NotBlank String indexAlias,
                         int indexVersion,
                         @NotNull Duration resendAfter) {
    }

    /**
     * @param ollamaBaseUrl     R730 上的 Ollama（经 SSH 隧道）
     * @param embeddingModel    向量模型（stock-bge-m3：bge-m3 + num_thread 10，多语言，中文问题也能检索英文公告）
     * @param embeddingDims     向量维度，必须和索引 mapping 一致
     * @param chatModel         大模型（stock-qwen：qwen3.6:35b + num_thread 10）
     * @param queryEmbedTimeout 问题向量化的超时；超时就退回纯关键词检索
     * @param indexEmbedTimeout 建索引时一批块向量化的超时
     * @param chatTimeout       大模型回答的超时（纯 CPU 推理，一次要几十秒）
     * @param topK              最终放进提示词的块数
     * @param candidates        关键词和向量检索各取多少候选，再用 RRF 融合
     * @param maxConcurrent     同时进行的问答数：Ollama 在 CPU 上同一时间只能高效处理一个请求
     * @param breakerOpen       向量模型出错后多久内直接走关键词检索
     */
    public record Rag(@NotBlank String ollamaBaseUrl,
                      @NotBlank String embeddingModel,
                      int embeddingDims,
                      @NotBlank String chatModel,
                      @NotNull Duration queryEmbedTimeout,
                      @NotNull Duration indexEmbedTimeout,
                      @NotNull Duration chatTimeout,
                      int topK,
                      int candidates,
                      int maxConcurrent,
                      @NotNull Duration breakerOpen,
                      boolean rewriteEnabled,
                      @NotNull Duration rewriteTimeout) {
    }

    public enum LocalTxFault { NONE, DELAY_BEFORE_INSERT, DELAY_AFTER_INSERT }

    public record PoolItem(@NotBlank String symbol, @NotBlank String name, @NotBlank String exchange) {
    }
}
