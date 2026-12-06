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

    @Test
    void bigTableChunksRepeatCaptionAndHeader() {
        // 摩根大通 10-Q 的结构：分部标题 → 说明 → 表格标题 → 两行表头 → 分组标签（没有 |）和数据行
        StringBuilder t = new StringBuilder("""
                The following sections provide a comparative discussion of the Firm's results by business segments.
                CONSUMER & COMMUNITY BANKING
                Refer to pages 65-68 of the 2025 Form 10-K for a discussion of the business profile of CCB.
                Selected income statement data
                Three months ended September 30, | Nine months ended September 30,
                (in millions, except ratios) | 2026 | 2025 | Change | 2026 | 2025 | Change
                Revenue
                """);
        for (int i = 0; i < 30; i++) {
            t.append("Fee line ").append(i).append(" | 1,036 | 969 | 7 | 2,954 | 2,696 | 10\n");
        }
        t.append("Net interest income | 15,819 | 14,856 | 6 | 45,649 | 43,393 | 5\n");
        t.append("Noninterest expense\n");
        for (int i = 0; i < 30; i++) {
            t.append("Expense line ").append(i).append(" | 4,715 | 4,357 | 8 | 14,019 | 12,992 | 8\n");
        }
        t.append("Net income was higher, driven by higher revenue.\n");

        List<ChunkSplitter.Chunk> chunks = new ChunkSplitter(1200, 150).split(List.of(new SecDtos.Section("Cover", t.toString())));
        List<ChunkSplitter.Chunk> table = chunks.stream().filter(c -> c.text().contains("| 2,954 |") || c.text().contains("| 14,019 |")
                || c.text().contains("15,819")).toList();
        assertThat(table).hasSizeGreaterThanOrEqualTo(3);
        assertThat(chunks).allSatisfy(c -> assertThat(c.text().length()).isLessThanOrEqualTo(1200));
        assertThat(table).allSatisfy(c -> assertThat(c.text())
                .contains("CONSUMER & COMMUNITY BANKING", "Selected income statement data",
                        "(in millions, except ratios) | 2026 | 2025"));
        ChunkSplitter.Chunk nii = table.stream().filter(c -> c.text().contains("Net interest income | 15,819")).findFirst().orElseThrow();
        assertThat(nii.text()).startsWith("CONSUMER & COMMUNITY BANKING");
        // 分组标签留在表格里，数据行一行不丢
        assertThat(String.join("\n", table.stream().map(ChunkSplitter.Chunk::text).toList()))
                .contains("Revenue", "Noninterest expense", "Fee line 29 |", "Expense line 0 |", "Expense line 29 |");
        assertThat(chunks.get(chunks.size() - 1).text()).contains("Net income was higher");
    }

    @Test
    void segmentNameAtTopOfPageReachesEveryTableChunk() {
        // 摩根大通业绩补充材料：上一页的表格和脚注 → Page 19 → 公司名 / 分部名 / 表名 / 单位 / QUARTERLY TRENDS / 1Q26 Change → 表格
        StringBuilder t = new StringBuilder("""
                Credit Portfolio VaR | 120 | 118 | 115
                (e)Credit Portfolio VaR includes the derivative CVA, hedges of the CVA and credit spread sensitivities of certain fair value option elected loans, and the related hedges.
                Page 19
                JPMORGAN CHASE & CO.
                ASSET & WEALTH MANAGEMENT
                FINANCIAL HIGHLIGHTS
                (in millions, except ratio and employee data)
                QUARTERLY TRENDS
                1Q26 Change
                1Q26 | 4Q25 | 3Q25 | 2Q25 | 1Q25 | 4Q25 | 1Q25
                INCOME STATEMENT
                """);
        for (int i = 0; i < 25; i++) {
            t.append("Revenue line ").append(i).append(" | 1,036 | 969 | 7 | 2,954 | 2,696 | 10 | 3\n");
        }
        t.append("NET INCOME | 1,792 | 1,671 | 1,540 | 1,486 | 1,583 | 7 | 13\n");
        for (int i = 0; i < 25; i++) {
            t.append("Metric line ").append(i).append(" | 4,715 | 4,357 | 8 | 14,019 | 12,992 | 8 | 1\n");
        }
        List<ChunkSplitter.Chunk> chunks = new ChunkSplitter(1200, 150)
                .split(List.of(new SecDtos.Section("Exhibit supplement.htm", t.toString())));
        List<ChunkSplitter.Chunk> table = chunks.stream().filter(c -> c.text().contains("| 1,036 |")
                || c.text().contains("| 4,715 |") || c.text().contains("NET INCOME")).toList();
        assertThat(table).hasSizeGreaterThanOrEqualTo(3);
        assertThat(table).allSatisfy(c -> assertThat(c.text())
                .contains("ASSET & WEALTH MANAGEMENT", "FINANCIAL HIGHLIGHTS", "1Q26 | 4Q25 | 3Q25"));
        // 分页标记之前是上一页：页码和上一页的数据都不能混进本页表格的标题
        assertThat(table).allSatisfy(c -> assertThat(c.text()).doesNotContain("Page 19", "Credit Portfolio VaR"));
        assertThat(chunks).allSatisfy(c -> assertThat(c.text().length()).isLessThanOrEqualTo(1200));
    }

    @Test
    void pageMarkDetection() {
        assertThat(ChunkSplitter.isPageMark("Page 11")).isTrue();
        assertThat(ChunkSplitter.isPageMark(" - 12 - ")).isTrue();
        assertThat(ChunkSplitter.isPageMark("27")).isTrue();
        assertThat(ChunkSplitter.isPageMark("2026")).isFalse();
        assertThat(ChunkSplitter.isPageMark("PAGE ONE SUMMARY")).isFalse();
    }

    @Test
    void smallTableStaysWithText() {
        String text = "Products and services net sales were as follows.\n"
                + "(in millions) | 2026 | 2025\nProducts | 307,003 | 294,866\nServices | 109,158 | 96,169\n"
                + "Services grew 13% driven by advertising.";
        List<ChunkSplitter.Chunk> chunks = new ChunkSplitter(1200, 150).split(List.of(new SecDtos.Section("Item 7", text)));
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).text()).isEqualTo(text);
    }

    @Test
    void headerRowDetection() {
        assertThat(ChunkSplitter.isHeaderRow("(in millions, except ratios) | 2026 | 2025 | Change")).isTrue();
        assertThat(ChunkSplitter.isHeaderRow("Three months ended September 30, | Nine months ended September 30,")).isTrue();
        assertThat(ChunkSplitter.isHeaderRow("Net interest income | 15,819 | 14,856 | 6")).isFalse();
        assertThat(ChunkSplitter.isHeaderRow("Revenue")).isFalse();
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
