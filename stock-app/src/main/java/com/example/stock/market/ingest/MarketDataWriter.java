package com.example.stock.market.ingest;

import com.example.stock.config.StockProperties;
import com.example.stock.common.mq.MarketDataMessage;
import com.example.stock.market.entity.CorporateAction;
import com.example.stock.market.entity.StockDaily;
import com.example.stock.market.mapper.CorporateActionMapper;
import com.example.stock.market.mapper.StockDailyMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 把采集结果写入数据库（行情服务消费 market-data 消息时调用；拆服务前由采集直接调用）。按 batchSize 分批 upsert，避免单条 SQL 过大（max_allowed_packet）。
 * <p>
 * 没有把整只股票包在一个事务里：每批自动提交。因为写入是幂等的（upsert），中途失败只要重跑即可，
 * 不需要为了"全有或全无"长时间持有大事务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MarketDataWriter {

    private final StockDailyMapper dailyMapper;
    private final CorporateActionMapper actionMapper;
    private final StockProperties props;

    /** @return 实际写入的日线条数（过滤掉明显错误的数据之后） */
    public int saveBars(long stockId, MarketDataMessage data) {
        List<StockDaily> rows = new ArrayList<>(data.bars().size());
        int dropped = 0;
        for (MarketDataMessage.Bar b : data.bars()) {
            if (!isSane(b)) {
                dropped++;
                continue;
            }
            StockDaily d = new StockDaily();
            d.setStockId(stockId);
            d.setTradeDate(b.date());
            d.setOpenPrice(b.open());
            d.setHighPrice(b.high());
            d.setLowPrice(b.low());
            d.setClosePrice(b.close());
            d.setVolume(b.volume());
            d.setSource(data.source());
            rows.add(d);
        }
        if (dropped > 0) {
            log.warn("{}: dropped {} invalid bars from {}", data.symbol(), dropped, data.source());
        }
        int batchSize = props.ingest().batchSize();
        for (int i = 0; i < rows.size(); i += batchSize) {
            dailyMapper.upsertBatch(rows.subList(i, Math.min(i + batchSize, rows.size())));
        }
        return rows.size();
    }

    public int saveActions(long stockId, MarketDataMessage data) {
        if (data.actions().isEmpty()) {
            return 0;
        }
        List<CorporateAction> rows = data.actions().stream().map(a -> {
            CorporateAction ca = new CorporateAction();
            ca.setStockId(stockId);
            ca.setActionDate(a.date());
            ca.setActionType(a.type());
            ca.setValue(a.value());
            ca.setSource(data.source());
            return ca;
        }).toList();
        actionMapper.upsertBatch(rows);
        return rows.size();
    }

    static boolean isSane(MarketDataMessage.Bar b) {
        return b.date() != null && b.close() != null && b.close().signum() > 0
                && b.low() != null && b.high() != null && b.high().compareTo(b.low()) >= 0
                && b.volume() >= 0;
    }
}
