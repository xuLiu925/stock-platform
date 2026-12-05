package com.example.stock.filing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("sec_filing")
public class SecFiling {
    public static final String FETCHED = "FETCHED";
    public static final String INDEXED = "INDEXED";
    public static final String FAILED = "FAILED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String symbol;
    private Integer cik;
    private String company;
    private String accessionNo;
    private String form;
    private LocalDate filingDate;
    private LocalDate reportDate;
    private String primaryDoc;
    private String url;
    private String items;
    private Integer sectionCount;
    private Integer charCount;
    private String status;
    private Integer chunkCount;
    private String embedModel;
    private Integer chunkerVersion;
    private String errorMsg;
    private LocalDateTime indexedAt;
    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime createdAt;
    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
