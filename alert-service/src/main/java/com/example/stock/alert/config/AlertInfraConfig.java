package com.example.stock.alert.config;

import com.example.stock.common.config.RefreshableProperties;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class AlertInfraConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** 运行时参数：Nacos 改了之后重新绑定、校验通过才替换（见 RefreshableProperties） */
    @Bean
    public RefreshableProperties<AlertRuntimeProperties> alertRuntime(Environment env, jakarta.validation.Validator validator) {
        return new RefreshableProperties<>(env, validator, "stock.alert", AlertRuntimeProperties.class);
    }
}
