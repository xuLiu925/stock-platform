package com.example.stock.watchlist;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface WatchlistMapper {

    @Select("""
            SELECT s.symbol FROM user_watchlist w JOIN stock s ON s.id = w.stock_id
            WHERE w.user_id = #{userId} ORDER BY w.created_at
            """)
    List<String> selectSymbols(@Param("userId") long userId);

    @Select("SELECT COUNT(*) FROM user_watchlist WHERE user_id = #{userId}")
    int countByUser(@Param("userId") long userId);

    /** 已存在时什么也不做（唯一键 uk_user_stock），返回 0 */
    @Insert("INSERT IGNORE INTO user_watchlist (user_id, stock_id) VALUES (#{userId}, #{stockId})")
    int insertIgnore(@Param("userId") long userId, @Param("stockId") long stockId);

    @Delete("DELETE FROM user_watchlist WHERE user_id = #{userId} AND stock_id = #{stockId}")
    int delete(@Param("userId") long userId, @Param("stockId") long stockId);
}
