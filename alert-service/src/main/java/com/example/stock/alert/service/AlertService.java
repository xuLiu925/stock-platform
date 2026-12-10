package com.example.stock.alert.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.stock.alert.client.MarketClient;
import com.example.stock.alert.config.AlertRuntimeProperties;
import com.example.stock.common.config.RefreshableProperties;
import com.example.stock.alert.entity.NotificationRecord;
import com.example.stock.alert.entity.PriceAlert;
import com.example.stock.alert.mapper.NotificationMapper;
import com.example.stock.alert.mapper.PriceAlertMapper;
import com.example.stock.common.ApiResponse;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertService {

    private final PriceAlertMapper alertMapper;
    private final NotificationMapper notificationMapper;
    private final MarketClient marketClient;
    private final AlertRuleCache cache;
    private final RefreshableProperties<AlertRuntimeProperties> runtime;

    public PriceAlert create(long userId, String symbol, String direction, BigDecimal targetPrice) {
        String s = symbol.trim().toUpperCase(Locale.ROOT);
        String d = direction.trim().toUpperCase(Locale.ROOT);
        if (!PriceAlert.ABOVE.equals(d) && !PriceAlert.BELOW.equals(d)) {
            throw new IllegalArgumentException("direction 只能是 ABOVE 或 BELOW");
        }
        requireKnownSymbol(s);
        long active = alertMapper.selectCount(Wrappers.<PriceAlert>lambdaQuery()
                .eq(PriceAlert::getUserId, userId).eq(PriceAlert::getStatus, PriceAlert.ACTIVE));
        int maxActive = runtime.get().maxActivePerUser();   // 读一次：判断和提示用同一个值
        if (active >= maxActive) {
            throw new IllegalArgumentException("最多同时设置 " + maxActive + " 条提醒");
        }
        PriceAlert a = new PriceAlert();
        a.setUserId(userId);
        a.setSymbol(s);
        a.setDirection(d);
        a.setTargetPrice(targetPrice);
        a.setStatus(PriceAlert.ACTIVE);
        alertMapper.insert(a);
        cache.refresh();
        return alertMapper.selectById(a.getId());
    }

    public List<PriceAlert> list(long userId) {
        return alertMapper.selectList(Wrappers.<PriceAlert>lambdaQuery()
                .eq(PriceAlert::getUserId, userId).orderByDesc(PriceAlert::getId).last("LIMIT 100"));
    }

    public void cancel(long userId, long id) {
        if (alertMapper.cancel(id, userId) == 0) {
            throw new BizException(ErrorCode.API_NOT_FOUND, "提醒不存在或已经触发 / 取消: " + id);
        }
        cache.refresh();
    }

    public List<NotificationRecord> notifications(long userId) {
        return notificationMapper.selectList(Wrappers.<NotificationRecord>lambdaQuery()
                .eq(NotificationRecord::getUserId, userId).orderByDesc(NotificationRecord::getId).last("LIMIT 100"));
    }

    private void requireKnownSymbol(String symbol) {
        ApiResponse<List<MarketClient.LastClose>> resp;
        try {
            resp = marketClient.lastCloses();
        } catch (RuntimeException e) {
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "行情服务暂时不可用，请稍后再试");
        }
        boolean known = resp != null && resp.data() != null
                && resp.data().stream().anyMatch(c -> c.symbol().equals(symbol));
        if (!known) {
            throw new BizException(ErrorCode.STOCK_NOT_FOUND, "股票不存在: " + symbol);
        }
    }
}
