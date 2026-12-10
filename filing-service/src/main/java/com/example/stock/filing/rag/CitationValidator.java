package com.example.stock.filing.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 校验回答里的引用编号。大模型可能编出不存在的出处（比如只给了 5 段资料却引用 [7]），
 * 这类编号从回答里删掉并记一条警告；一个有效引用都没有、又不是“没找到”的回答，标记为 grounded=false。
 */
public final class CitationValidator {

    /** [1]、[1, 3]、[2][4] 都能识别 */
    private static final Pattern CITE = Pattern.compile("\\[(\\d+(?:\\s*[,，]\\s*\\d+)*)]");
    public static final String NOT_FOUND = "公告中没有找到相关信息";

    private CitationValidator() {
    }

    public record Result(String answer, Set<Integer> cited, List<Integer> invalid, boolean grounded) {
    }

    public static Result validate(String answer, int sourceCount) {
        Set<Integer> cited = new TreeSet<>();
        List<Integer> invalid = new ArrayList<>();
        Matcher m = CITE.matcher(answer);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            List<String> kept = new ArrayList<>();
            for (String part : m.group(1).split("[,，]")) {
                int n = Integer.parseInt(part.trim());
                if (n >= 1 && n <= sourceCount) {
                    cited.add(n);
                    kept.add(String.valueOf(n));
                } else {
                    invalid.add(n);
                }
            }
            m.appendReplacement(sb, kept.isEmpty() ? "" : Matcher.quoteReplacement("[" + String.join(", ", kept) + "]"));
        }
        m.appendTail(sb);
        String cleaned = sb.toString().strip();
        boolean grounded = !cited.isEmpty() || cleaned.contains(NOT_FOUND);
        return new Result(cleaned, cited, invalid, grounded);
    }
}
