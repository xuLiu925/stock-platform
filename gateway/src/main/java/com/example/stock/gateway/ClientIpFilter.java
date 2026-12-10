package com.example.stock.gateway;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

/**
 * 客户端真实 IP 统一放在 X-Real-IP：Sentinel 的“问答按 IP 限流”和访问日志都读这个头。
 * <ul>
 *   <li>经 Nginx 访问：Nginx 用 $remote_addr <b>覆盖</b>这个头（客户端自己带的会被丢掉），网关直接用；</li>
 *   <li>直接访问网关（本地开发）：没有这个头，用 TCP 对端地址补上。</li>
 * </ul>
 * 能信任这个头的前提是网关只能被 Nginx 和本机访问（只监听 127.0.0.1）。
 * 不用 Spring 的 forward-headers-strategy 的原因见 application.yml。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ClientIpFilter implements WebFilter {

    public static final String HEADER = "X-Real-IP";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        if (StringUtils.hasText(req.getHeaders().getFirst(HEADER))) {
            return chain.filter(exchange);
        }
        InetSocketAddress remote = req.getRemoteAddress();
        String ip = remote == null ? "unknown" : remote.getHostString();
        return chain.filter(exchange.mutate().request(r -> r.headers(h -> h.set(HEADER, ip))).build());
    }
}
