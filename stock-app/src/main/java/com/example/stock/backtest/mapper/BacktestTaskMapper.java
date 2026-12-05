package com.example.stock.backtest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.backtest.entity.BacktestTask;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务状态流转都用“带条件的 UPDATE”，靠影响行数判断成没成功，不先查再改（先查再改有并发窗口）。
 */
public interface BacktestTaskMapper extends BaseMapper<BacktestTask> {

    /**
     * 领取任务：PENDING，或者 RUNNING 但已超过租约（上一个执行者大概率挂了）。attempts + 1 作为本次执行的编号。
     */
    @Update("""
            UPDATE backtest_task
               SET status = 'RUNNING', attempts = attempts + 1, started_at = #{now}, error_msg = NULL
             WHERE id = #{id}
               AND (status = 'PENDING' OR (status = 'RUNNING' AND started_at < #{leaseCutoff}))
            """)
    int claim(@Param("id") long id, @Param("now") LocalDateTime now, @Param("leaseCutoff") LocalDateTime leaseCutoff);

    /**
     * 结束任务。条件里带 attempts：只有“当前这一次执行”能写结果。
     * 如果执行者 A 卡住超过租约、任务被 B 接手，A 回来后 attempts 已经不匹配，写不进去（相当于 fencing token）。
     */
    @Update("""
            UPDATE backtest_task
               SET status = #{status}, error_msg = #{errorMsg}, finished_at = #{now}
             WHERE id = #{id} AND status = 'RUNNING' AND attempts = #{attempt}
            """)
    int finish(@Param("id") long id, @Param("attempt") int attempt, @Param("status") String status,
               @Param("errorMsg") String errorMsg, @Param("now") LocalDateTime now);

    /** 执行出错、准备让消息重试：放回 PENDING，下一次投递可以立即领取 */
    @Update("""
            UPDATE backtest_task
               SET status = 'PENDING', error_msg = #{errorMsg}
             WHERE id = #{id} AND status = 'RUNNING' AND attempts = #{attempt}
            """)
    int release(@Param("id") long id, @Param("attempt") int attempt, @Param("errorMsg") String errorMsg);

    /** 死信：重试次数用完，标记失败（已经结束的任务不动） */
    @Update("""
            UPDATE backtest_task
               SET status = 'FAILED', finished_at = #{now},
                   error_msg = LEFT(CONCAT('重试次数用完，进入死信队列。最后一次错误：', IFNULL(error_msg, '无')), 1000)
             WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int failFromDlq(@Param("id") long id, @Param("now") LocalDateTime now);

    @Select("SELECT * FROM backtest_task WHERE user_id = #{userId} AND request_id = #{requestId}")
    BacktestTask selectByRequest(@Param("userId") long userId, @Param("requestId") String requestId);

    @Select("SELECT * FROM backtest_task WHERE user_id = #{userId} ORDER BY created_at DESC LIMIT #{limit}")
    List<BacktestTask> selectRecent(@Param("userId") long userId, @Param("limit") int limit);
}
