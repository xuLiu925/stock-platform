package com.example.stock.common.config;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshablePropertiesTest {

    record Demo(@Positive int maxSymbols, Duration delay) {
    }

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final Map<String, Object> props = new HashMap<>(Map.of("demo.max-symbols", "20", "demo.delay", "20s"));
    private final StandardEnvironment env = new StandardEnvironment();

    RefreshablePropertiesTest() {
        env.getPropertySources().addFirst(new MapPropertySource("test", props));
    }

    private RefreshableProperties<Demo> create() {
        return new RefreshableProperties<>(env, validator, "demo", Demo.class);
    }

    private void change(RefreshableProperties<Demo> p, String key, String value) {
        props.put(key, value);
        p.onApplicationEvent(new EnvironmentChangeEvent(Set.of(key)));
    }

    @Test
    void validChangeReplacesWholeObject() {
        RefreshableProperties<Demo> p = create();
        Demo before = p.get();
        change(p, "demo.max-symbols", "2");
        assertThat(p.get()).isEqualTo(new Demo(2, Duration.ofSeconds(20)));
        assertThat(before.maxSymbols()).isEqualTo(20);   // 旧对象不变：正在用它的请求看到的是一致的旧值
    }

    @Test
    void invalidOrUnparsableValueKeepsOldValue() {
        RefreshableProperties<Demo> p = create();
        change(p, "demo.max-symbols", "0");
        assertThat(p.get().maxSymbols()).isEqualTo(20);
        change(p, "demo.max-symbols", "abc");
        assertThat(p.get().maxSymbols()).isEqualTo(20);
    }

    @Test
    void unrelatedKeysAreIgnored() {
        RefreshableProperties<Demo> p = create();
        Demo before = p.get();
        props.put("demo.max-symbols", "3");
        p.onApplicationEvent(new EnvironmentChangeEvent(Set.of("demo2.max-symbols", "logging.level.root")));
        assertThat(p.get()).isSameAs(before);
    }

    @Test
    void invalidValueAtStartupFailsFast() {
        props.put("demo.max-symbols", "-1");
        assertThatThrownBy(this::create).hasMessageContaining("demo");
    }
}
