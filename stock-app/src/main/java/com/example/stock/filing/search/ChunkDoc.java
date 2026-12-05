package com.example.stock.filing.search;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/**
 * ES 里的一个切块。日期用字符串（yyyy-MM-dd）：ES 客户端用自己的 ObjectMapper，不依赖 Spring 的 Java 时间模块配置。
 * 文档 ID = accessionNo#chunkNo，重复索引同一篇公告是覆盖而不是新增（幂等）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ChunkDoc {
    private String chunkId;
    private Long filingId;
    private String accessionNo;
    private String symbol;
    private String company;
    private String form;
    private String filingDate;
    private String reportDate;
    private String section;
    private Integer chunkNo;
    private String url;
    private String embedModel;
    private String text;
    private float[] embedding;

    public static String id(String accessionNo, int chunkNo) {
        return accessionNo + "#" + chunkNo;
    }
}
