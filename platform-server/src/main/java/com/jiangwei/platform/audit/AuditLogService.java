package com.jiangwei.platform.audit;

import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 全员工操作日志：谁在什么时候对哪个模块做了什么。
 * 记录失败不影响主业务，但审计页必须能看到关键操作。
 */
@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final JdbcTemplate jdbcTemplate;

    public void log(String operation, String resource, Object resourceId, String message) {
        try {
            Object userId = null;
            String username = "system";
            String role = "SYSTEM";
            if (StpUtil.isLogin()) {
                userId = StpUtil.getSession().get("userId");
                Object u = StpUtil.getSession().get("username");
                Object r = StpUtil.getSession().get("role");
                username = u == null ? String.valueOf(StpUtil.getLoginId()) : String.valueOf(u);
                role = r == null ? "UNKNOWN" : String.valueOf(r);
            }
            String detail = "{\"message\":\"" + escape(message) + "\"}";
            jdbcTemplate.update("""
                    INSERT INTO audit.operation_log
                    (user_id, username, role, operation, resource, resource_id, detail, trace_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                    """, userId, username, role, operation, resource,
                    resourceId == null ? null : String.valueOf(resourceId), detail,
                    java.util.UUID.randomUUID().toString());
        } catch (Exception ignored) {
            // 审计失败不能阻断业务
        }
    }

    public List<Map<String, Object>> recent(int limit) {
        return jdbcTemplate.queryForList("""
                SELECT id, user_id, username, role, operation, resource, resource_id,
                       detail->>'message' AS message, detail, trace_id, created_at
                FROM audit.operation_log
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """, limit);
    }

    private String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
