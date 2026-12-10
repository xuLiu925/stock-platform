package com.example.stock.filing.web;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.stock.common.ApiResponse;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.common.PageResult;
import com.example.stock.filing.config.FilingProperties;
import com.example.stock.filing.config.RagRuntimeProperties;
import com.example.stock.common.config.RefreshableProperties;
import com.example.stock.filing.entity.SecFiling;
import com.example.stock.filing.mapper.SecFilingMapper;
import com.example.stock.filing.rag.EmbeddingService;
import com.example.stock.filing.rag.HybridRetriever;
import com.example.stock.filing.rag.RagService;
import com.example.stock.filing.search.FilingSearchService;
import com.example.stock.filing.search.SearchFilter;
import com.example.stock.filing.search.SecIndexManager;
import com.example.stock.filing.service.FilingSyncService;
import com.example.stock.filing.service.IndexerGate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Validated
@RestController
@RequestMapping("/api/filings")
@RequiredArgsConstructor
public class FilingController {

    private final SecFilingMapper filingMapper;
    private final FilingSearchService searchService;
    private final RagService ragService;
    private final FilingSyncService syncService;
    private final SecIndexManager indexManager;
    private final FilingProperties props;
    private final RefreshableProperties<RagRuntimeProperties> ragRuntime;
    private final IndexerGate indexerGate;
    private final EmbeddingService embedding;

    /** 公告列表（MySQL），按提交日期倒序 */
    @GetMapping
    public ApiResponse<PageResult<SecFiling>> list(@RequestParam(required = false) String symbol,
                                                   @RequestParam(required = false) String form,
                                                   @RequestParam(required = false) String status,
                                                   @RequestParam(defaultValue = "1") @Min(1) int page,
                                                   @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        LambdaQueryWrapper<SecFiling> q = new LambdaQueryWrapper<SecFiling>()
                .eq(symbol != null, SecFiling::getSymbol, symbol == null ? null : symbol.toUpperCase())
                .eq(form != null, SecFiling::getForm, form == null ? null : form.toUpperCase())
                .eq(status != null, SecFiling::getStatus, status == null ? null : status.toUpperCase())
                .orderByDesc(SecFiling::getFilingDate).orderByDesc(SecFiling::getId);
        long total = filingMapper.selectCount(q);
        List<SecFiling> rows = filingMapper.selectList(q.last("LIMIT " + (page - 1) * size + "," + size));
        return ApiResponse.ok(new PageResult<>(total, page, size, rows));
    }

    /** 关键词搜索，例：GET /api/filings/search?q=share repurchase&symbol=AAPL */
    @GetMapping("/search")
    public ApiResponse<FilingSearchService.SearchPage> search(
            @RequestParam @NotBlank @Size(max = 200) String q,
            @RequestParam(required = false) String symbol,
            @RequestParam(required = false) String form,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
            @RequestParam(required = false) String cursor) {
        return ApiResponse.ok(searchService.search(q, new SearchFilter(symbol, form, from, to), size, cursor));
    }

    /** 带出处的问答（一次性返回，纯 CPU 推理一般要几十秒） */
    @PostMapping("/ask")
    public ApiResponse<RagService.Answer> ask(@Valid @RequestBody AskRequest req) {
        return ApiResponse.ok(ragService.ask(req.question(), filter(req)));
    }

    /**
     * 只检索不回答（评测用，scripts/eval/rag_eval.py）：返回融合后的段落全文和各路名次。
     * topK 最大 60（BM25 20 条 + 两路向量各 20 条），取满时能算出每一路单独的召回；rewrite 不传就按配置。
     */
    @PostMapping("/retrieve")
    public ApiResponse<HybridRetriever.Retrieval> retrieve(@Valid @RequestBody AskRequest req,
                                                           @RequestParam(required = false) @Min(1) @Max(60) Integer topK,
                                                           @RequestParam(required = false) Boolean rewrite) {
        return ApiResponse.ok(ragService.retrieve(req.question(), filter(req),
                topK == null ? ragRuntime.get().topK() : topK,
                rewrite == null ? ragRuntime.get().rewriteEnabled() : rewrite));
    }

