package com.example.stock.market.service;

import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.common.MarketClock;
import com.example.stock.common.PageResult;
import com.example.stock.market.entity.DailyRow;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.mapper.StockDailyMapper;
import com.example.stock.market.web.DailyBarVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DailyQueryService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final StockService stockService;
    private final StockDailyMapper dailyMapper;
    private final Clock clock;

    /**
     * 查询日线，按日期倒序分页。默认区间：最近一年。
     */
    public PageResult<DailyBarVO> queryDaily(String symbol, LocalDate start, LocalDate end, int page, int size) {
        Stock stock = stockService.getBySymbol(symbol);
        LocalDate e = end != null ? end : MarketClock.todayInNewYork(clock);
        LocalDate s = start != null ? start : e.minusYears(1);
        if (s.isAfter(e)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "start 不能晚于 end");
        }

        long total = dailyMapper.countRange(stock.getId(), s, e);
        long offset = (long) (page - 1) * size;
        List<DailyBarVO> records = offset >= total
                ? List.of()
                : dailyMapper.selectRange(stock.getId(), s, e, offset, size).stream().map(this::toVO).toList();
        return new PageResult<>(total, page, size, records);
    }

    private DailyBarVO toVO(DailyRow r) {
        return new DailyBarVO(r.getTradeDate(), r.getOpenPrice(), r.getHighPrice(), r.getLowPrice(),
                r.getClosePrice(), r.getVolume(), changePct(r), r.getSource());
    }

    /** 涨跌幅（%）。拆股当天前收盘价按拆股比例换算，否则会出现假的暴跌 */
    static BigDecimal changePct(DailyRow r) {
        BigDecimal prev = r.getPrevClose();
        if (prev == null || prev.signum() == 0) {
            return null;
        }
        if (r.getSplitRatio() != null && r.getSplitRatio().signum() > 0) {
            prev = prev.divide(r.getSplitRatio(), 8, RoundingMode.HALF_UP);
        }
        return r.getClosePrice().subtract(prev)
                .multiply(HUNDRED)
                .divide(prev, 2, RoundingMode.HALF_UP);
    }
}
