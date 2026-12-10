package com.example.stock.filing.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import com.example.stock.filing.config.FilingProperties;
import com.example.stock.filing.client.SecDtos;
import com.example.stock.filing.entity.SecFiling;
import com.example.stock.filing.entity.SecFilingContent;
import com.example.stock.filing.mapper.SecFilingContentMapper;
import com.example.stock.filing.mapper.SecFilingMapper;
import com.example.stock.filing.rag.EmbeddingService;
import com.example.stock.filing.search.ChunkDoc;
import com.example.stock.filing.search.SecIndexManager;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 把一篇公告写进 ES：读正文 → 切块 → 分批向量化 → bulk 写入 → 删掉多余的旧块 → 标记 INDEXED。
 * <p>
 * 幂等：文档 ID 是 accessionNo#chunkNo，重复执行是覆盖；切块参数变了块数变少时，chunk_no ≥ 新块数的旧块被删掉。
 * 所以消息重复投递、补偿任务重发、手动重建都可以放心地再执行一次。
 */
@Slf4j
@Service
public class FilingIndexer {

    private final SecFilingMapper filingMapper;
    private final SecFilingContentMapper contentMapper;
    private final EmbeddingService embedding;
    private final ElasticsearchClient es;
    private final SecIndexManager indexManager;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ChunkSplitter splitter;
    private final int batchSize;

    public FilingIndexer(SecFilingMapper filingMapper, SecFilingContentMapper contentMapper, EmbeddingService embedding,
                         ElasticsearchClient es, SecIndexManager indexManager, ObjectMapper objectMapper, Clock clock,
                         FilingProperties props) {
        this.filingMapper = filingMapper;
        this.contentMapper = contentMapper;
        this.embedding = embedding;
        this.es = es;
        this.indexManager = indexManager;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.splitter = new ChunkSplitter(props.filing().chunkSize(), props.filing().chunkOverlap());
        this.batchSize = props.filing().embedBatchSize();
    }

    /** 不可重试的错误（数据本身有问题），消费者捕获后直接标记失败，不再重投 */
    public static class PermanentIndexException extends RuntimeException {
        public PermanentIndexException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public void index(FilingMessages.IndexMessage msg) throws IOException {
        SecFiling f = filingMapper.selectById(msg.filingId());
        if (f == null) {
            log.warn("filing {} not found, skip", msg.filingId());
            return;
        }
        if (!msg.force() && SecFiling.INDEXED.equals(f.getStatus()) && embedding.modelName().equals(f.getEmbedModel())
                && Integer.valueOf(ChunkSplitter.VERSION).equals(f.getChunkerVersion())) {
            log.info("filing {} already indexed, skip duplicate message", f.getId());
            return;
        }
        long t0 = System.currentTimeMillis();
        List<ChunkSplitter.Chunk> chunks = splitter.split(loadSections(f));
        String alias = indexManager.alias();
        // 向量化时在正文前加上“公司 类型 日期 | 章节”：单看一段正文常常不知道说的是哪家公司、哪一部分
        String header = f.getSymbol() + " " + f.getCompany() + " " + f.getForm() + " " + f.getFilingDate();

        for (int i = 0; i < chunks.size(); i += batchSize) {
            List<ChunkSplitter.Chunk> batch = chunks.subList(i, Math.min(i + batchSize, chunks.size()));
            List<float[]> vectors = embedding.embedForIndex(
                    batch.stream().map(c -> header + " | " + c.section() + "\n" + c.text()).toList());
            BulkRequest.Builder br = new BulkRequest.Builder();
            for (int j = 0; j < batch.size(); j++) {
                ChunkDoc doc = toDoc(f, batch.get(j), vectors.get(j));
                br.operations(op -> op.index(ix -> ix.index(alias).id(doc.getChunkId()).document(doc)));
            }
            BulkResponse resp = es.bulk(br.build());
            if (resp.errors()) {
                BulkResponseItem bad = resp.items().stream().filter(it -> it.error() != null).findFirst().orElseThrow();
                throw new IllegalStateException("bulk failed for " + bad.id() + ": " + bad.error().reason());
            }
        }
        int n = chunks.size();
        es.deleteByQuery(d -> d.index(alias).query(q -> q.bool(b -> b
                .filter(ff -> ff.term(t -> t.field("accession_no").value(f.getAccessionNo())))
                .filter(ff -> ff.range(r -> r.number(num -> num.field("chunk_no").gte((double) n)))))));
        filingMapper.markIndexed(f.getId(), n, embedding.modelName(), ChunkSplitter.VERSION, LocalDateTime.now(clock));
        log.info("filing {} {} {} indexed: {} chunks, {} chars in {} ms", f.getId(), f.getSymbol(), f.getForm(), n,
                f.getCharCount(), System.currentTimeMillis() - t0);
    }

    private List<SecDtos.Section> loadSections(SecFiling f) {
        SecFilingContent c = contentMapper.selectById(f.getId());
        if (c == null) {
            throw new PermanentIndexException("content missing for filing " + f.getId(), null);
        }
        try {
            return objectMapper.readValue(c.getSections(), new TypeReference<>() {
            });
        } catch (IOException e) {
            throw new PermanentIndexException("bad content json for filing " + f.getId(), e);
        }
    }

    private ChunkDoc toDoc(SecFiling f, ChunkSplitter.Chunk c, float[] vector) {
        ChunkDoc d = new ChunkDoc();
        d.setChunkId(ChunkDoc.id(f.getAccessionNo(), c.no()));
        d.setFilingId(f.getId());
        d.setAccessionNo(f.getAccessionNo());
        d.setSymbol(f.getSymbol());
        d.setCompany(f.getCompany());
        d.setForm(f.getForm());
        d.setFilingDate(f.getFilingDate().toString());
        d.setReportDate(f.getReportDate() == null ? null : f.getReportDate().toString());
        d.setSection(c.section());
        d.setChunkNo(c.no());
        d.setUrl(f.getUrl());
        d.setEmbedModel(embedding.modelName());
        d.setText(c.text());
        d.setEmbedding(vector);
        return d;
    }
}
