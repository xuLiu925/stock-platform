package com.example.stock.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("price_alert")
public class PriceAlert {
    public static final String ACTIVE = "ACTIVE";
    public static final String TRIGGERED = "TRIGGERED";
    public static final String CANCELLED = "CANCELLED";
    public static final String ABOVE = "ABOVE";
    public static final String BELOW = "BELOW";

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String symbol;
    private String direction;
    private BigDecimal targetPrice;
    private String status;
    private BigDecimal triggeredPrice;
    private LocalDateTime triggeredAt;
    private LocalDateTime createdAt;

    /** 这一跳价格是否满足条件 */
    public boolean matches(BigDecimal price) {
        int c = price.compareTo(targetPrice);
        return ABOVE.equals(direction) ? c >= 0 : c <= 0;
    }
}
