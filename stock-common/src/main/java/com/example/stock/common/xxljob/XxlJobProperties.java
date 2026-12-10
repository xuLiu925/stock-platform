package com.example.stock.common.xxljob;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "xxl.job")
public record XxlJobProperties(boolean enabled,
                               String adminAddresses,
                               String accessToken,
                               String appname,
                               String address,
                               int port,
                               String logPath,
                               int logRetentionDays) {
}
