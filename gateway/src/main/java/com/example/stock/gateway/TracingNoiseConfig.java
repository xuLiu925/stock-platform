package com.example.stock.gateway;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;

/**
 * 网关（WebFlux）不记录 /actuator/** 的链路：健康检查每 15 秒一次，会把真正的请求淹没。
 * Servlet 服务的同类配置在 stock-common（ObservationNoiseConfig），两边的 ServerRequestObservationContext 不是同一个类。
 */
@Configuration
public class TracingNoiseConfig {

    @Bean
    public ObservationPredicate skipActuator() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext c
                && c.getCarrier() != null && c.getCarrier().getPath().value().startsWith("/actuator"));
    }
}
