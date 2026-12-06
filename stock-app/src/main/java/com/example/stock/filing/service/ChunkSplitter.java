package com.example.stock.filing.service;

import com.example.stock.filing.client.SecDtos;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 切块：先按章节（Item 1A 风险因素、Item 7 管理层讨论……），章节内再切到 chunkSize 以内。
 * 不跨章节切：一个块只属于一个章节，引用出处时能准确说出“10-K 第 1A 项”。
 * <p>
 * 正文用 LangChain4j 的递归切分器：按段落 → 行 → 句子 → 单词逐级切，相邻块重叠 chunkOverlap 个字符。
 * <p>
 * 表格单独处理（版本 2）。采集服务把表格每行转成 {@code a | b | c}。超过一块的大表格如果也按行硬切，
 * 后面的块只剩数据行，看不出是哪个业务分部、哪一列是哪一年：实测摩根大通 10-Q 里
 * “消费者与社区银行”分部的净利息收入被模型当成了全公司的。
 * 所以大表格按行切，每一块开头都重复“表格前的标题 + 表头行”。
 * <p>
 * 版本 3：标题从“最近 2 行”放宽到“最近 6 行，遇到分页标记就停”。摩根大通业绩补充材料每页开头是
 * “Page 11 / 公司名 / 分部名 / 表名 / 单位 / QUARTERLY TRENDS / 1Q26 Change”，分部名在第 3 行，只取 2 行拿不到。
 */
public class ChunkSplitter {

    /** 切块规则的版本：规则变了要重新切块、重新向量化，旧版本的公告由 reindex-outdated 重建 */
    public static final int VERSION = 3;

    private static final String CELL_SEP = " | ";
    private static final int MIN_CHUNK = 20;
    /** 表格中间不带 | 的短行（“Revenue”“Noninterest expense” 这种分组标签）仍算表格的一部分 */
    private static final int LABEL_MAX = 80;
    /**
     * 表格标题：往前最多看 8 行，取最多 6 行像标题的短行（业务分部名、“Selected income statement data”、单位）。
     * 以句号结尾的是正文句子，跳过；遇到长段落或分页标记就停（再往前是上一页的内容）。
     */
    private static final int CAPTION_LOOKBACK = 8;
    private static final int CAPTION_LINES = 6;
    private static final int CAPTION_LINE_MAX = 120;
    private static final int PARAGRAPH_MIN = 200;
    private static final int HEADER_ROWS_MAX = 4;
    /** 除第一列外没有一个单元格是数值（年份不算）的行算表头，例如 “(in millions) | 2026 | 2025 | Change” */
    private static final Pattern YEAR = Pattern.compile("(19|20)\\d{2}");
    private static final Pattern NUMBER = Pattern.compile("[($-]*\\d[\\d,.]*%?\\)?");
    /** 分页标记：“Page 11”、“- 12 -”、单独一行的页码 */
    private static final Pattern PAGE_MARK = Pattern.compile("(?i)page\\s+\\d+|-\\s*\\d+\\s*-|\\d{1,3}");

    private final DocumentSplitter splitter;
    private final int chunkSize;

    public ChunkSplitter(int chunkSize, int overlap) {
        this.splitter = DocumentSplitters.recursive(chunkSize, overlap);
        this.chunkSize = chunkSize;
    }

    public record Chunk(int no, String section, String text) {
    }

    private record Block(boolean table, List<String> lines, List<String> caption) {
        String text() {
            return String.join("\n", lines);
        }
    }

    public List<Chunk> split(List<SecDtos.Section> sections) {
        List<Chunk> out = new ArrayList<>();
        for (SecDtos.Section s : sections) {
            if (s.text() == null || s.text().isBlank()) {
                continue;
            }
            List<String> texts = new ArrayList<>();
            StringBuilder buf = new StringBuilder();
            for (Block b : blocks(s.text())) {
                String t = b.text();
                if (!b.table() || t.length() <= chunkSize) {
                    // 正文、或者一块放得下的小表格：和前后正文放在一起；放不下就先把前面的切掉，让小表格从新的一块开头
                    if (b.table() && buf.length() + t.length() + 1 > chunkSize) {
                        flush(buf, texts);
                    }
                    if (!buf.isEmpty()) {
                        buf.append('\n');
                    }
                    buf.append(t);
                } else {
                    flush(buf, texts);
                    texts.addAll(splitTable(b));
                }
            }
            flush(buf, texts);
            for (String text : texts) {
                if (text.length() >= MIN_CHUNK) {   // 丢掉页眉、孤立的标题这类碎片
                    out.add(new Chunk(out.size(), s.name(), text));
                }
            }
        }
        return out;
    }

