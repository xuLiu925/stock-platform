package com.example.stock.alert.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.alert.entity.NotificationRecord;
import org.apache.ibatis.annotations.Insert;

public interface NotificationMapper extends BaseMapper<NotificationRecord> {

    /** alert_id 唯一，重复的通知被忽略；返回 1 表示新写入（这时才真正通知用户） */
    @Insert("INSERT IGNORE INTO alert_notification (alert_id, user_id, symbol, message, tick_time) "
            + "VALUES (#{alertId}, #{userId}, #{symbol}, #{message}, #{tickTime})")
    int insertIgnore(NotificationRecord r);
}
