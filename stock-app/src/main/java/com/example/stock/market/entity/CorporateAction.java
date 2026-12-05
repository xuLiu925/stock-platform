package com.example.stock.market.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("corporate_action")
public class CorporateAction {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long stockId;
    private LocalDate actionDate;
    /** SPLIT / DIVIDEND */
    private String actionType;
    private BigDecimal value;
    private String source;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
