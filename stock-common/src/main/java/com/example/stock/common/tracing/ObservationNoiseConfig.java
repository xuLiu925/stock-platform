package com.example.stock.common.tracing;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * 不记录的观测（链路和指标都不生成）：
 * <ul>
 *   <li>/actuator/**：容器健康检查每 15 秒一次，每个服务一天几千条没有意义的链路，会把真正的请求淹没；</li>
 *   <li>@Scheduled 定时任务：模拟行情每秒一次、规则缓存每 5 秒一次，同理。定时任务里真正值得看的调用
 *       （例如 Feign、发消息）仍会生成自己的链路。</li>
 * </ul>
 * 网关是 WebFlux，用的是另一个 ServerRequestObservationContext，单独配置。
 */
@Configuration
@ConditionalOnClass(name = "org.springframework.http.server.observation.ServerRequestObservationContext")
public class ObservationNoiseConfig {

    @Bean
    public ObservationPredicate skipActuatorAndScheduled() {
        return (name, context) -> {
            if ("tasks.scheduled.execution".equals(name)) {
                return false;
            }
            if (context instanceof ServerRequestObservationContext c && c.getCarrier() != null) {
                return !c.getCarrier().getRequestURI().startsWith("/actuator");
            }
            return true;
        };
    }
}
