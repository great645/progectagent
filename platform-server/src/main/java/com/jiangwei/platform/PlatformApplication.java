package com.jiangwei.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 统一后端入口。
 *
 * <p>P2 过渡阶段：同时扫描 {@code com.jiangwei.ragkb} 与
 * {@code com.jiangwei.salesAgent}，先把两个域并入同一进程；
 * 后续阶段再逐步收敛到 {@code com.jiangwei.platform.*}。</p>
 */
@SpringBootApplication(scanBasePackages = "com.jiangwei")
@EntityScan(basePackages = "com.jiangwei")
@EnableJpaRepositories(basePackages = "com.jiangwei")
@EnableScheduling
public class PlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlatformApplication.class, args);
    }
}
