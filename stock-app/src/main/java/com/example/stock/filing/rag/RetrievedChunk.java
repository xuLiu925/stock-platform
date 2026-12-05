package com.example.stock.filing.rag;

/** 检索出的一个块，n 是它在提示词里的编号（回答里用 [n] 引用） */
public record RetrievedChunk(int n, String chunkId, long filingId, String symbol, String company, String form,
                             String filingDate, String section, String url, String text,
                             Integer bm25Rank, Integer vectorRank, double rrfScore) {
}
