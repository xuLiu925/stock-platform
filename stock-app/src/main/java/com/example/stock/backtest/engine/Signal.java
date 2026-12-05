package com.example.stock.backtest.engine;

/** 策略在某根 K 线收盘后给出的目标仓位。 */
public enum Signal {
    /** 持有（满仓） */
    LONG,
    /** 空仓 */
    FLAT,
    /** 保持当前仓位不变 */
    HOLD
}
