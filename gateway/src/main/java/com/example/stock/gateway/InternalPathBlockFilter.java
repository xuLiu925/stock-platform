package com.example.stock.gateway;

import com.example.stock.common.ErrorCode;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 服务之间调用的内部接口（/internal/**）不对外。路由里本来就没有 /internal，这里再显式拦一次：
 * 以后有人加了一条宽泛的路由（比如 /** 转发到行情服务），内部接口也不会被意外暴露。
 * 放在 WebFilter 最前面（比鉴权还早），返回 404 而不是 403，不暴露“这个路径存在”。
 * 路径先做规范化，防止 //internal、/INTERNAL、/api/../internal 这类写法绕过。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InternalPathBlockFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (isInternal(exchange.getRequest().getURI().getRawPath())) {
            return JsonErrors.write(exchange.getResponse(), ErrorCode.API_NOT_FOUND, "接口不存在");
        }
        return chain.filter(exchange);
    }

    /** 规范化后任何一段路径是 internal 就拦下（比只看前缀更保守，本项目的公开接口没有叫 internal 的段） */
    static boolean isInternal(String rawPath) {
        if (rawPath == null) {
            return false;
        }
        String p = URLDecoder.decode(rawPath.replace("+", "%2B"), StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT).replace('\\', '/');
        p = StringUtils.cleanPath(p.replaceAll("/+", "/"));
        for (String seg : p.split("/")) {
            if (seg.equals("internal")) {
                return true;
            }
        }
        return false;
    }
}
