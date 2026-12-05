package com.example.stock.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.stock.market.entity.CorporateAction;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface CorporateActionMapper extends BaseMapper<CorporateAction> {

    int upsertBatch(@Param("list") List<CorporateAction> list);
}
