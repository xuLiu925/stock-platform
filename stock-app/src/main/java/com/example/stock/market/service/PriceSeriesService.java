package com.example.stock.market.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.stock.market.entity.CorporateAction;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.entity.StockDaily;
import com.example.stock.market.mapper.CorporateActionMapper;
import com.example.stock.market.mapper.StockDailyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 给回测服务用的价格序列：一段时间的不复权日线 + 拆股分红记录，一次返回。
 * <p>
 * 拆服务前回测直接读 stock_daily、corporate_action 两张表；拆开后这两张表只归行情服务，回测改成调这个接口。
 * 返回原始价格和公司行动，复权仍由回测引擎自己算（数据约定：库里存不复权价，复权在使用时计算），
 * 这样行情服务不需要知道回测要哪种复权方式。
 */
@Service
@RequiredArgsConstructor
public class PriceSeriesService {

    private final StockService stockService;
    private final StockDailyMapper dailyMapper;
    private final CorporateActionMapper actionMapper;

    public record BarRow(LocalDate d, BigDecimal o, BigDecimal h, BigDecimal l, BigDecimal c, long v) {
    }

    public record ActionRow(LocalDate date, String type, BigDecimal value) {
    }

    public record Series(String symbol, List<BarRow> bars, List<ActionRow> actions) {
    }

    /** 股票不存在抛 BizException（404） */
    public Series load(String symbol, LocalDate from, LocalDate to) {
        Stock stock = stockService.getBySymbol(symbol);
        List<BarRow> bars = dailyMapper.selectList(new LambdaQueryWrapper<StockDaily>()
                        .select(StockDaily::getTradeDate, StockDaily::getOpenPrice, StockDaily::getHighPrice,
                                StockDaily::getLowPrice, StockDaily::getClosePrice, StockDaily::getVolume)
                        .eq(StockDaily::getStockId, stock.getId())
                        .between(StockDaily::getTradeDate, from, to)
                        .orderByAsc(StockDaily::getTradeDate))
                .stream()
                .map(d -> new BarRow(d.getTradeDate(), d.getOpenPrice(), d.getHighPrice(), d.getLowPrice(),
                        d.getClosePrice(), d.getVolume()))
                .toList();
        List<ActionRow> actions = actionMapper.selectList(new LambdaQueryWrapper<CorporateAction>()
                        .eq(CorporateAction::getStockId, stock.getId())
                        .between(CorporateAction::getActionDate, from, to))
                .stream()
                .map(a -> new ActionRow(a.getActionDate(), a.getActionType(), a.getValue()))
                .toList();
        return new Series(stock.getSymbol(), bars, actions);
    }
}
