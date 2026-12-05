package com.example.stock.filing;

import co.elastic.clients.elasticsearch.core.search.Hit;
import com.example.stock.filing.client.SecDtos;
import com.example.stock.filing.rag.CitationValidator;
import com.example.stock.filing.rag.RetrievedChunk;
import com.example.stock.filing.search.ChunkDoc;
import com.example.stock.filing.service.ChunkSplitter;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RagUnitTest {

    @Test
    void citationOutOfRangeIsRemoved() {
        // 故障演练：只给了 3 段资料，模型却引用了 [7]
        CitationValidator.Result r = CitationValidator.validate("营收为 949 亿美元[1]，同比增长 6%[7]。服务创新高[2, 9]。", 3);
        assertThat(r.cited()).containsExactly(1, 2);
        assertThat(r.invalid()).containsExactly(7, 9);
        assertThat(r.answer()).isEqualTo("营收为 949 亿美元[1]，同比增长 6%。服务创新高[2]。");
        assertThat(r.grounded()).isTrue();
    }

    @Test
    void answerWithoutCitationIsNotGrounded() {
        CitationValidator.Result r = CitationValidator.validate("苹果是一家很好的公司。", 5);
        assertThat(r.grounded()).isFalse();
        assertThat(r.cited()).isEmpty();
    }

    @Test
    void notFoundAnswerIsGrounded() {
        CitationValidator.Result r = CitationValidator.validate(CitationValidator.NOT_FOUND + "。", 5);
        assertThat(r.grounded()).isTrue();
    }

    @Test
    void chineseCommaAndAdjacentCitations() {
        CitationValidator.Result r = CitationValidator.validate("A[1，3][2]", 3);
        assertThat(r.cited()).isEqualTo(Set.of(1, 2, 3));
        assertThat(r.answer()).isEqualTo("A[1, 3][2]");
    }

    @SuppressWarnings("unchecked")
    @Test
    void rrfPrefersChunksFoundByBothRetrievers() throws Exception {
        // a 只在关键词里排第 1；b 在两路都排第 2 → b 的 RRF 分数更高
        List<Hit<ChunkDoc>> bm25 = List.of(hit("a"), hit("b"), hit("c"));
        List<Hit<ChunkDoc>> knn = List.of(hit("d"), hit("b"), hit("e"));
        Method fuse = Class.forName("com.example.stock.filing.rag.HybridRetriever")
                .getDeclaredMethod("fuse", List.class, List.class, int.class);
        fuse.setAccessible(true);
        List<RetrievedChunk> out = (List<RetrievedChunk>) fuse.invoke(null, bm25, knn, 3);
        assertThat(out).extracting(RetrievedChunk::chunkId).containsExactly("b", "a", "d");
        assertThat(out.get(0).bm25Rank()).isEqualTo(2);
        assertThat(out.get(0).vectorRank()).isEqualTo(2);
        assertThat(out).extracting(RetrievedChunk::n).containsExactly(1, 2, 3);
    }

    @SuppressWarnings("unchecked")
    @Test
    void rrfDropsNearDuplicateChunks() throws Exception {
        // 10-K 和 10-Q 重复披露的同一段风险因素（只是空白和大小写不同），只保留排名最高的一段
        List<Hit<ChunkDoc>> bm25 = List.of(hit("k", "Export controls  restricting our ability"),
                hit("q", "export controls restricting\nour ability"), hit("x", "Something else"));
        Method fuse = Class.forName("com.example.stock.filing.rag.HybridRetriever")
                .getDeclaredMethod("fuse", List.class, List.class, int.class);
        fuse.setAccessible(true);
        List<RetrievedChunk> out = (List<RetrievedChunk>) fuse.invoke(null, bm25, List.of(), 2);
        assertThat(out).extracting(RetrievedChunk::chunkId).containsExactly("k", "x");
    }

    @Test
    void splitterKeepsChunksInsideSectionsWithOverlapLimit() {
        String para = "The Company repurchased shares under its program. ".repeat(60);   // 约 3000 字符
        ChunkSplitter splitter = new ChunkSplitter(1200, 150);
        List<ChunkSplitter.Chunk> chunks = splitter.split(List.of(
                new SecDtos.Section("Part II Item 5 Market", para),
                new SecDtos.Section("Part I Item 4 Mine Safety", "Not applicable."),
                new SecDtos.Section("Part II Item 7 MD&A", "Net sales increased 6 percent.")));
        assertThat(chunks).allSatisfy(c -> assertThat(c.text().length()).isLessThanOrEqualTo(1200));
        assertThat(chunks.stream().filter(c -> c.section().startsWith("Part II Item 5")).count()).isGreaterThanOrEqualTo(3);
        assertThat(chunks).extracting(ChunkSplitter.Chunk::section).doesNotContain("Part I Item 4 Mine Safety"); // 太短被丢弃
        assertThat(chunks.get(chunks.size() - 1).section()).isEqualTo("Part II Item 7 MD&A");
        assertThat(chunks).extracting(ChunkSplitter.Chunk::no)
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, chunks.size()).boxed().toList());
    }

    private static Hit<ChunkDoc> hit(String id) {
        return hit(id, "t " + id);
    }

    private static Hit<ChunkDoc> hit(String id, String text) {
        ChunkDoc d = new ChunkDoc();
        d.setChunkId(id);
        d.setFilingId(1L);
        d.setText(text);
        return Hit.of(h -> h.id(id).index("sec_chunks_v1").source(d));
    }
}
