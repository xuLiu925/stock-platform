package com.example.stock.filing.service;

import com.example.stock.filing.client.SecDtos;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;

import java.util.ArrayList;
import java.util.List;

/**
 * 切块：先按章节（Item 1A 风险因素、Item 7 管理层讨论……），章节内再用 LangChain4j 的递归切分器
 * 按段落 → 行 → 句子 → 单词逐级切到 chunkSize 以内，相邻块重叠 chunkOverlap 个字符。
 * 不跨章节切：一个块只属于一个章节，引用出处时能准确说出“10-K 第 1A 项”。
 */
public class ChunkSplitter {

    private final DocumentSplitter splitter;

    public ChunkSplitter(int chunkSize, int overlap) {
        this.splitter = DocumentSplitters.recursive(chunkSize, overlap);
    }

    public record Chunk(int no, String section, String text) {
    }

    public List<Chunk> split(List<SecDtos.Section> sections) {
        List<Chunk> out = new ArrayList<>();
        for (SecDtos.Section s : sections) {
            if (s.text() == null || s.text().isBlank()) {
                continue;
            }
            for (TextSegment seg : splitter.split(Document.from(s.text()))) {
                String text = seg.text().strip();
                if (text.length() >= 20) {   // 丢掉页眉、孤立的标题这类碎片
                    out.add(new Chunk(out.size(), s.name(), text));
                }
            }
        }
        return out;
    }
}
