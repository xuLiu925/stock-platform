package com.example.stock.filing.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;

/**
 * 问答检索的运行时参数（前缀 stock.rag）：放在 Nacos（filing-service.yaml），调参不用重启。
 * 由 {@link com.example.stock.common.config.RefreshableProperties} 绑定和刷新，见 {@link FilingInfraConfig}。
 * 模型名、超时、并发数在创建客户端 / 信号量时就用掉了，改了也要重启，留在 {@link FilingProperties.Rag}。
 * <p>
 * 用法：发现答案引用的块不够，可以先在 Nacos 把 top-k 从 5 调到 8 看效果；
 * 改写模型出问题（慢、乱改关键词）时，把 rewrite-enabled 关掉，直接用原问题检索。
 *
 * @param topK           最终放进提示词的块数
 * @param candidates     关键词和向量检索各取多少候选，再用 RRF 融合
 * @param rewriteEnabled 是否先用大模型把问题改写成英文关键词再做 BM25 检索
 */
public record RagRuntimeProperties(@Positive @Max(20) int topK,
                                   @Positive @Max(200) int candidates,
                                   boolean rewriteEnabled) {
}
