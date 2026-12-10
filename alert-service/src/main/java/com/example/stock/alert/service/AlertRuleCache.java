package com.example.stock.alert.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.stock.alert.entity.PriceAlert;
import com.example.stock.alert.mapper.PriceAlertMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 生效中的提醒按股票代码缓存在内存里。每一跳行情都要判断，不能每次查库（20 只股票每秒 20 跳）。
 * <p>
 * 刷新：本实例新建 / 取消提醒后立即刷新；另外每 5 秒全量刷新一次，接住其他实例的改动。
 * 所以别的实例新建的提醒最多晚 5 秒生效。被触发的提醒先从缓存里移除，避免下一跳再判断一次
 * （即使判断了，条件更新也只会成功一次）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AlertRuleCache {

    private final PriceAlertMapper mapper;
    private volatile Map<String, List<PriceAlert>> bySymbol = Map.of();

    public List<PriceAlert> active(String symbol) {
        return bySymbol.getOrDefault(symbol, List.of());
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelay = 5000, initialDelay = 5000)
    public void refresh() {
        try {
            List<PriceAlert> all = mapper.selectList(Wrappers.<PriceAlert>lambdaQuery()
                    .eq(PriceAlert::getStatus, PriceAlert.ACTIVE));
            bySymbol = all.stream().collect(Collectors.groupingBy(PriceAlert::getSymbol));
        } catch (RuntimeException e) {
            // 数据库暂时不可用：继续用上一次的缓存
            log.warn("refresh active alerts failed, keep old cache: {}", e.toString());
        }
    }

    /** 已触发：从当前缓存里去掉（下一次全量刷新也不会再加载它） */
    public void remove(PriceAlert alert) {
        Map<String, List<PriceAlert>> m = new java.util.HashMap<>(bySymbol);
        m.computeIfPresent(alert.getSymbol(), (k, v) -> {
            List<PriceAlert> rest = v.stream().filter(a -> !a.getId().equals(alert.getId())).toList();
            return rest.isEmpty() ? null : rest;
        });
        bySymbol = Map.copyOf(m);
    }
}
