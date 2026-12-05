package com.example.stock.filing.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * 关键词搜索（BM25）。
 * <p>
 * 分页用 search_after 而不是 from/size：from/size 翻到第 N 页时每个分片都要取前 from+size 条再合并，
 * 越往后越慢，ES 默认限制 from+size ≤ 10000。search_after 带上上一页最后一条的排序值，代价和页码无关。
 * 排序值是 [_score, chunk_id]，chunk_id 唯一，保证同分时顺序稳定、不重不漏。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FilingSearchService {

    private static final String[] SOURCE_EXCLUDES = {"embedding", "text"};

    private final ElasticsearchClient es;
    private final SecIndexManager indexManager;
    private final ObjectMapper objectMapper;

    public record SearchHitVO(String chunkId, long filingId, String symbol, String company, String form,
                              String filingDate, String section, String url, double score, List<String> highlights) {
    }

    public record SearchPage(long total, List<SearchHitVO> hits, String nextCursor, long tookMs) {
    }

    public SearchPage search(String q, SearchFilter filter, int size, String cursor) {
        List<FieldValue> after = decodeCursor(cursor);
        List<Query> filters = filter.toQueries();
        SearchResponse<ChunkDoc> resp = call(() -> es.search(s -> {
            s.index(indexManager.alias())
                    .size(size)
                    .query(qq -> qq.bool(b -> b
                            .must(m -> m.match(mm -> mm.field("text").query(q)))
                            .filter(filters)))
                    .highlight(h -> h.fields("text", f -> f.fragmentSize(200).numberOfFragments(2)
                            .preTags("<em>").postTags("</em>")))
                    .sort(so -> so.score(sc -> sc.order(SortOrder.Desc)))
                    .sort(so -> so.field(f -> f.field("chunk_id").order(SortOrder.Asc)))
                    .source(src -> src.filter(f -> f.excludes(List.of(SOURCE_EXCLUDES))))
                    .trackTotalHits(t -> t.enabled(true));
            if (!after.isEmpty()) {
                s.searchAfter(after);
            }
            return s;
        }, ChunkDoc.class));

        List<SearchHitVO> hits = new ArrayList<>();
        for (Hit<ChunkDoc> h : resp.hits().hits()) {
            ChunkDoc d = h.source();
            hits.add(new SearchHitVO(d.getChunkId(), d.getFilingId(), d.getSymbol(), d.getCompany(), d.getForm(),
                    d.getFilingDate(), d.getSection(), d.getUrl(), h.score() == null ? 0 : h.score(),
                    h.highlight().getOrDefault("text", List.of())));
        }
        String next = null;
        if (hits.size() == size) {
            next = encodeCursor(resp.hits().hits().get(hits.size() - 1).sort());
        }
        long total = resp.hits().total() == null ? hits.size() : resp.hits().total().value();
        return new SearchPage(total, hits, next, resp.took());
    }

    @FunctionalInterface
    public interface EsCall<T> {
        T run() throws IOException;
    }

    /** ES 不可用（连不上、超时、索引不存在）统一转成 503，不把内部错误暴露给调用方 */
    public static <T> T call(EsCall<T> op) {
        try {
            return op.run();
        } catch (IOException e) {
            log.warn("es unavailable: {}", e.toString());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "搜索服务暂不可用");
        } catch (ElasticsearchException e) {
            log.warn("es error: {}", e.getMessage());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "搜索服务暂不可用");
        }
    }

    private String encodeCursor(List<FieldValue> sort) {
        List<Object> raw = sort.stream().map(FieldValue::_get).toList();
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(objectMapper.writeValueAsBytes(raw));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<FieldValue> decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return List.of();
        }
        try {
            List<Object> raw = objectMapper.readValue(
                    new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8), new TypeReference<>() {
                    });
            if (raw.size() != 2) {
                throw new IllegalArgumentException("bad cursor");
            }
            return List.of(FieldValue.of(((Number) raw.get(0)).doubleValue()), FieldValue.of(raw.get(1).toString()));
        } catch (IOException | RuntimeException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "cursor 无效");
        }
    }
}
