package com.example.stock.gateway;

import com.example.stock.common.ErrorCode;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 把登录用户传给后端：先删掉客户端自己带的 X-User-Id（否则任何人都能冒充别人），
 * 再用 JWT 的 sub 重新设置。后端服务继续信任这个请求头，前提是它们只能经网关访问（只监听内网 / 本机）。
 * <p>
 * sub 必须是正整数（后端按 long 解析）。没登录的公开接口不带这个头。
 */
@Component
public class UserIdentityFilter implements GlobalFilter, Ordered {

    public static final String USER_HEADER = "X-User-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(JwtAuthenticationToken.class::isInstance)
                .map(a -> ((JwtAuthenticationToken) a).getToken().getSubject())
                .map(java.util.Optional::of)
                .defaultIfEmpty(java.util.Optional.empty())
                .flatMap(sub -> {
                    if (sub.isPresent() && !isPositiveLong(sub.get())) {
                        return JsonErrors.write(exchange.getResponse(), ErrorCode.UNAUTHORIZED, "token 的 sub 不是用户 ID");
                    }
                    ServerWebExchange mutated = exchange.mutate().request(r -> r.headers(h -> {
                        h.remove(USER_HEADER);
                        sub.ifPresent(s -> h.set(USER_HEADER, s));
                    })).build();
                    return chain.filter(mutated);
                });
    }

    static boolean isPositiveLong(String s) {
        try {
            return s != null && Long.parseLong(s) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
