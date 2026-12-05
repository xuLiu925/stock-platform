package com.example.stock.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.market.entity.Stock;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface StockMapper extends BaseMapper<Stock> {

    @Insert("""
            INSERT INTO stock (symbol, name, exchange, currency)
            VALUES (#{symbol}, #{name}, #{exchange}, 'USD') AS new
            ON DUPLICATE KEY UPDATE name = new.name, exchange = new.exchange
            """)
    int upsert(@Param("symbol") String symbol, @Param("name") String name, @Param("exchange") String exchange);
}