    /**
     * 流式问答（SSE）。事件：sources（检索到的资料）→ token（回答片段，多次）→ done（校验后的完整结果）或 error。
     * 用 SSE 而不是 WebSocket：只需要服务端单向推送，SSE 就是普通 HTTP，经过 Nginx/网关更简单。
     */
    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askStream(@Valid @RequestBody AskRequest req) {
        SseEmitter emitter = new SseEmitter(props.rag().chatTimeout().plusSeconds(60).toMillis());
        try {
            ragService.askStream(req.question(), filter(req), new RagService.StreamSink() {
                @Override
                public void sources(List<RagService.Source> sources, String mode) {
                    send(emitter, "sources", Map.of("mode", mode, "sources", sources));
                }

                @Override
                public void token(String text) {
                    send(emitter, "token", Map.of("t", text));
                }

                @Override
                public void done(RagService.Answer answer) {
                    send(emitter, "done", answer);
                    emitter.complete();
                }

                @Override
                public void error(String message) {
                    send(emitter, "error", Map.of("message", message));
                    emitter.complete();
                }
            });
        } catch (BizException e) {
            // 429 / 503：响应类型已经是 text/event-stream，不能再返回 JSON 错误体，用 error 事件告诉前端
            send(emitter, "error", Map.of("code", e.getErrorCode().getCode(), "message", e.getMessage()));
            emitter.complete();
        }
        return emitter;
    }

    // ---------------- 管理接口 ----------------

    /** 抓取公告（异步），例：POST /api/filings/sync?symbols=AAPL,MSFT&since=2025-12-01；不传 symbols 表示整个股票池 */
    @PostMapping("/sync")
    public ResponseEntity<ApiResponse<FilingSyncService.Accepted>> sync(
            @RequestParam(required = false) List<String> symbols,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate since) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(syncService.submit(symbols, since)));
    }

    /** 重建一篇公告的索引 */
    @PostMapping("/{id}/reindex")
    public ApiResponse<String> reindex(@PathVariable long id) {
        syncService.reindex(id);
        return ApiResponse.ok("queued");
    }

    /** 重建过时的索引（换了向量模型或切块规则），例：POST /api/filings/reindex-outdated?symbol=JPM */
    @PostMapping("/reindex-outdated")
    public ApiResponse<Integer> reindexOutdated(@RequestParam(required = false) String symbol) {
        return ApiResponse.ok(syncService.reindexOutdated(symbol, embedding.modelName()));
    }

    /** 立即执行一次补偿扫描（平时由 XXL-JOB 任务执行） */
    @PostMapping("/resend-stale")
    public ApiResponse<Integer> resendStale() {
        return ApiResponse.ok(syncService.resendStale());
    }

    /** 索引状态：别名指向哪个索引 + MySQL 里各状态的公告数 */
    @GetMapping("/index")
    public ApiResponse<Map<String, Object>> indexInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("alias", indexManager.alias());
        info.put("indices", FilingSearchService.call(indexManager::currentIndices));
        for (String s : List.of(SecFiling.FETCHED, SecFiling.INDEXED, SecFiling.FAILED)) {
            info.put(s, filingMapper.selectCount(new LambdaQueryWrapper<SecFiling>().eq(SecFiling::getStatus, s)));
        }
        return ApiResponse.ok(info);
    }

    /** 暂停索引消费（停写）：重建索引期间、或者问答实测时让出 CPU */
    @PostMapping("/indexer/pause")
    public ApiResponse<IndexerGate.State> pauseIndexer() {
        indexerGate.pause();
        return ApiResponse.ok(indexerGate.state());
    }

    @PostMapping("/indexer/resume")
    public ApiResponse<IndexerGate.State> resumeIndexer() {
        indexerGate.resume();
        return ApiResponse.ok(indexerGate.state());
    }

    /**
     * 按新版本 mapping 重建索引并切换别名，例：POST /api/filings/index/rebuild?version=2
     * <p>
     * 先停写：暂停索引消费并等正在处理的公告结束，重建和切换期间不会有数据只写进旧索引；
     * 积压的消息留在 MQ 里，切换后恢复消费，直接写进新索引。
     */
    @PostMapping("/index/rebuild")
    public ApiResponse<Map<String, Object>> rebuild(@RequestParam @Min(1) int version) throws InterruptedException {
        boolean wasPaused = indexerGate.state().paused();
        indexerGate.pause();
        try {
            long t0 = System.currentTimeMillis();
            if (!indexerGate.awaitIdle(Duration.ofMinutes(10))) {
                throw new BizException(ErrorCode.INDEXING_IN_PROGRESS, "等待正在处理的公告超时，稍后再试");
            }
            long waitedMs = System.currentTimeMillis() - t0;
            SecIndexManager.RebuildResult r = FilingSearchService.call(() -> {
                try {
                    return indexManager.rebuild(version);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                }
            });
            return ApiResponse.ok(Map.of("result", r, "indexerWasPaused", wasPaused, "waitedMs", waitedMs));
        } finally {
            if (!wasPaused) {
                indexerGate.resume();
            }
        }
    }

    private static SearchFilter filter(AskRequest req) {
        return new SearchFilter(req.symbol(), req.form(), req.from(), req.to());
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // 客户端断开：后面的 token 都发不出去了，模型会继续算完（Ollama 不支持中途取消），只记日志
            log.debug("sse send {} failed: {}", event, e.toString());
        }
    }
}
