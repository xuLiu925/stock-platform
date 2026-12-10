package com.example.stock.filing.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * 公告服务的配置（application.yml 中 stock.collector / stock.filing / stock.rag），启动时校验。
 * <p>
 * 拆服务前这些和行情、回测的配置都在单体的 FilingProperties 里；拆开后每个服务只带自己用得到的部分，
 * 改公告的配置不会影响其他服务，也不会因为缺了别的服务的配置而启动失败。
 * 股票池不在这里：股票表归行情服务，公告服务通过 {@link com.example.stock.filing.client.MarketClient} 查询。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record FilingProperties(@Valid @NotNull Collector collector,
                               @Valid @NotNull Filing filing,
                               @Valid @NotNull Rag rag) {

    /** Python 采集服务（下载 SEC 公告）：只用到地址和连接超时，读超时见 filing.readTimeout */
    public record Collector(@NotBlank String baseUrl, @NotNull Duration connectTimeout) {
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
}
