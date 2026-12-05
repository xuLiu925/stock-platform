package com.example.stock.backtest.engine;

/**
 * 一次回测（一只股票）里的信号生成器。每次回测新建一个实例，所以可以有内部状态，
 * 多只股票并行回测时互不影响。
 */
public interface SignalGenerator {

    /** 指标需要的历史 K 线数量（例如 60 日均线需要 60 根），引擎据此多加载回测开始前的数据 */
    int warmupBars();

    /** 每根 K 线收盘后调用一次，返回目标仓位。只能看到 series 里已经可见的数据 */
    Signal onBar(PriceSeries series);
}
