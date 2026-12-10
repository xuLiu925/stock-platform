package com.example.stock.common.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.hook.ConsumeMessageContext;
import org.apache.rocketmq.client.hook.ConsumeMessageHook;
import org.apache.rocketmq.client.hook.SendMessageContext;
import org.apache.rocketmq.client.hook.SendMessageHook;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * RocketMQ 的链路传递。rocketmq-spring 没有接入 Micrometer，消息一发出去链路就断了。
 * <p>
 * 做法是用 RocketMQ 客户端自带的钩子，业务代码不用改：
 * <ul>
 *   <li>发送前（SendMessageHook）：以当前 span 为父开一个 PRODUCER span，把 W3C traceparent 写进消息的用户属性；</li>
 *   <li>消费前（ConsumeMessageHook）：从用户属性里取出 traceparent，开一个 CONSUMER span 并放到当前线程
 *       （监听器里的日志、Feign 调用、再发的消息都挂在它下面），消费结束后关闭。</li>
 * </ul>
 * 钩子在应用启动时用 BeanPostProcessor 注册到 RocketMQTemplate 的生产者和每个监听容器的消费者上。
 * 消息被重投时每次消费都是一个新的 CONSUMER span，父节点都是同一个 PRODUCER span，在链路图上能直接看到重试。
 */
@Slf4j
@Configuration
@ConditionalOnClass(name = {"org.apache.rocketmq.spring.core.RocketMQTemplate", "io.micrometer.tracing.Tracer"})
public class RocketMqTracingConfig {

    /** static：BeanPostProcessor 要尽早创建，不能依赖本配置类的实例；Tracer 等用到时再取 */
    @Bean
    public static BeanPostProcessor rocketMqTracingPostProcessor(ObjectProvider<Tracer> tracer,
                                                                 ObjectProvider<Propagator> propagator) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof RocketMQTemplate t && t.getProducer() != null) {
                    t.getProducer().getDefaultMQProducerImpl().registerSendMessageHook(new SendHook(tracer, propagator));
                } else if (bean instanceof DefaultRocketMQListenerContainer c && c.getConsumer() != null) {
                    c.getConsumer().getDefaultMQPushConsumerImpl()
                            .registerConsumeMessageHook(new ConsumeHook(tracer, propagator));
                }
                return bean;
            }
        };
    }

    static final class SendHook implements SendMessageHook {
        private final ObjectProvider<Tracer> tracer;
        private final ObjectProvider<Propagator> propagator;

        SendHook(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
            this.tracer = tracer;
            this.propagator = propagator;
        }

        @Override
        public String hookName() {
            return "micrometer-tracing-send";
        }

        @Override
        public void sendMessageBefore(SendMessageContext ctx) {
            Tracer t = tracer.getIfAvailable();
            Propagator p = propagator.getIfAvailable();
            if (t == null || p == null) {
                return;
            }
            try {
                Message msg = ctx.getMessage();
                // 以当前 span（例如 HTTP 请求、消费中的上一条消息）为父；没有当前 span 时是新链路的根
                Span.Builder builder = t.spanBuilder();
                TraceContext parent = t.currentTraceContext().context();
                if (parent != null) {
                    builder.setParent(parent);
                }
                Span span = builder.name("send " + msg.getTopic()).kind(Span.Kind.PRODUCER)
                        .remoteServiceName("rocketmq").tag("messaging.system", "rocketmq")
                        .tag("messaging.destination", msg.getTopic()).start();
                if (StringUtils.hasText(msg.getKeys())) {
                    span.tag("messaging.key", msg.getKeys());
                }
                // putUserProperty 不接受空值（tracestate 可能是空的），空值跳过
                p.inject(span.context(), msg, (m, k, v) -> {
                    if (StringUtils.hasText(v)) {
                        m.putUserProperty(k, v);
                    }
                });
                ctx.setMqTraceContext(span);
            } catch (RuntimeException e) {
                // 追踪出问题不能影响发消息
                log.debug("rocketmq send tracing skipped: {}", e.toString());
            }
        }

        @Override
        public void sendMessageAfter(SendMessageContext ctx) {
            if (ctx.getMqTraceContext() instanceof Span span) {
                if (ctx.getException() != null) {
                    span.error(ctx.getException());
                } else if (ctx.getSendResult() != null) {
                    span.tag("messaging.message_id", String.valueOf(ctx.getSendResult().getMsgId()));
                    span.tag("send.status", String.valueOf(ctx.getSendResult().getSendStatus()));
                }
                span.end();
            }
        }
    }

    static final class ConsumeHook implements ConsumeMessageHook {
        private final ObjectProvider<Tracer> tracer;
        private final ObjectProvider<Propagator> propagator;

        ConsumeHook(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
            this.tracer = tracer;
            this.propagator = propagator;
        }

        @Override
        public String hookName() {
            return "micrometer-tracing-consume";
        }

        private record InScope(Span span, Tracer.SpanInScope scope) {
        }

        @Override
        public void consumeMessageBefore(ConsumeMessageContext ctx) {
            Tracer t = tracer.getIfAvailable();
            Propagator p = propagator.getIfAvailable();
            if (t == null || p == null || ctx.getMsgList() == null || ctx.getMsgList().isEmpty()) {
                return;
            }
            try {
                MessageExt msg = ctx.getMsgList().get(0);
                Span span = p.extract(msg, (m, k) -> m.getUserProperty(k))
                        .name("receive " + msg.getTopic()).kind(Span.Kind.CONSUMER).remoteServiceName("rocketmq")
                        .tag("messaging.system", "rocketmq").tag("messaging.destination", msg.getTopic())
                        .tag("messaging.consumer_group", String.valueOf(ctx.getConsumerGroup()))
                        .tag("messaging.message_id", msg.getMsgId())
                        .tag("messaging.reconsume_times", String.valueOf(msg.getReconsumeTimes()))
                        .start();
                ctx.setMqTraceContext(new InScope(span, t.withSpan(span)));
            } catch (RuntimeException e) {
                log.debug("rocketmq consume tracing skipped: {}", e.toString());
            }
        }

        @Override
        public void consumeMessageAfter(ConsumeMessageContext ctx) {
            if (ctx.getMqTraceContext() instanceof InScope s) {
                if (!ctx.isSuccess()) {
                    s.span().tag("error", "consume failed: " + ctx.getStatus());
                }
                s.scope().close();
                s.span().end();
            }
        }
    }
}
