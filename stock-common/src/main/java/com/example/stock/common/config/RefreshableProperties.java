package com.example.stock.common.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.context.properties.bind.validation.ValidationBindHandler;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.validation.FieldError;
import org.springframework.validation.Validator;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 能在运行时刷新的配置：配置中心推送变化后，把 prefix 下的配置绑定成一个新的不可变对象（record），
 * 校验通过才整体替换；校验不通过就记错误日志、继续用旧值。
 * <p>
 * 为什么不直接用 Spring Cloud 的 @ConfigurationProperties 自动刷新（ConfigurationPropertiesRebinder）：
 * <ul>
 *   <li>它靠 setter 在原对象上重新绑定，record（构造器绑定）刷新不了，而且不报错；</li>
 *   <li>实测发现校验拦不住非法值：先 setter 赋值、再校验，校验失败时非法值已经写进去了
 *       （在 Nacos 把每次最多回测的股票数改成 0，日志报校验错误，但接口已经开始返回“一次最多回测 0 只股票”）；</li>
 *   <li>多个字段逐个赋值，业务线程可能读到“一半新一半旧”的组合。</li>
 * </ul>
 * 这里每次都绑定出一个完整的新对象，用 volatile 引用一次性替换，读的一方拿到的要么全是旧值、要么全是新值。
 * 启动时绑定或校验失败直接抛异常（启动失败，比带着错误配置跑起来好）。
 * <p>
 * 用法：在配置类里声明 Bean，业务代码每次用的时候调 {@link #get()}（不要存成字段，否则刷新后还是旧对象）。
 */
@Slf4j
public class RefreshableProperties<T> implements Supplier<T>, ApplicationListener<EnvironmentChangeEvent> {

    private final Environment environment;
    private final Validator validator;
    private final String prefix;
    private final Class<T> type;
    private volatile T current;

    /**
     * @param validator 传 jakarta 的 Validator（Spring Boot 只有一个这种 Bean；Spring 自己的 Validator 类型的 Bean 在 Web 服务里有两个）
     */
    public RefreshableProperties(Environment environment, jakarta.validation.Validator validator, String prefix,
                                 Class<T> type) {
        this.environment = environment;
        this.validator = new SpringValidatorAdapter(validator);
        this.prefix = prefix;
        this.type = type;
        this.current = bind();
        log.info("runtime config {} = {}", prefix, current);
    }

    @Override
    public T get() {
        return current;
    }

    @Override
    public void onApplicationEvent(EnvironmentChangeEvent event) {
        if (!affects(event.getKeys())) {
            return;
        }
        T old = current;
        try {
            T fresh = bind();
            current = fresh;
            log.info("runtime config {} refreshed: {} -> {}", prefix, old, fresh);
        } catch (RuntimeException e) {
            // 校验不通过（或类型不对，比如数字写成了字母）：保留旧值。配置中心里的错误值要人去改回来
            log.error("runtime config {} rejected, keep {}: {}", prefix, old, rootMessage(e));
        }
    }

    private boolean affects(Set<String> keys) {
        return keys.stream().anyMatch(k -> k.equals(prefix) || k.startsWith(prefix + "."));
    }

    private T bind() {
        BindHandler handler = new ValidationBindHandler(validator);
        return Binder.get(environment).bindOrCreate(prefix, Bindable.of(type), handler);
    }

    private static String rootMessage(Throwable e) {
        // 校验失败时列出具体字段，例如 stock.backtest.max-symbols=0: 必须是正数
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof BindValidationException v) {
                return v.getValidationErrors().getAllErrors().stream()
                        .map(err -> err instanceof FieldError f
                                ? v.getValidationErrors().getName() + "." + f.getField() + "=" + f.getRejectedValue()
                                  + ": " + f.getDefaultMessage()
                                : err.getDefaultMessage())
                        .collect(Collectors.joining("; "));
            }
        }
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}
