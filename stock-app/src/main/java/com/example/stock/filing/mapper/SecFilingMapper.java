package com.example.stock.filing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.filing.entity.SecFiling;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

public interface SecFilingMapper extends BaseMapper<SecFiling> {

    @Select("SELECT accession_no FROM sec_filing WHERE symbol = #{symbol}")
    List<String> selectAccessions(@Param("symbol") String symbol);

    /** 补偿扫描：抓取后一段时间仍未索引（消息发送失败或丢失），需要重新发消息 */
    @Select("SELECT id FROM sec_filing WHERE status = 'FETCHED' AND updated_at < #{before} ORDER BY id LIMIT #{limit}")
    List<Long> selectStaleFetched(@Param("before") LocalDateTime before, @Param("limit") int limit);

    @Update("UPDATE sec_filing SET status = 'INDEXED', chunk_count = #{chunks}, embed_model = #{model}, "
            + "chunker_version = #{chunker}, error_msg = NULL, indexed_at = #{now} WHERE id = #{id}")
    int markIndexed(@Param("id") long id, @Param("chunks") int chunks, @Param("model") String model,
                    @Param("chunker") int chunker, @Param("now") LocalDateTime now);

    /** 用旧的向量模型或旧的切块规则建的索引，需要重建 */
    @Select("<script>SELECT id FROM sec_filing WHERE status = 'INDEXED' "
            + "AND (embed_model IS NULL OR embed_model &lt;&gt; #{model} OR COALESCE(chunker_version, 1) &lt;&gt; #{chunker}) "
            + "<if test='symbol != null'>AND symbol = #{symbol} </if>ORDER BY id</script>")
    List<Long> selectOutdated(@Param("model") String model, @Param("chunker") int chunker,
                              @Param("symbol") String symbol);

    /** 只把还没成功的公告标记为失败：死信消息可能晚于一次成功的重建到达 */
    @Update("UPDATE sec_filing SET status = 'FAILED', error_msg = #{error} WHERE id = #{id} AND status <> 'INDEXED'")
    int markFailed(@Param("id") long id, @Param("error") String error);

    /** 手动重建单个公告前先改回 FETCHED，补偿扫描也能兜住这次重建 */
    @Update("UPDATE sec_filing SET status = 'FETCHED', error_msg = NULL WHERE id = #{id}")
    int markFetched(@Param("id") long id);
}
