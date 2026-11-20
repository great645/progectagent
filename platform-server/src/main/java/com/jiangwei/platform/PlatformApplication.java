package com.jiangwei.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 统一后端入口。
 *
 * <p>P1 阶段只保留 Web + Actuator，用于验证单进程、单端口、单配置可启动。
 * 后续阶段按域迁入 auth / knowledge / analysis / conversation。</p>
 */
@SpringBootApplication
public class PlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlatformApplication.class, args);
    }
}
