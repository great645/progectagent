package com.jiangwei.ragkb.security;

import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.filter.SaServletFilter;
import cn.dev33.satoken.router.SaRouter;
import cn.dev33.satoken.stp.StpUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

@Configuration
@Slf4j
public class SecurityConfig {

    @Bean
    public SaServletFilter saServletFilter() {
        return new SaServletFilter()
                .addInclude("/**")
                .addExclude("/actuator/**", "/api/v1/auth/**", "/api/v1/dev/**", "/api/v1/ping", "/error")
                .setAuth(obj -> {
                    // 所有 /api/** 接口都需要登录
                    SaRouter.match("/api/**", () -> StpUtil.checkLogin());
                    // 终端报告等静态资源不得匿名访问（历史 public/reports/** 泄露修复）
                    SaRouter.match("/reports/**", () -> StpUtil.checkLogin());
                })
                .setError(e -> {
                    SaHolder.getResponse().setStatus(HttpStatus.UNAUTHORIZED.value());
                    return "{\"code\":401,\"message\":\"请先登录\"}";
                });
    }
}
