package com.example.stock.collect.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("collect_task_log")
public class CollectTaskLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String batchId;
    private Long stockId;
    private String symbol;
    /** BACKFILL / DAILY */
    private String taskType;
    private LocalDate rangeStart;
    private LocalDate rangeEnd;
    /** PENDING / RUNNING / SUCCESS / FAILED / SKIPPED */
    private String status;
    private String source;
    private Integer barCount;
    private Integer actionCount;
    private Integer attempts;
    private String errorMsg;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
}
