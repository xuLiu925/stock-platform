package com.example.stock.filing.rag;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.stock.filing.config.RagRuntimeProperties;
import com.example.stock.common.config.RefreshableProperties;
import com.example.stock.filing.search.ChunkDoc;
import com.example.stock.filing.search.FilingSearchService;
import com.example.stock.filing.search.SearchFilter;
import com.example.stock.filing.search.SecIndexManager;
import co.elastic.clients.elasticsearch._types.SortOrder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 混合检索：BM25 关键词检索 + kNN 向量检索，用 RRF（倒数排名融合）合并。
 * <p>
 * 为什么要两路：关键词检索擅长精确词（产品名、"Item 1A"、数字），但中文问题匹配不到英文公告；
 * 向量检索按语义匹配，跨语言也能找到，但对精确词不敏感。
 * <p>
 * 为什么用 RRF：两路分数不可比（BM25 分数没有上限，余弦相似度在 0~1），RRF 只看名次：
 * score = Σ 1 / (60 + rank)。在 Java 里算：能看到每段资料在两路里各排第几，向量不可用时也容易降级为单路。
 * <p>
 * 查询改写（见 {@link QueryRewriter}）：BM25 用改写出的英文关键词（中文问题直接查英文公告一个词也匹配不到）；
 * 向量检索用原问题和关键词各查一次（原问题保留完整语义，关键词更聚焦），三路一起做 RRF。改写失败就退回原来的两路。
 * <p>
 * 期间过滤（见 {@link ReportPeriod}）：改写同时识别问题点名的期间，三路检索都加上报告期末的过滤；过滤后一段都没有就取消过滤重查。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HybridRetriever {

    private static final int RRF_K = 60;

    private final ElasticsearchClient es;
    private final SecIndexManager indexManager;
    private final EmbeddingService embedding;
    private final QueryRewriter rewriter;
    private final RefreshableProperties<RagRuntimeProperties> runtime;

    /** 每家公司最近一份 10-K 的报告期末（财年在哪天结束），换财年很少见，进程内缓存 */
    private final Map<String, LocalDate> fyEndCache = new ConcurrentHashMap<>();

    /**
     * searchQuery：BM25 实际用的查询（改写后的关键词，或者原问题）；
     * period：按问题里的期间加的过滤（没有就是 null），过滤后一段都没有时会注明“已取消”
     */
    public record Retrieval(List<RetrievedChunk> chunks, String mode, String searchQuery, String period,
                            long rewriteMs, long embedMs, long searchMs) {
    }

    public Retrieval retrieve(String question, SearchFilter filter) {
        RagRuntimeProperties cfg = runtime.get();
        return retrieve(question, filter, cfg.topK(), cfg.rewriteEnabled());
    }

    /** topK、是否改写可以按请求指定：评测时取全部候选（算各路召回），并对比改写开关 */
    public Retrieval retrieve(String question, SearchFilter filter, int topK, boolean rewrite) {
        int candidates = runtime.get().candidates();
        List<Query> filters = filter.toQueries();

        long t0 = System.currentTimeMillis();
        Optional<QueryRewriter.Rewrite> rw = rewrite ? rewriter.rewrite(question) : Optional.empty();
        Optional<String> keywords = rw.map(QueryRewriter.Rewrite::keywords);
        long rewriteMs = System.currentTimeMillis() - t0;
        String searchQuery = keywords.orElse(question);

        // 问题点名了期间：转成报告期末的过滤条件（期间不进关键词，见 ReportPeriod）
        ReportPeriod period = rw.map(QueryRewriter.Rewrite::period).orElse(null);
        LocalDate periodEnd = period == null ? null : period.endDate(latestFyEnd(filter.symbol())).orElse(null);
        String periodDesc = period == null ? null : period.describe(periodEnd);
        List<Query> withPeriod = filters;
        if (periodEnd != null) {
            withPeriod = new ArrayList<>(filters);
            withPeriod.add(ReportPeriod.filter(periodEnd));
        }

        long t1 = System.currentTimeMillis();
        List<float[]> vectors = new ArrayList<>();
        embedding.embedQuery(question).ifPresent(vectors::add);
        if (keywords.isPresent() && !vectors.isEmpty()) {   // 原问题向量化失败说明熔断了，不再试第二次
            embedding.embedQuery(keywords.get()).ifPresent(vectors::add);
        }
        long embedMs = System.currentTimeMillis() - t1;

        long t2 = System.currentTimeMillis();
        Hits hits = search(searchQuery, vectors, withPeriod, candidates);
        if (periodEnd != null && hits.isEmpty()) {
            // 期间内一段资料都没有（比如问的是没抓的年份，或者期间识别错了）：取消期间过滤再查一次，宁可多给也不空手
            hits = search(searchQuery, vectors, filters, candidates);
            periodDesc += "（没有符合期间的资料，已取消期间过滤）";
        }
        long searchMs = System.currentTimeMillis() - t2;

        List<RetrievedChunk> fused = fuseAll(hits.bm25(), hits.knn(), topK);
        String mode = vectors.isEmpty() ? "keyword_only" : "hybrid";
        return new Retrieval(fused, mode, searchQuery, periodDesc, rewriteMs, embedMs, searchMs);
    }

    private record Hits(List<Hit<ChunkDoc>> bm25, List<List<Hit<ChunkDoc>>> knn) {
        boolean isEmpty() {
            return bm25.isEmpty() && knn.stream().allMatch(List::isEmpty);
        }
    }

    private Hits search(String searchQuery, List<float[]> vectors, List<Query> filters, int candidates) {
        List<Hit<ChunkDoc>> bm25 = FilingSearchService.call(() -> es.search(s -> s.index(indexManager.alias())
                .size(candidates)
                .query(q -> q.bool(b -> b.must(m -> m.match(mm -> mm.field("text").query(searchQuery))).filter(filters)))
                .source(src -> src.filter(f -> f.excludes("embedding"))), ChunkDoc.class)).hits().hits();
        List<List<Hit<ChunkDoc>>> knn = new ArrayList<>();
        for (float[] v : vectors) {
            List<Float> qv = new ArrayList<>(v.length);
            for (float x : v) {
                qv.add(x);
            }
            SearchResponse<ChunkDoc> resp = FilingSearchService.call(() -> es.search(s -> s.index(indexManager.alias())
                    .size(candidates)
                    .knn(k -> k.field("embedding").queryVector(qv).k(candidates).numCandidates(candidates * 5)
                            .filter(filters))
                    .source(src -> src.filter(f -> f.excludes("embedding"))), ChunkDoc.class));
            knn.add(resp.hits().hits());
        }
        return new Hits(bm25, knn);
    }

    /**
     * 公司财年在哪天结束：取最近一份 10-K 的报告期末。没传 symbol 返回 null（财年类期间没法算，不过滤）；
     * 公司没有 10-K（比如埃克森美孚只抓到了 10-Q）按 12 月 31 日；查询出错不缓存，返回 null。
     */
    LocalDate latestFyEnd(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return null;
        }
        String sym = symbol.toUpperCase();
        LocalDate cached = fyEndCache.get(sym);
        if (cached != null) {
            return cached;
        }
        try {
            List<Hit<ChunkDoc>> hits = es.search(s -> s.index(indexManager.alias()).size(1)
                    .query(q -> q.bool(b -> b.filter(f -> f.term(t -> t.field("symbol").value(sym)))
                            .filter(f -> f.term(t -> t.field("form").value("10-K")))))
                    .sort(o -> o.field(fs -> fs.field("report_date").order(SortOrder.Desc)))
                    .source(src -> src.filter(f -> f.includes("report_date"))), ChunkDoc.class).hits().hits();
            LocalDate end = hits.isEmpty() || hits.get(0).source() == null || hits.get(0).source().getReportDate() == null
                    ? LocalDate.of(2000, 12, 31)
                    : LocalDate.parse(hits.get(0).source().getReportDate());
            fyEndCache.put(sym, end);
            return end;
        } catch (Exception e) {
            log.warn("look up fiscal year end of {} failed: {}", sym, e.toString());
            return null;
        }
    }

    static List<RetrievedChunk> fuse(List<Hit<ChunkDoc>> bm25, List<Hit<ChunkDoc>> knn, int topK) {
        return fuseAll(bm25, List.of(knn), topK);
    }

    /** 一路 BM25 + 若干路向量检索做 RRF；vectorRank 记的是各路向量检索里最好的名次 */
    static List<RetrievedChunk> fuseAll(List<Hit<ChunkDoc>> bm25, List<List<Hit<ChunkDoc>>> knnLists, int topK) {
        Map<String, Acc> acc = new LinkedHashMap<>();
        for (int i = 0; i < bm25.size(); i++) {
            Acc a = acc.computeIfAbsent(bm25.get(i).id(), k -> new Acc());
            a.doc = bm25.get(i).source();
            a.bm25Rank = i + 1;
            a.score += 1.0 / (RRF_K + i + 1);
        }
        for (List<Hit<ChunkDoc>> knn : knnLists) {
            for (int i = 0; i < knn.size(); i++) {
                Acc a = acc.computeIfAbsent(knn.get(i).id(), k -> new Acc());
                a.doc = knn.get(i).source();
                a.vectorRank = a.vectorRank == null ? i + 1 : Math.min(a.vectorRank, i + 1);
                a.score += 1.0 / (RRF_K + i + 1);
            }
        }
        List<Acc> sorted = acc.values().stream().sorted(Comparator.comparingDouble((Acc a) -> -a.score)).toList();
        // 去重：10-K 和每份 10-Q 会重复披露同样的风险因素，实测前 5 名里有 3 段是同一句话。
        // 正文开头相同（归一化后前 200 字符）的只保留排名最高的一段，后面的名额让给其他内容。
        // 只在不同公告之间去重：同一篇公告里开头相同的是同一张大表切出来的几块（每块都重复标题和表头），
        // 内容不同，不能删（实测摩根大通分部表含净利润的那一块就是这样被当成重复删掉的）
        Map<String, Long> seen = new java.util.HashMap<>();
        List<RetrievedChunk> out = new ArrayList<>();
        for (Acc a : sorted) {
            if (out.size() >= topK) {
                break;
            }
            Long firstFiling = seen.putIfAbsent(dedupKey(a.doc.getText()), a.doc.getFilingId());
            if (firstFiling != null && !firstFiling.equals(a.doc.getFilingId())) {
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
