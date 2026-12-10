package com.example.stock.filing.client;

import java.time.LocalDate;
import java.util.List;

/** 采集服务 /v1/sec/* 接口的返回格式 */
public final class SecDtos {

    private SecDtos() {
    }

    public record FilingList(String symbol, int cik, String company, List<FilingMeta> filings) {
    }

    public record FilingMeta(String accessionNo, String form, LocalDate filingDate, LocalDate reportDate,
                             String primaryDocument, String url, String items) {
    }

    public record FilingDocument(String symbol, String accessionNo, String url, List<String> exhibits,
                                 int charCount, List<Section> sections) {
    }

    public record Section(String name, String text) {
    }
}
