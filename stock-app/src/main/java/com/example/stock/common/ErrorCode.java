package com.example.stock.common;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    BAD_REQUEST(40000, HttpStatus.BAD_REQUEST),
    STOCK_NOT_FOUND(40400, HttpStatus.NOT_FOUND),
    BATCH_NOT_FOUND(40401, HttpStatus.NOT_FOUND),
    BACKTEST_NOT_FOUND(40402, HttpStatus.NOT_FOUND),
    COLLECT_RUNNING(40900, HttpStatus.CONFLICT),
    WATCHLIST_FULL(40901, HttpStatus.CONFLICT),
    INTERNAL_ERROR(50000, HttpStatus.INTERNAL_SERVER_ERROR),
    SERVICE_UNAVAILABLE(50300, HttpStatus.SERVICE_UNAVAILABLE);

    private final int code;
    private final HttpStatus httpStatus;

    ErrorCode(int code, HttpStatus httpStatus) {
        this.code = code;
        this.httpStatus = httpStatus;
    }
}
