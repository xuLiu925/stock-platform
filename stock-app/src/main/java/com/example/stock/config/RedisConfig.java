package com.example.stock.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.resource.Delay;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.autoconfigure.data.redis.ClientResourcesBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientOptionsBuilderCustomizer;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Redisson 只用来做分布式锁（看门狗自动续期）。缓存等普通读写用 Spring 的 StringRedisTemplate（Lettuce）。
 * 两者共用 spring.data.redis.* 的连接配置。
 */
@Configuration
public class RedisConfig {

    /**
     * 断线期间直接拒绝命令。Lettuce 默认会把命令排队等重连，每个命令都要等满超时（500ms）才失败；
     * 拒绝后立即抛异常，RedisGuard 马上降级到数据库。（故障演练中发现的问题）
     */
    @Bean
    public LettuceClientOptionsBuilderCustomizer rejectCommandsWhenDisconnected() {
        return builder -> builder.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }

    /**
     * 重连退避：100ms 起指数增长，上限 2 秒。默认上限是 30 秒，Redis 恢复后最长要等 30 秒才能重新连上。
     */
    @Bean
    public ClientResourcesBuilderCustomizer fastReconnect() {
        return builder -> builder.reconnectDelay(
                Delay.exponential(Duration.ofMillis(100), Duration.ofSeconds(2), 2, TimeUnit.MILLISECONDS));
    }

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(RedisProperties redis) {
        Config config = new Config();
        // 懒初始化：Redis 暂时不可用时应用也能启动，第一次用锁时才建立连接
        config.setLazyInitialization(true);
        // 看门狗：不指定租期加锁时，锁默认 30 秒过期，持有期间每 10 秒自动续期；进程挂了锁 30 秒后自动释放
        config.setLockWatchdogTimeout(30_000);
        config.useSingleServer()
                .setAddress("redis://" + redis.getHost() + ":" + redis.getPort())
                .setPassword(StringUtils.hasText(redis.getPassword()) ? redis.getPassword() : null)
                .setConnectTimeout(1000)
                .setTimeout(1000)
                .setRetryAttempts(1)
                .setConnectionMinimumIdleSize(1)
                .setConnectionPoolSize(8);
        return Redisson.create(config);
    }
}
