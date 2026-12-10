package com.example.stock.common.tracing;

import io.micrometer.context.ContextRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.contextpropagation.ObservationAwareSpanThreadLocalAccessor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 让线程池的上下文快照也带上“直接用 Tracer 打开的 span”。
 * <p>
 * context-propagation 默认只认识 Observation（HTTP 请求、Feign 都是 Observation，能传过去）；
 * RocketMQ 消费钩子里是直接用 Tracer.withSpan 打开的 span，不是 Observation，默认不会被快照带走。
 * 实测现象：回测消费者把多只股票交给线程池，线程池里的 Feign 调用各自成了新链路。
 * 注册 Micrometer Tracing 自带的 ObservationAwareSpanThreadLocalAccessor 后，快照会把当前 span 一起带过去。
 * Spring Boot 3.5 不会自动注册它（Reactor 的 context-propagation 走的是另一套机制）。
 */
@Configuration
@ConditionalOnClass(name = "io.micrometer.tracing.Tracer")
public class SpanContextPropagationConfig {

    /**
     * 不用 @ConditionalOnBean(Tracer.class)：普通配置类先于自动配置处理，那时 Tracer 还没注册，条件永远不成立。
     * 改为所有单例创建完之后再取 Tracer。
     */
    @Bean
    public SmartInitializingSingleton registerSpanThreadLocalAccessor(ObjectProvider<Tracer> tracer) {
        return () -> tracer.ifAvailable(t -> ContextRegistry.getInstance()
                .registerThreadLocalAccessor(new ObservationAwareSpanThreadLocalAccessor(t)));
    }
}
