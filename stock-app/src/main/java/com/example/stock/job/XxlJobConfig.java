package com.example.stock.job;

import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * XXL-JOB 执行器：启动后在本机 port 端口起一个内嵌 HTTP 服务，并定时向调度中心注册 address。
 * 调度中心到点后调用这个地址触发 @XxlJob 方法。
 */
@Slf4j
@Configuration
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
