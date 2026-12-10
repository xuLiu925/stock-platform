package com.example.stock.common;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    BAD_REQUEST(40000, HttpStatus.BAD_REQUEST),
    UNAUTHORIZED(40100, HttpStatus.UNAUTHORIZED),
    FORBIDDEN(40300, HttpStatus.FORBIDDEN),
    STOCK_NOT_FOUND(40400, HttpStatus.NOT_FOUND),
    BATCH_NOT_FOUND(40401, HttpStatus.NOT_FOUND),
    BACKTEST_NOT_FOUND(40402, HttpStatus.NOT_FOUND),
    FILING_NOT_FOUND(40403, HttpStatus.NOT_FOUND),
    API_NOT_FOUND(40404, HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(40500, HttpStatus.METHOD_NOT_ALLOWED),
    COLLECT_RUNNING(40900, HttpStatus.CONFLICT),
    WATCHLIST_FULL(40901, HttpStatus.CONFLICT),
    FILING_SYNC_RUNNING(40902, HttpStatus.CONFLICT),
    INDEXING_IN_PROGRESS(40903, HttpStatus.CONFLICT),
    TOO_MANY_REQUESTS(42900, HttpStatus.TOO_MANY_REQUESTS),
    INTERNAL_ERROR(50000, HttpStatus.INTERNAL_SERVER_ERROR),
    SERVICE_UNAVAILABLE(50300, HttpStatus.SERVICE_UNAVAILABLE);

    private final int code;
    private final HttpStatus httpStatus;

    ErrorCode(int code, HttpStatus httpStatus) {
        this.code = code;
        this.httpStatus = httpStatus;
    }
}
