package com.example.stock.gateway;

import com.example.stock.common.ErrorCode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * 鉴权放在网关，后端服务不再各自处理：
 * <ul>
 *   <li>公开：行情、排行、公告搜索和问答、策略列表，不需要登录；</li>
 *   <li>用户：回测、自选股、价格提醒，需要有效的 JWT（Authorization: Bearer ...），用户 ID 取 token 的 sub；</li>
 *   <li>运维：触发采集、公告同步 / 重建索引 / 暂停消费，需要 token 里 scope 含 admin。</li>
 * </ul>
 * token 用 HS256（网关和签发方共用一个密钥）。这个项目没有用户系统，开发用 scripts/dev_token.py 签发；
 * 真实系统会由登录服务签发，网关用对方公布的公钥（RS256 + JWKS）校验，网关拿不到能签发 token 的密钥。
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    public ReactiveJwtDecoder jwtDecoder(GatewayAuthProperties props) {
        SecretKeySpec key = new SecretKeySpec(props.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        // 默认还会校验 exp / nbf（允许 60 秒时钟误差）
        return NimbusReactiveJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)        // 无 Cookie 会话，token 放请求头，不受 CSRF 影响
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .authorizeExchange(ex -> ex
                        // 运维接口
                        .pathMatchers("/api/collect/**").hasAuthority("SCOPE_admin")
                        .pathMatchers(HttpMethod.POST, "/api/filings/sync", "/api/filings/*/reindex",
                                "/api/filings/reindex-outdated", "/api/filings/resend-stale",
                                "/api/filings/indexer/**", "/api/filings/index/rebuild").hasAuthority("SCOPE_admin")
                        // 用户接口
                        .pathMatchers(HttpMethod.GET, "/api/backtests/strategies").permitAll()
                        .pathMatchers("/api/backtests/**", "/api/backtests", "/api/watchlist/**", "/api/watchlist",
                                "/api/alerts/**", "/api/alerts")
                        .authenticated()
                        .anyExchange().permitAll())
                .oauth2ResourceServer(rs -> rs
                        .jwt(jwt -> {
                        })
                        .authenticationEntryPoint((exchange, e) -> JsonErrors.write(exchange.getResponse(),
                                ErrorCode.UNAUTHORIZED, "未登录或 token 无效"))
                        .accessDeniedHandler((exchange, e) -> JsonErrors.write(exchange.getResponse(),
                                ErrorCode.FORBIDDEN, "没有权限")))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((exchange, e) -> JsonErrors.write(exchange.getResponse(),
                                ErrorCode.UNAUTHORIZED, "需要登录（Authorization: Bearer <token>）"))
                        .accessDeniedHandler((exchange, e) -> JsonErrors.write(exchange.getResponse(),
                                ErrorCode.FORBIDDEN, "没有权限")))
                .build();
    }
}
