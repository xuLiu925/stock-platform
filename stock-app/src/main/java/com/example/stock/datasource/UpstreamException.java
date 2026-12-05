package com.example.stock.datasource;

import lombok.Getter;

@Getter
public class UpstreamException extends RuntimeException {

    /** 超时、5xx、限流等临时错误可以重试；参数错误、代码不存在不重试 */
    private final boolean retryable;
    /** 被上游限流：重试前要等更久，否则会延长封禁 */
    private final boolean rateLimited;

    public UpstreamException(String message, boolean retryable, boolean rateLimited, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
        this.rateLimited = rateLimited;
    }
}
