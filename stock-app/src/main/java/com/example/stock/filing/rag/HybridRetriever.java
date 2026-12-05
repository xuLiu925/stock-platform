package com.example.stock.filing.rag;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.stock.config.StockProperties;
import com.example.stock.filing.search.ChunkDoc;
import com.example.stock.filing.search.FilingSearchService;
import com.example.stock.filing.search.SearchFilter;
import com.example.stock.filing.search.SecIndexManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 混合检索：BM25 关键词检索 + kNN 向量检索，用 RRF（倒数排名融合）合并。
 * <p>
 * 为什么要两路：关键词检索擅长精确词（产品名、"Item 1A"、数字），但中文问题匹配不到英文公告；
 * 向量检索按语义匹配，跨语言也能找到，但对精确词不敏感。
 * <p>
 * 为什么用 RRF：两路分数不可比（BM25 分数没有上限，余弦相似度在 0~1），RRF 只看名次：
 * score = Σ 1 / (60 + rank)。在 Java 里算：能看到每段资料在两路里各排第几，向量不可用时也容易降级为单路。
 */
@Component
@RequiredArgsConstructor
public class HybridRetriever {

    private static final int RRF_K = 60;

    private final ElasticsearchClient es;
    private final SecIndexManager indexManager;
    private final EmbeddingService embedding;
    private final StockProperties props;

    public record Retrieval(List<RetrievedChunk> chunks, String mode, long embedMs, long searchMs) {
    }

    public Retrieval retrieve(String question, SearchFilter filter) {
        int candidates = props.rag().candidates();
        List<Query> filters = filter.toQueries();

        long t0 = System.currentTimeMillis();
        Optional<float[]> vector = embedding.embedQuery(question);
        long embedMs = System.currentTimeMillis() - t0;

        long t1 = System.currentTimeMillis();
        List<Hit<ChunkDoc>> bm25 = FilingSearchService.call(() -> es.search(s -> s.index(indexManager.alias())
                .size(candidates)
                .query(q -> q.bool(b -> b.must(m -> m.match(mm -> mm.field("text").query(question))).filter(filters)))
                .source(src -> src.filter(f -> f.excludes("embedding"))), ChunkDoc.class)).hits().hits();
        List<Hit<ChunkDoc>> knn = List.of();
        if (vector.isPresent()) {
            List<Float> qv = new ArrayList<>(vector.get().length);
            for (float x : vector.get()) {
                qv.add(x);
            }
            SearchResponse<ChunkDoc> resp = FilingSearchService.call(() -> es.search(s -> s.index(indexManager.alias())
                    .size(candidates)
                    .knn(k -> k.field("embedding").queryVector(qv).k(candidates).numCandidates(candidates * 5)
                            .filter(filters))
                    .source(src -> src.filter(f -> f.excludes("embedding"))), ChunkDoc.class));
            knn = resp.hits().hits();
        }
        long searchMs = System.currentTimeMillis() - t1;

        List<RetrievedChunk> fused = fuse(bm25, knn, props.rag().topK());
        String mode = vector.isPresent() ? "hybrid" : "keyword_only";
        return new Retrieval(fused, mode, embedMs, searchMs);
    }

    static List<RetrievedChunk> fuse(List<Hit<ChunkDoc>> bm25, List<Hit<ChunkDoc>> knn, int topK) {
        Map<String, Acc> acc = new LinkedHashMap<>();
        for (int i = 0; i < bm25.size(); i++) {
            Acc a = acc.computeIfAbsent(bm25.get(i).id(), k -> new Acc());
            a.doc = bm25.get(i).source();
            a.bm25Rank = i + 1;
            a.score += 1.0 / (RRF_K + i + 1);
        }
        for (int i = 0; i < knn.size(); i++) {
            Acc a = acc.computeIfAbsent(knn.get(i).id(), k -> new Acc());
            a.doc = knn.get(i).source();
            a.vectorRank = i + 1;
            a.score += 1.0 / (RRF_K + i + 1);
        }
        List<Acc> sorted = acc.values().stream().sorted(Comparator.comparingDouble((Acc a) -> -a.score)).toList();
        // 去重：10-K 和每份 10-Q 会重复披露同样的风险因素，实测前 5 名里有 3 段是同一句话。
        // 正文开头相同（归一化后前 200 字符）的只保留排名最高的一段，后面的名额让给其他内容
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<RetrievedChunk> out = new ArrayList<>();
        for (Acc a : sorted) {
            if (out.size() >= topK) {
                break;
            }
            if (!seen.add(dedupKey(a.doc.getText()))) {
                continue;
            }
            ChunkDoc d = a.doc;
            out.add(new RetrievedChunk(out.size() + 1, d.getChunkId(), d.getFilingId(), d.getSymbol(), d.getCompany(),
                    d.getForm(), d.getFilingDate(), d.getSection(), d.getUrl(), d.getText(), a.bm25Rank, a.vectorRank,
                    a.score));
        }
        return out;
    }

    static String dedupKey(String text) {
        String norm = text == null ? "" : text.toLowerCase().replaceAll("\\s+", " ").strip();
        return norm.length() <= 200 ? norm : norm.substring(0, 200);
    }

    private static final class Acc {
        ChunkDoc doc;
        Integer bm25Rank;
        Integer vectorRank;
        double score;
    }
}
