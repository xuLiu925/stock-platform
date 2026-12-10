package com.example.stock.gateway;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * 请求 ID 和访问日志。请求 ID 透传给后端（X-Request-Id），也写回响应头，出问题时用它把网关和各服务的日志串起来。
 * 客户端带了就沿用（长度受限，防止日志注入），没带就生成。
 */
@Slf4j
@Component
public class RequestLogFilter implements GlobalFilter, Ordered {

    public static final String REQUEST_ID = "X-Request-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(REQUEST_ID);
        String id = StringUtils.hasText(incoming) && incoming.matches("[A-Za-z0-9-]{1,64}")
                ? incoming : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        ServerWebExchange mutated = exchange.mutate().request(r -> r.headers(h -> h.set(REQUEST_ID, id))).build();
        mutated.getResponse().getHeaders().set(REQUEST_ID, id);
        long t0 = System.nanoTime();
        return chain.filter(mutated).doFinally(signal -> {
            Route route = mutated.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
            log.info("{} {} {} {} -> {} {} {}ms", id, mutated.getRequest().getHeaders().getFirst(ClientIpFilter.HEADER),
                    mutated.getRequest().getMethod(), mutated.getRequest().getURI().getRawPath(),
                    route == null ? "-" : route.getId(), mutated.getResponse().getStatusCode(),
                    (System.nanoTime() - t0) / 1_000_000);
        });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
