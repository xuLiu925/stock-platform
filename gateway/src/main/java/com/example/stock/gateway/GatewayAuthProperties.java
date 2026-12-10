package com.example.stock.gateway;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param jwtSecret HS256 签名密钥，至少 32 字节（256 位）。放 gateway/application-local.yml 或环境变量 GATEWAY_JWT_SECRET，不进 Git
 */
@Validated
@ConfigurationProperties(prefix = "gateway.auth")
public record GatewayAuthProperties(@NotBlank @Size(min = 32) String jwtSecret) {
}
