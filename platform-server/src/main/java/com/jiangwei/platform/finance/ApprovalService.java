package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 统一审批：复用 V7 biz_approval。
 * 工资调整走“财务 → 管理层”两级；其他审批按步骤配置处理。
 *
 * P0 修复：
 * - 校验 biz_approval.status=PENDING 与当前步骤状态，CAS 更新并检查影响行数（409）；
 * - 驳回为终态；决策只接受 APPROVED/REJECTED；
 * - 步骤 approver_id 非空时按具体员工 user_id 校验，否则按角色兜底；
 * - 无步骤行仅 ADMIN 可兜底且审计留痕；
 * - 保留 PAYROLL_ADJ 的 legacy 回写回调。
 */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private static final Set<String> DECISIONS = Set.of("APPROVED", "REJECTED");

    private final JdbcTemplate jdbcTemplate;
    private final FinanceService financeService;
    private final AuditLogService auditLogService;

    public List<Map<String, Object>> pending() {
        return queryPending();
    }

    public List<Map<String, Object>> pending(long actorUserId, String actorRole) {
        List<Map<String, Object>> rows = queryPending();
        String role = actorRole == null ? "" : actorRole;
        if ("ADMIN".equals(role)) {
            return rows;
        }
        Long actorEmployeeId = employeeIdByUserId(actorUserId);
        List<Map<String, Object>> visible = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object approverId = row.get("current_approver_id");
            if (approverId != null) {
                if (actorEmployeeId != null && ((Number) approverId).longValue() == actorEmployeeId) {
                    visible.add(row);
                }
            } else if (stepRoleMatches(row.get("current_step_role") == null ? null
                    : String.valueOf(row.get("current_step_role")), role)) {
                visible.add(row);
            }
        }
        return visible;
    }

    private List<Map<String, Object>> queryPending() {
        return jdbcTemplate.queryForList("""
                SELECT b.id, b.approval_no, b.type, b.title, b.applicant, b.department_code,
                       b.amount, b.status, b.priority, b.submitted_at, b.biz_type, b.biz_id,
                       b.current_step, b.total_steps,
                       (SELECT s.step_role FROM public.biz_approval_step s
                        WHERE s.approval_id = b.id AND s.step_no = b.current_step ORDER BY s.id LIMIT 1) AS current_step_role,
                       (SELECT s.approver_id FROM public.biz_approval_step s
                        WHERE s.approval_id = b.id AND s.step_no = b.current_step ORDER BY s.id LIMIT 1) AS current_approver_id,
                       (SELECT s.approver FROM public.biz_approval_step s
                        WHERE s.approval_id = b.id AND s.step_no = b.current_step ORDER BY s.id LIMIT 1) AS current_approver
                FROM public.biz_approval b
                WHERE b.status = 'PENDING'
                ORDER BY b.priority DESC, b.submitted_at
                """);
    }

    /** 兼容旧调用：从 Sa-Token 会话读取当前用户。 */
    @Transactional
    public Map<String, Object> act(long id, String decision, String comment, String actorRole) {
        long actorUserId = 0L;
        try {
            if (StpUtil.isLogin()) {
                actorUserId = StpUtil.getLoginIdAsLong();
            }
        } catch (Exception ignored) {
            // 非 Web 上下文按匿名处理，由后续审批人校验拒绝
        }
        return act(id, decision, comment, actorUserId, actorRole);
    }

    @Transactional
    public Map<String, Object> act(long id, String decision, String comment,
                                   long actorUserId, String actorRole) {
        String normalizedDecision = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        if (!DECISIONS.contains(normalizedDecision)) {
            throw bad("审批决定只能是 APPROVED 或 REJECTED");
        }
        String safeComment = comment == null ? "" : comment.trim();
        if (safeComment.length() > 300) {
            throw bad("审批意见不能超过 300 个字");
        }
        String role = actorRole == null ? "" : actorRole;
        boolean admin = "ADMIN".equals(role);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM public.biz_approval WHERE id = ? FOR UPDATE", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "审批单不存在");
        }
        Map<String, Object> row = rows.get(0);
        String currentStatus = String.valueOf(row.get("status"));
        if (!"PENDING".equals(currentStatus)) {
            throw conflict("审批单已处理，当前状态：" + currentStatus);
        }
        String bizType = row.get("biz_type") == null ? "" : String.valueOf(row.get("biz_type"));
        String approvalType = row.get("type") == null ? "" : String.valueOf(row.get("type"));
        if ("OA".equalsIgnoreCase(bizType) || "OA_REQUEST".equalsIgnoreCase(bizType)
                || "OA".equalsIgnoreCase(approvalType) || "OA_REQUEST".equalsIgnoreCase(approvalType)) {
            throw conflict("OA申请应通过 OA 审批接口按节点审批，避免重复审批");
        }
        int currentStep = row.get("current_step") == null ? 1 : ((Number) row.get("current_step")).intValue();
        int totalSteps = row.get("total_steps") == null ? 1 : ((Number) row.get("total_steps")).intValue();

        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT * FROM public.biz_approval_step
                WHERE approval_id = ? AND step_no = ?
                ORDER BY id LIMIT 1
                """, id, currentStep);
        if (steps.isEmpty()) {
            if (!admin) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "审批单缺少步骤行，仅管理员可兜底处理");
            }
            return adminFallback(row, id, normalizedDecision, safeComment, currentStep, totalSteps, actorUserId);
        }
        Map<String, Object> step = steps.get(0);
        if (!"PENDING".equals(String.valueOf(step.get("status")))) {
            throw conflict("当前审批步骤已处理");
        }
        String stepRole = step.get("step_role") == null ? null : String.valueOf(step.get("step_role"));
        Long actorEmployeeId = employeeIdByUserId(actorUserId);
        boolean adminOverride = false;
        Object stepApproverId = step.get("approver_id");
        if (stepApproverId != null) {
            long expected = ((Number) stepApproverId).longValue();
            if (actorEmployeeId == null || actorEmployeeId != expected) {
                if (!admin) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "当前节点指定审批人不是您");
                }
                adminOverride = true;
            }
        } else if (!stepRoleMatches(stepRole, role)) {
            if (!admin) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "当前节点需要 " + stepRole + " 角色审批");
            }
            adminOverride = true;
        }

        boolean rejected = "REJECTED".equals(normalizedDecision);
        String actorName = actorName(actorUserId);
        int stepUpdated = jdbcTemplate.update("""
                UPDATE public.biz_approval_step
                SET status = ?, comment = ?, decided_at = now(),
                    approver_id = COALESCE(approver_id, ?),
                    approver = COALESCE(approver, ?)
                WHERE approval_id = ? AND step_no = ? AND status = 'PENDING'
                """, rejected ? "REJECTED" : "APPROVED", safeComment, actorEmployeeId, actorName,
                id, currentStep);
        if (stepUpdated != 1) {
            throw conflict("当前审批步骤已被处理，请刷新后重试");
        }

        String resultStatus;
        String nextStepRole = null;
        if (rejected) {
            int updated = jdbcTemplate.update("""
                    UPDATE public.biz_approval SET status = 'REJECTED'
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, id, currentStep);
            if (updated != 1) {
                throw conflict("审批单状态已变化，请刷新后重试");
            }
            resultStatus = "REJECTED";
        } else if (currentStep < totalSteps) {
            int updated = jdbcTemplate.update("""
                    UPDATE public.biz_approval SET current_step = current_step + 1
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, id, currentStep);
            if (updated != 1) {
                throw conflict("审批单状态已变化，请刷新后重试");
            }
            resultStatus = "PENDING";
            List<Map<String, Object>> next = jdbcTemplate.queryForList("""
                    SELECT step_role, approver_id FROM public.biz_approval_step
                    WHERE approval_id = ? AND step_no = ?
                    """, id, currentStep + 1);
            nextStepRole = next.isEmpty() || next.get(0).get("step_role") == null
                    ? null : String.valueOf(next.get(0).get("step_role"));
        } else {
            int updated = jdbcTemplate.update("""
                    UPDATE public.biz_approval SET status = 'APPROVED'
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, id, currentStep);
            if (updated != 1) {
                throw conflict("审批单状态已变化，请刷新后重试");
            }
            resultStatus = "APPROVED";
            invokeLegacyCallback(row);
        }

        String actionDescription = "审批 " + row.get("approval_no") + "：" + normalizedDecision
                + (adminOverride ? "（管理员兜底）" : "") + "，意见：" + safeComment;
        auditLogService.log("APPROVAL_ACTION", "biz_approval", id, actionDescription);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("approvalNo", row.get("approval_no"));
        result.put("status", resultStatus);
        result.put("decision", normalizedDecision);
        result.put("comment", safeComment);
        result.put("currentStep", "PENDING".equals(resultStatus) ? currentStep + 1 : currentStep);
        result.put("totalSteps", totalSteps);
        result.put("nextStepRole", nextStepRole);
        result.put("fallback", adminOverride);
        return result;
    }

    private Map<String, Object> adminFallback(Map<String, Object> row, long id, String decision,
                                              String comment, int currentStep, int totalSteps,
                                              long actorUserId) {
        String resultStatus;
        if ("REJECTED".equals(decision)) {
            int updated = jdbcTemplate.update("""
                    UPDATE public.biz_approval SET status = 'REJECTED'
                    WHERE id = ? AND status = 'PENDING'
                    """, id);
            if (updated != 1) {
                throw conflict("审批单状态已变化，请刷新后重试");
            }
            resultStatus = "REJECTED";
        } else {
            int updated = jdbcTemplate.update("""
                    UPDATE public.biz_approval SET status = 'APPROVED'
                    WHERE id = ? AND status = 'PENDING'
                    """, id);
            if (updated != 1) {
                throw conflict("审批单状态已变化，请刷新后重试");
            }
            resultStatus = "APPROVED";
            invokeLegacyCallback(row);
        }
        auditLogService.log("APPROVAL_ACTION", "biz_approval", id,
                "管理员兜底（无步骤行）审批 " + row.get("approval_no") + "：" + decision + "，意见：" + comment);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("approvalNo", row.get("approval_no"));
        result.put("status", resultStatus);
        result.put("decision", decision);
        result.put("comment", comment);
        result.put("currentStep", resultStatus.equals("PENDING") ? currentStep + 1 : currentStep);
        result.put("totalSteps", totalSteps);
        result.put("nextStepRole", null);
        result.put("fallback", true);
        return result;
    }

    private void invokeLegacyCallback(Map<String, Object> row) {
        Object bizId = row.get("biz_id");
        if ("PAYROLL_ADJ".equals(String.valueOf(row.get("biz_type"))) && bizId != null) {
            financeService.approvePayroll(((Number) bizId).longValue());
        }
    }

    private boolean stepRoleMatches(String stepRole, String actorRole) {
        if (stepRole == null || actorRole == null) {
            return false;
        }
        if (stepRole.equals(actorRole)) {
            return true;
        }
        if ("DEPT".equals(stepRole)) {
            return "DEPT_MANAGER".equals(actorRole) || "SALES_MANAGER".equals(actorRole);
        }
        if ("MANAGEMENT".equals(stepRole)) {
            return "MANAGEMENT".equals(actorRole);
        }
        return false;
    }

    private Long employeeIdByUserId(long userId) {
        if (userId <= 0) {
            return null;
        }
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM org.employee WHERE user_id = ? ORDER BY id LIMIT 1", Long.class, userId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private String actorName(long userId) {
        if (userId <= 0) {
            return null;
        }
        List<String> names = jdbcTemplate.queryForList(
                "SELECT COALESCE(display_name, username) FROM public.sys_user WHERE id = ?",
                String.class, userId);
        return names.isEmpty() ? null : names.get(0);
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
