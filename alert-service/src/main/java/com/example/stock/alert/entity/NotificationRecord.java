package com.example.stock.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("alert_notification")
public class NotificationRecord {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long alertId;
    private Long userId;
    private String symbol;
    private String message;
    private LocalDateTime tickTime;
    private LocalDateTime createdAt;
}
