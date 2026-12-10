package com.example.stock.filing.rag;

import com.example.stock.filing.config.FilingProperties;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;

/**
 * 向量化。建索引失败直接抛异常（交给 MQ 重试）；问答时失败返回空，调用方降级为纯关键词检索。
 * 问答路径带一个简单熔断：失败后 breakerOpen 时间内不再请求向量模型，避免每个问题都白等 15 秒超时。
 */
@Slf4j
public class EmbeddingService {

    private final EmbeddingModel indexModel;
    private final EmbeddingModel queryModel;
    private final FilingProperties.Rag cfg;
    private volatile long openUntil = 0L;

    public EmbeddingService(EmbeddingModel indexModel, EmbeddingModel queryModel, FilingProperties.Rag cfg) {
        this.indexModel = indexModel;
        this.queryModel = queryModel;
        this.cfg = cfg;
    }

    public String modelName() {
        return cfg.embeddingModel();
    }

    public List<float[]> embedForIndex(List<String> texts) {
        List<TextSegment> segments = texts.stream().map(TextSegment::from).toList();
        List<Embedding> result = indexModel.embedAll(segments).content();
        if (result.size() != texts.size()) {
            throw new IllegalStateException("embedding count mismatch: " + result.size() + " != " + texts.size());
        }
        return result.stream().map(e -> check(e.vector())).toList();
    }

    public Optional<float[]> embedQuery(String text) {
        if (System.currentTimeMillis() < openUntil) {
            return Optional.empty();
        }
        try {
            return Optional.of(check(queryModel.embed(text).content().vector()));
        } catch (RuntimeException e) {
            openUntil = System.currentTimeMillis() + cfg.breakerOpen().toMillis();
            log.warn("query embedding failed, keyword-only retrieval for {}: {}", cfg.breakerOpen(), e.toString());
            return Optional.empty();
        }
    }

    private float[] check(float[] v) {
        if (v.length != cfg.embeddingDims()) {
            // 换了向量模型却没重建索引时会走到这里：维度和 mapping 不一致，ES 会拒绝写入
            throw new IllegalStateException("embedding dims " + v.length + " != configured " + cfg.embeddingDims());
        }
        return v;
    }
}
