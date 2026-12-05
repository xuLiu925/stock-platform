package com.example.stock.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.market.entity.DailyRow;
import com.example.stock.market.entity.StockDaily;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

public interface StockDailyMapper extends BaseMapper<StockDaily> {

    /** 批量 upsert：唯一键 (stock_id, trade_date) 冲突时更新，重复采集不会产生重复行 */
    int upsertBatch(@Param("list") List<StockDaily> list);

    LocalDate selectLatestTradeDate(@Param("stockId") long stockId);

    long countRange(@Param("stockId") long stockId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    List<DailyRow> selectRange(@Param("stockId") long stockId, @Param("start") LocalDate start,
                               @Param("end") LocalDate end, @Param("offset") long offset, @Param("limit") int limit);
}
