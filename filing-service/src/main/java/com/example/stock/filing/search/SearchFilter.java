package com.example.stock.filing.search;

import co.elastic.clients.elasticsearch._types.query_dsl.Query;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 搜索和问答共用的过滤条件：放在 bool.filter 里，不参与打分，结果可以被 ES 缓存。 */
public record SearchFilter(String symbol, String form, LocalDate from, LocalDate to) {

    public List<Query> toQueries() {
        List<Query> list = new ArrayList<>();
        if (symbol != null && !symbol.isBlank()) {
            list.add(Query.of(q -> q.term(t -> t.field("symbol").value(symbol.toUpperCase()))));
        }
        if (form != null && !form.isBlank()) {
            list.add(Query.of(q -> q.term(t -> t.field("form").value(form.toUpperCase()))));
        }
        if (from != null || to != null) {
            list.add(Query.of(q -> q.range(r -> r.date(d -> {
                d.field("filing_date");
                if (from != null) {
                    d.gte(from.toString());
                }
                if (to != null) {
                    d.lte(to.toString());
                }
                return d;
            }))));
        }
        return list;
    }
}
