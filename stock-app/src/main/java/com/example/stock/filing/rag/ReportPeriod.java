package com.example.stock.filing.rag;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;

/**
 * 问题里点名的报告期间（查询改写时由大模型识别），转换成按 report_date（报告期末）过滤的条件。
 * <p>
 * 为什么要有：改写会去掉问题里的日期，避免日期冲淡关键词。但问题的关键就在期间时，比如“微软 2026 财年合计每股股息”，
 * 每份 10-Q 的股息表在关键词上都一样相关；评测里模型拿到的是只含三个季度的 10-Q，把三次 0.91 加起来答成 2.73（正确是 3.64）。
 * 期间不该当成关键词，而应该当成过滤条件。
 * <p>
 * 分工：模型只判断“问的是哪种期间”（财年 / 自然年 / 季度 / 某天），具体截止日由代码算。
 * 模型不知道各家公司的财年什么时候结束（微软 6 月底、英伟达 1 月下旬、沃尔玛 1 月底），这个从公司最近一份 10-K 的
 * report_date 推出来。
 */
public record ReportPeriod(Kind kind, int year, int quarter, LocalDate date) {

    public enum Kind { FISCAL_YEAR, CALENDAR_YEAR, FISCAL_QUARTER, CALENDAR_QUARTER, AS_OF }

    /** 10-K/10-Q 的报告期末允许偏差的天数：52/53 周财年的期末每年差几天（苹果 9 月 26 日、9 月 27 日…） */
    static final int TOLERANCE_DAYS = 14;
    /** 业绩 8-K 在期末之后几周才发：报告期末之后这么多天内的 8-K 也算这个期间的 */
    static final int EARNINGS_8K_DAYS = 75;

    private static final List<FieldValue> PERIODIC_FORMS =
            List.of(FieldValue.of("10-K"), FieldValue.of("10-Q"), FieldValue.of("10-K/A"), FieldValue.of("10-Q/A"));

    /** 解析改写结果里的 "period"；缺失、null、格式不对都返回 empty（不过滤，和以前一样） */
    public static Optional<ReportPeriod> fromJson(JsonNode n) {
        if (n == null || !n.isObject()) {
            return Optional.empty();
        }
        String type = n.path("type").asText("");
        int year = n.path("year").asInt(0);
        int quarter = n.path("quarter").asInt(0);
        boolean yearOk = year >= 2000 && year <= 2100;
        boolean quarterOk = quarter >= 1 && quarter <= 4;
        return switch (type) {
            case "fiscal_year" -> yearOk ? Optional.of(new ReportPeriod(Kind.FISCAL_YEAR, year, 0, null)) : Optional.empty();
            case "calendar_year" -> yearOk ? Optional.of(new ReportPeriod(Kind.CALENDAR_YEAR, year, 0, null)) : Optional.empty();
            case "quarter" -> yearOk && quarterOk
                    ? Optional.of(new ReportPeriod(n.path("fiscal").asBoolean(false) ? Kind.FISCAL_QUARTER : Kind.CALENDAR_QUARTER,
                    year, quarter, null))
                    : Optional.empty();
            case "as_of" -> {
                try {
                    LocalDate d = LocalDate.parse(n.path("date").asText(""));
                    yield d.getYear() >= 2000 && d.getYear() <= 2100
                            ? Optional.of(new ReportPeriod(Kind.AS_OF, d.getYear(), 0, d)) : Optional.empty();
                } catch (DateTimeParseException e) {
                    yield Optional.empty();
                }
            }
            default -> Optional.empty();
        };
    }

    /**
     * 期间的截止日（报告期末）。
     *
     * @param latestFyEnd 这家公司最近一份 10-K 的报告期末，用来确定财年在哪个月哪天结束；
     *                    null 表示不知道是哪家公司（没传 symbol），财年类的期间就没法算
     * @return empty 表示期间有歧义、不过滤
     */
    public Optional<LocalDate> endDate(LocalDate latestFyEnd) {
        return switch (kind) {
            case AS_OF -> Optional.of(date);
            case CALENDAR_QUARTER -> Optional.of(YearMonth.of(year, quarter * 3).atEndOfMonth());
            case FISCAL_YEAR -> latestFyEnd == null ? Optional.empty() : Optional.of(fiscalYearEnd(latestFyEnd, year));
            case FISCAL_QUARTER -> latestFyEnd == null ? Optional.empty()
                    : Optional.of(fiscalYearEnd(latestFyEnd, year).minusMonths(3L * (4 - quarter)));
            case CALENDAR_YEAR -> calendarYearEnd(latestFyEnd);
        };
    }

    /** 财年以结束的年份命名（微软 FY2026 截至 2026-06-30，英伟达 FY2026 截至 2026-01-25），月日沿用最近一份 10-K */
    static LocalDate fiscalYearEnd(LocalDate latestFyEnd, int fiscalYear) {
        YearMonth ym = YearMonth.of(fiscalYear, latestFyEnd.getMonth());
        return ym.atDay(Math.min(latestFyEnd.getDayOfMonth(), ym.lengthOfMonth()));
    }

    /**
     * “2025 年”：财年在年底前后结束的公司（12 月中旬到 1 月上旬，包括英特尔 12-27 这类 52 周财年），自然年就是财年；
     * 其他公司（微软、苹果、沃尔玛…）“2025 年”可能指自然年也可能指财年，有歧义，不过滤。
     */
    private Optional<LocalDate> calendarYearEnd(LocalDate latestFyEnd) {
        if (latestFyEnd == null) {
            return Optional.of(LocalDate.of(year, 12, 31));
        }
        int m = latestFyEnd.getMonthValue();
        int d = latestFyEnd.getDayOfMonth();
        if (m == 12 && d >= 15) {
            return Optional.of(fiscalYearEnd(latestFyEnd, year));
        }
        if (m == 1 && d <= 10) {        // 截至 1 月初的财年，通常按上一年命名
            return Optional.of(fiscalYearEnd(latestFyEnd, year + 1));
        }
        return Optional.empty();
    }

    /** 过滤条件：10-K/10-Q 的报告期末在截止日前后 14 天内，或者截止日之后 75 天内的 8-K（业绩新闻稿） */
    static Query filter(LocalDate end) {
        String lo = end.minusDays(TOLERANCE_DAYS).toString();
        String hi = end.plusDays(TOLERANCE_DAYS).toString();
        String eightKLo = end.plusDays(1).toString();
        String eightKHi = end.plusDays(EARNINGS_8K_DAYS).toString();
        return Query.of(q -> q.bool(b -> b.minimumShouldMatch("1")
                .should(s -> s.bool(p -> p
                        .filter(f -> f.terms(t -> t.field("form").terms(v -> v.value(PERIODIC_FORMS))))
                        .filter(f -> f.range(r -> r.date(d -> d.field("report_date").gte(lo).lte(hi))))))
                .should(s -> s.bool(p -> p
                        .filter(f -> f.term(t -> t.field("form").value("8-K")))
                        .filter(f -> f.range(r -> r.date(d -> d.field("report_date").gte(eightKLo).lte(eightKHi))))))));
    }

    /** 给接口返回、写日志用的说明 */
    public String describe(LocalDate end) {
        String what = switch (kind) {
            case FISCAL_YEAR -> "FY" + year;
            case CALENDAR_YEAR -> year + " 年";
            case FISCAL_QUARTER -> "FY" + year + " Q" + quarter;
            case CALENDAR_QUARTER -> year + " Q" + quarter;
            case AS_OF -> date.toString();
        };
        return end == null ? what + "（期间有歧义，未过滤）" : what + " → 报告期末 " + end;
    }
}
