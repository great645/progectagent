package com.jiangwei.salesAgent.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.salesAgent.security.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;


@Configuration("salesWebMvcConfig")
@Slf4j
public class WebMvcConfig implements WebMvcConfigurer {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Value("${app.auth.enabled:true}")
    private boolean authEnabled;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (!authEnabled) {
            log.warn(">>> 权限校验已关闭（ ），仅限开发测试使用 <<<");
            // 即使关闭权限校验，也需要从 Sa-Token session 读取用户信息设置 UserContext
            // 否则 Tool 层的角色过滤和快捷提问等功能无法正常工作
            registry.addInterceptor(new HandlerInterceptor() {
                @Override
                public boolean preHandle(HttpServletRequest request,
                                         HttpServletResponse response,
                                         Object handler) {
                    try {
                        if (StpUtil.isLogin()) {
                            Long userId = StpUtil.getLoginIdAsLong();
                            SaSession session = StpUtil.getSession();
                            String username = (String) session.get("username");
                            String role = (String) session.get("role");
                            Long regionId = session.get("regionId") instanceof Number n ? n.longValue() : null;
                            Long repId = session.get("repId") instanceof Number n ? n.longValue() : null;
                            UserContext.set(new UserContext.UserInfo(userId, username, role, regionId, repId));
                        }
                    } catch (Exception e) {
                        log.debug("auth.enabled=false 时读取 Sa-Token session 失败: {}", e.getMessage());
                    }
                    return true;
                }

                @Override
                public void afterCompletion(HttpServletRequest request,
                                            HttpServletResponse response,
                                            Object handler, Exception ex) {
                    UserContext.clear();
                }
            }).addPathPatterns("/**");
            return;
        }

        // 以下是正常的权限拦截器逻辑（auth.enabled=true 时生效）
        registry.addInterceptor(
                        new SaInterceptor(handle -> StpUtil.checkLogin()))
                .addPathPatterns("/**")
                .excludePathPatterns("/auth/login", "/auth/login-by-username", "/auth/register",
                        "/api/v1/auth/**", "/api/v1/dev/**", "/api/v1/ping",
                        "/actuator/**", "/static/**", "/error");

        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request,
                                     HttpServletResponse response,
                                     Object handler) {
                if (StpUtil.isLogin()) {
                    Long userId = StpUtil.getLoginIdAsLong();
                    SaSession session = StpUtil.getSession();
                    String username = (String) session.get("username");
                    String role = (String) session.get("role");
                    Long regionId = session.get("regionId") instanceof Number n ? n.longValue() : null;
                    Long repId = session.get("repId") instanceof Number n ? n.longValue() : null;
                    if (request.getRequestURI().startsWith("/api/v1/") && !request.getRequestURI().startsWith("/api/v1/auth/")) {
                        boolean live=Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS(SELECT FROM public.sys_user u WHERE u.id=? AND u.username=? AND u.role=?
                            AND CASE WHEN u.role LIKE 'SALES_%' THEN u.region_id IS NOT DISTINCT FROM ?::bigint
                                ELSE u.department_id IS NOT DISTINCT FROM ?::text END
                            AND NOT EXISTS(SELECT FROM org.employee e WHERE e.user_id=u.id AND e.status<>'ACTIVE'))
                            """,Boolean.class,userId,username,role,regionId,session.get("departmentId")));
                        if(!live) throw new org.springframework.web.server.ResponseStatusException(
                                org.springframework.http.HttpStatus.FORBIDDEN,"账号或权限已变化，请重新登录并核对授权");
                    }
                    UserContext.set(new UserContext.UserInfo(userId, username, role, regionId, repId));
                    log.debug("用户已认证: userId={}, role={}", userId, role);
                }
                return true;
            }

            @Override
            public void afterCompletion(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Object handler, Exception ex) {
                UserContext.clear();
            }
        }).addPathPatterns("/**");
    }
}
