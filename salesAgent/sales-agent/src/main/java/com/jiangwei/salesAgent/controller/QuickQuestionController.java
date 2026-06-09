package com.jiangwei.salesAgent.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.salesAgent.security.UserContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 根据当前登录用户的角色，返回专属的快捷提问模板。
 * 前端在进入聊天页时调用此接口，动态渲染角色匹配的快捷按钮和欢迎卡片。
 */
@RestController
@RequestMapping("/agent")
@Slf4j
public class QuickQuestionController {

    // ================================================================
    // 销售专员（SALES_REP）：只能看本人数据
    // ================================================================
    private static final List<Map<String, String>> REP_SIDEBAR = List.of(
            Map.of("icon", "📊", "text", "我的本月销售汇总"),
            Map.of("icon", "📈", "text", "我的近6个月销售趋势"),
            Map.of("icon", "📦", "text", "我最近成交的订单"),
            Map.of("icon", "🏆", "text", "我在大区的业绩排名"),
            Map.of("icon", "⚠️", "text", "我的数据有没有异常"),
            Map.of("icon", "📉", "text", "我的环比增长情况")
    );

    private static final List<Map<String, String>> REP_WELCOME = List.of(
            Map.of("icon", "📊", "text", "我这个月卖了多少"),
            Map.of("icon", "📈", "text", "我的近6个月销售趋势，画折线图"),
            Map.of("icon", "📦", "text", "我最近10笔订单详情"),
            Map.of("icon", "📉", "text", "我的业绩环比上月增长了吗")
    );

    // ================================================================
    // 大区经理（SALES_MANAGER）：看本大区数据
    // ================================================================
    private static final List<Map<String, String>> MANAGER_SIDEBAR = List.of(
            Map.of("icon", "📊", "text", "本大区本月销售汇总"),
            Map.of("icon", "🏆", "text", "本大区Top5销售员"),
            Map.of("icon", "📈", "text", "本大区近6个月趋势"),
            Map.of("icon", "📦", "text", "本大区最畅销产品"),
            Map.of("icon", "⚠️", "text", "本大区数据异常检测"),
            Map.of("icon", "📉", "text", "本大区环比增长分析")
    );

    private static final List<Map<String, String>> MANAGER_WELCOME = List.of(
            Map.of("icon", "📊", "text", "本大区本月销售汇总"),
            Map.of("icon", "🏆", "text", "本大区销售员业绩排名Top5"),
            Map.of("icon", "📈", "text", "本大区近6个月销售趋势，画折线图"),
            Map.of("icon", "⚠️", "text", "本大区最近有没有异常")
    );

    // ================================================================
    // 总监（SALES_DIRECTOR）：看全公司数据
    // ================================================================
    private static final List<Map<String, String>> DIRECTOR_SIDEBAR = List.of(
            Map.of("icon", "📊", "text", "全公司本月销售汇总"),
            Map.of("icon", "🗺️", "text", "各大区销售排名"),
            Map.of("icon", "🏆", "text", "全公司Top10销售员"),
            Map.of("icon", "📈", "text", "近6个月整体趋势"),
            Map.of("icon", "📦", "text", "最畅销产品Top10"),
            Map.of("icon", "⚠️", "text", "全公司异常检测"),
            Map.of("icon", "📉", "text", "环比增长分析"),
            Map.of("icon", "🔄", "text", "同比增长分析")
    );

    private static final List<Map<String, String>> DIRECTOR_WELCOME = List.of(
            Map.of("icon", "📊", "text", "全公司本月销售汇总"),
            Map.of("icon", "🗺️", "text", "各大区销售排名对比，画柱状图"),
            Map.of("icon", "📈", "text", "近6个月整体销售趋势，画折线图"),
            Map.of("icon", "⚠️", "text", "全公司最近有没有数据异常")
    );

    @GetMapping("/quick-questions")
    public ResponseEntity<Map<String, List<Map<String, String>>>> getQuickQuestions() {
        String role = resolveRole();
        log.debug("快捷提问请求: role={}", role);

        return switch (role) {
            case "SALES_DIRECTOR" -> ResponseEntity.ok(Map.of(
                    "sidebar", DIRECTOR_SIDEBAR,
                    "welcome", DIRECTOR_WELCOME
            ));
            case "SALES_MANAGER" -> ResponseEntity.ok(Map.of(
                    "sidebar", MANAGER_SIDEBAR,
                    "welcome", MANAGER_WELCOME
            ));
            default -> ResponseEntity.ok(Map.of(
                    "sidebar", REP_SIDEBAR,
                    "welcome", REP_WELCOME
            ));
        };
    }

    /**
     * 解析当前用户角色。
     * 优先从 UserContext（拦截器设置）获取，
     * 若为空则从 Sa-Token session 直接读取（兼容 auth.enabled=false 场景）。
     */
    private String resolveRole() {
        // 1. 优先从 ThreadLocal 获取
        UserContext.UserInfo user = UserContext.get();
        if (user != null && user.role() != null) {
            return user.role();
        }

        // 2. Fallback: 从 Sa-Token session 直接读取
        try {
            if (StpUtil.isLogin()) {
                Object role = StpUtil.getSession().get("role");
                if (role instanceof String r && !r.isBlank()) {
                    return r;
                }
            }
        } catch (Exception e) {
            log.debug("Sa-Token session 读取角色失败: {}", e.getMessage());
        }

        // 3. 兜底：默认销售专员
        return "SALES_REP";
    }
}
