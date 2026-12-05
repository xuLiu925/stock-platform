package com.example.stock.filing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("sec_filing_content")
public class SecFilingContent {
    @TableId(value = "filing_id", type = IdType.INPUT)
    private Long filingId;
    /** JSON 数组：[{name, text}] */
    private String sections;
}
