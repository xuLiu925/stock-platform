package com.example.stock.backtest.engine;

import java.time.LocalDate;

/**
 * 公司行为。date 是除权除息日：这一天开盘前生效。
 *
 * @param value SPLIT 为拆股比例（4 表示 1 拆 4），DIVIDEND 为每股分红（美元）
 */
public record CorpAction(LocalDate date, Type type, double value) {

    public enum Type { SPLIT, DIVIDEND }
}
