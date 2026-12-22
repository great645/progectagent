package com.jiangwei.platform.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 全员工操作日志：谁在什么时候对哪个模块做了什么。
 *
 * <p>审计可靠性策略（D7）：
 * <ul>
 *   <li>{@link #logStrict}：高敏写操作与业务同事务，写审计失败直接回滚业务；</li>
 *   <li>{@link #log} / {@link #logAs}：读/登录等允许不阻断主流程，但入库失败会写错误日志并
 *       持久化到本地兜底日志文件，绝不静默丢失。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuditLogService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    @Value("${audit.fallback-dir:}")
    private String fallbackDir;

    private static final Object FALLBACK_LOCK = new Object();

    public record Actor(Object userId, String username, String role) {
    }

    /**
     * 兼容旧调用：message 写入 detail.message，非高敏场景，失败不阻断但落兜底日志。
     */
    public void log(String operation, String resource, Object resourceId, String message) {
        log(operation, resource, resourceId, messageDetail(message));
    }

    public void log(String operation, String resource, Object resourceId, Map<String, Object> detail) {
        writeSafely(currentActor(), operation, resource, resourceId, detail);
    }

    /**
     * 显式指定操作人（登录失败、异步线程等无法从 Sa-Token 读取会话的场景）。
     */
    public void logAs(Object userId, String username, String role,
                      String operation, String resource, Object resourceId, String message) {
        logAs(userId, username, role, operation, resource, resourceId, messageDetail(message));
    }

    public void logAs(Object userId, String username, String role,
                      String operation, String resource, Object resourceId, Map<String, Object> detail) {
        writeSafely(new Actor(userId, username, role), operation, resource, resourceId, detail);
    }

    /**
     * 仅按 userId 记录（用于异步线程/会话服务等已知用户但可能无 Sa-Token 上下文的高敏写操作）。
     */
    public void logStrictAs(Long userId, String operation, String resource, Object resourceId,
                            Map<String, Object> detail) {
        Actor actor = actorForUserId(userId);
        insert(actor, operation, resource, resourceId, detail);
    }

    /**
     * 高敏写操作审计：与业务处于同一事务，失败时抛出异常由事务回滚，保证审计不丢失。
     */
    public void logStrict(String operation, String resource, Object resourceId, String message) {
        logStrict(operation, resource, resourceId, messageDetail(message));
    }

    public void logStrict(String operation, String resource, Object resourceId, Map<String, Object> detail) {
        insert(currentActor(), operation, resource, resourceId, detail);
    }

    public void logStrictAs(Object userId, String username, String role,
                            String operation, String resource, Object resourceId, Map<String, Object> detail) {
        insert(new Actor(userId, username, role), operation, resource, resourceId, detail);
    }

    private void writeSafely(Actor actor, String operation, String resource,
                             Object resourceId, Map<String, Object> detail) {
        try {
            insert(actor, operation, resource, resourceId, detail);
        } catch (Exception e) {
            log.error("[Audit] 审计入库失败，转本地兜底日志：operation={}，resource={}，resourceId={}，actor={}",
                    operation, resource, resourceId, actor == null ? null : actor.userId(), e);
            appendFallback(actor, operation, resource, resourceId, detail, e.getMessage());
        }
    }

    private void insert(Actor actor, String operation, String resource,
                        Object resourceId, Map<String, Object> detail) {
        String detailJson = toJson(detail);
        String traceId = currentTraceId();
        Actor effective = actor == null ? new Actor(null, "system", "SYSTEM") : actor;
        jdbcTemplate.update("""
                INSERT INTO audit.operation_log
                (user_id, username, role, operation, resource, resource_id, detail, trace_id)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                """, effective.userId(), effective.username(), effective.role(), operation, resource,
                resourceId == null ? null : String.valueOf(resourceId), detailJson, traceId);
    }

    public void masterChange(String operation, String resource, long id, Map<String,Object> oldRow,
                             Map<String,Object> newRow, Object reason) {
        var before = new LinkedHashMap<String,Object>();
        var after = new LinkedHashMap<String,Object>();
        for (String key : List.of("code","sku_code","name","type","region","status","credit_limit","payment_terms_days",
                "credit_hold","party_id","partner_role","terminal_type","province_code","rating","category","unit_price","cost","generic_name","dosage_form",
                "specification","unit","manufacturer","shelf_life_months","storage_condition","therapeutic_area",
                "gmp_certified","contact","phone","credit_hold_reason")) {
            if (java.util.Objects.equals(oldRow.get(key),newRow.get(key))) continue;
            boolean masked = List.of("contact","phone","credit_hold_reason").contains(key);
            before.put(key, masked ? "已隐藏" : oldRow.get(key));
            after.put(key, masked ? "已隐藏" : newRow.get(key));
        }
        if (after.isEmpty()) return;
        String why = reason == null ? "" : reason.toString().trim();
        logStrict(operation, resource, id, Map.of("code",String.valueOf(newRow.getOrDefault("code",newRow.get("sku_code"))),
                "before", before, "after", after, "reason", why.isEmpty() ? "未提供" : why));
    }

    public List<Map<String, Object>> recent(int limit) {
        return recent(limit, "");
    }

    public List<Map<String, Object>> recent(int limit, String businessKey) {
        int safeLimit = Math.min(Math.max(limit, 1), 500);
        return jdbcTemplate.queryForList("""
                SELECT id, user_id, username, role, operation, resource, resource_id,
                       detail->>'message' AS message, detail::text AS detail, trace_id, created_at
                FROM audit.operation_log
                WHERE ?='' OR strpos(lower(detail::text),lower(?))>0 OR resource_id=?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """, businessKey,businessKey,businessKey,safeLimit);
    }

    private Actor currentActor() {
        try {
            if (StpUtil.isLogin()) {
                Object userId = StpUtil.getSession().get("userId");
                Object u = StpUtil.getSession().get("username");
                Object r = StpUtil.getSession().get("role");
                String username = u == null ? String.valueOf(StpUtil.getLoginId()) : String.valueOf(u);
                String role = r == null ? "UNKNOWN" : String.valueOf(r);
                return new Actor(userId, username, role);
            }
        } catch (Exception e) {
            log.debug("[Audit] 当前线程无 Sa-Token 上下文，使用 system actor：{}", e.getMessage());
        }
        return new Actor(null, "system", "SYSTEM");
    }

    private Actor actorForUserId(Long userId) {
        if (userId == null) {
            return currentActor();
        }
        try {
            if (StpUtil.isLogin()) {
                Object sessionUserId = StpUtil.getSession().get("userId");
                if (sessionUserId instanceof Number n && n.longValue() == userId) {
                    Object u = StpUtil.getSession().get("username");
                    Object r = StpUtil.getSession().get("role");
                    return new Actor(userId, u == null ? String.valueOf(userId) : String.valueOf(u),
                            r == null ? "UNKNOWN" : String.valueOf(r));
                }
            }
        } catch (Exception ignored) {
            // 异步线程无会话上下文是正常情况
        }
        return new Actor(userId, "user:" + userId, "UNKNOWN");
    }

    private Map<String, Object> messageDetail(String message) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", message == null ? "" : message);
        return detail;
    }

    private String toJson(Map<String, Object> detail) {
        Map<String, Object> safe = detail == null ? new LinkedHashMap<>() : new LinkedHashMap<>(detail);
        try {
            return objectMapper.writeValueAsString(safe);
        } catch (Exception e) {
            // detail 中出现不可序列化对象时降级为字符串，仍保证生成合法 JSON
            Map<String, Object> fallback = new LinkedHashMap<>();
            safe.forEach((k, v) -> fallback.put(k, v == null ? null : String.valueOf(v)));
            try {
                return objectMapper.writeValueAsString(fallback);
            } catch (Exception ex) {
                throw new IllegalStateException("审计 detail JSON 序列化失败", ex);
            }
        }
    }

    private String currentTraceId() {
        String traceId = MDC.get("traceId");
        return (traceId == null || traceId.isBlank()) ? UUID.randomUUID().toString() : traceId;
    }

    private void appendFallback(Actor actor, String operation, String resource,
                                Object resourceId, Map<String, Object> detail, String error) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("time", LocalDateTime.now().toString());
        line.put("userId", actor == null ? null : actor.userId());
        line.put("username", actor == null ? "system" : actor.username());
        line.put("role", actor == null ? "SYSTEM" : actor.role());
        line.put("operation", operation);
        line.put("resource", resource);
        line.put("resourceId", resourceId == null ? null : String.valueOf(resourceId));
        line.put("detail", detail);
        line.put("traceId", currentTraceId());
        line.put("error", error);
        try {
            String json = objectMapper.writeValueAsString(line);
            Path dir = Path.of(fallbackDir == null || fallbackDir.isBlank()
                    ? System.getProperty("java.io.tmpdir") : fallbackDir);
            Files.createDirectories(dir);
            Path file = dir.resolve("jiangwei-audit-fallback.jsonl");
            synchronized (FALLBACK_LOCK) {
                Files.writeString(file, json + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException fallbackError) {
            // 兜底文件也失败时至少输出完整日志，便于从日志恢复
            log.error("[Audit] 兜底日志写入失败，审计事件：{}", line, fallbackError);
        } catch (Exception fallbackError) {
            log.error("[Audit] 兜底日志序列化失败，审计事件：{}", line, fallbackError);
        }
    }
}
