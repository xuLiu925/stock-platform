package com.example.stock.common.xxljob;

import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * XXL-JOB 执行器：启动后在本机 port 端口起一个内嵌 HTTP 服务，并定时向调度中心注册 address。
 * 调度中心到点后调用这个地址触发 @XxlJob 方法。
 * <p>
 * 放在 stock-common 里给各服务共用：每个服务是一个独立的执行器（appname、端口不同，见各自的 xxl.job 配置）。
 * xxl-job-core 在本模块是 optional，服务自己引入了才生效（ConditionalOnClass 按类名判断，不会触发类加载）。
 */
@Slf4j
@Configuration
@ConditionalOnClass(name = "com.xxl.job.core.executor.impl.XxlJobSpringExecutor")
@ConditionalOnProperty(prefix = "xxl.job", name = "enabled", havingValue = "true")
public class XxlJobConfig {

    @Bean
    public XxlJobSpringExecutor xxlJobExecutor(XxlJobProperties p) {
        XxlJobSpringExecutor executor = new XxlJobSpringExecutor();
        executor.setAdminAddresses(p.adminAddresses());
        executor.setAccessToken(p.accessToken());
        executor.setAppname(p.appname());
        executor.setAddress(p.address());
        executor.setPort(p.port());
        executor.setLogPath(p.logPath());
        executor.setLogRetentionDays(p.logRetentionDays());
        // 关闭 GLUE：GLUE 允许在调度中心网页上写代码交给执行器运行，等于远程代码执行，本项目用不到
        executor.setGlueEnabled(false);
        log.info("xxl-job executor: appname={}, register address={}, admin={}",
                p.appname(), p.address(), p.adminAddresses());
        return executor;
    }
}