    private void flush(StringBuilder buf, List<String> texts) {
        if (buf.isEmpty()) {
            return;
        }
        for (TextSegment seg : splitter.split(Document.from(buf.toString()))) {
            texts.add(seg.text().strip());
        }
        buf.setLength(0);
    }

    /** 大表格按行切，每块开头重复标题和表头；单独一行就超长的（很少见）直接截断 */
    private List<String> splitTable(Block b) {
        List<String> rows = b.lines();
        int headerRows = 0;
        while (headerRows < Math.min(HEADER_ROWS_MAX, rows.size() - 1) && isHeaderRow(rows.get(headerRows))) {
            headerRows++;
        }
        // 开头的上下文最多占一块的 40%：表头优先（没有它数字对不上列），剩下的位置从近到远放标题
        int budget = chunkSize * 2 / 5;
        StringBuilder head = new StringBuilder();
        for (int i = 0; i < headerRows; i++) {
            head.append(rows.get(i)).append('\n');
        }
        if (head.length() > budget) {
            head.setLength(budget);
            head.append('\n');
        }
        String caption = "";
        List<String> caps = b.caption();
        for (int i = caps.size() - 1; i >= 0; i--) {
            String withMore = caps.get(i) + "\n" + caption;
            if (head.length() + withMore.length() > budget) {
                break;
            }
            caption = withMore;
        }
        String prefix = caption + head;

        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder(prefix);
        boolean hasRows = false;
        for (int i = headerRows; i < rows.size(); i++) {
            String row = rows.get(i);
            if (hasRows && cur.length() + row.length() + 1 > chunkSize) {
                out.add(cur.toString().strip());
                cur = new StringBuilder(prefix);
                hasRows = false;
            }
            int room = chunkSize - cur.length() - 1;
            cur.append(row.length() > room ? row.substring(0, Math.max(room, 0)) : row).append('\n');
            hasRows = true;
        }
        if (hasRows) {
            out.add(cur.toString().strip());
        }
        return out;
    }

    public static boolean isHeaderRow(String row) {
        if (!row.contains(CELL_SEP)) {
            return false;
        }
        String[] cells = row.split(Pattern.quote(CELL_SEP));
        for (int i = 1; i < cells.length; i++) {
            String c = cells[i].strip();
            if (NUMBER.matcher(c).matches() && !YEAR.matcher(c).matches()) {
                return false;
            }
        }
        return true;
    }

    public static boolean isPageMark(String line) {
        return PAGE_MARK.matcher(line.strip()).matches();
    }

    /** 把章节正文分成正文块和表格块；表格块记下它前面的几行短文字作为标题 */
    private static List<Block> blocks(String text) {
        String[] lines = text.split("\n");
        List<Block> out = new ArrayList<>();
        List<String> prose = new ArrayList<>();
        int i = 0;
        while (i < lines.length) {
            if (!lines[i].contains(CELL_SEP)) {
                prose.add(lines[i]);
                i++;
                continue;
            }
            List<String> table = new ArrayList<>();
            while (i < lines.length) {
                String l = lines[i];
                if (l.contains(CELL_SEP)) {
                    table.add(l);
                    i++;
                } else if (!l.isBlank() && l.length() <= LABEL_MAX && !isPageMark(l) && nextRowWithin(lines, i + 1, 2)) {
                    table.add(l);
                    i++;
                } else {
                    break;
                }
            }
            List<String> caption = new ArrayList<>();
            int stop = Math.max(0, prose.size() - CAPTION_LOOKBACK);
            for (int k = prose.size() - 1; k >= stop && caption.size() < CAPTION_LINES; k--) {
                String p = prose.get(k).strip();
                if (p.length() >= PARAGRAPH_MIN || isPageMark(p)) {
                    break;
                }
                if (p.isEmpty() || p.length() > CAPTION_LINE_MAX || p.endsWith(".")) {
                    continue;
                }
                caption.add(0, p);
            }
            if (!prose.isEmpty()) {
                out.add(new Block(false, prose, List.of()));
                prose = new ArrayList<>();
            }
            out.add(new Block(true, table, caption));
        }
        if (!prose.isEmpty()) {
            out.add(new Block(false, prose, List.of()));
        }
        return out;
    }

    private static boolean nextRowWithin(String[] lines, int from, int n) {
        for (int j = from; j < Math.min(lines.length, from + n); j++) {
            if (lines[j].contains(CELL_SEP)) {
                return true;
            }
        }
        return false;
    }
}
