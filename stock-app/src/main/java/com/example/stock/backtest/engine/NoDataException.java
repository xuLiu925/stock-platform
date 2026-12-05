package com.example.stock.backtest.engine;

/** 输入数据不足以回测。属于“重试也没用”的错误，任务直接失败，不进入消息重试。 */
public class NoDataException extends RuntimeException {

    public NoDataException(String message) {
        super(message);
    }
}
