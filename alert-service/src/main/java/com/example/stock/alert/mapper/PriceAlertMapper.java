package com.example.stock.alert.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.alert.entity.PriceAlert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public interface PriceAlertMapper extends BaseMapper<PriceAlert> {

    /**
     * 条件更新：只有还是 ACTIVE 的提醒才能被标记为已触发。返回 1 表示这次触发成功；
     * 0 表示已经被触发或取消过（重复消费、多实例同时处理都只会有一次成功）。
     */
    @Update("UPDATE price_alert SET status = 'TRIGGERED', triggered_price = #{price}, triggered_at = #{at} "
            + "WHERE id = #{id} AND status = 'ACTIVE'")
    int markTriggered(@Param("id") long id, @Param("price") BigDecimal price, @Param("at") LocalDateTime at);

    @Update("UPDATE price_alert SET status = 'CANCELLED' WHERE id = #{id} AND user_id = #{userId} AND status = 'ACTIVE'")
    int cancel(@Param("id") long id, @Param("userId") long userId);
}
