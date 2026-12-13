package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import com.jiangwei.platform.audit.AuditLogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一审批：复用 V7 biz_approval。
 * 工资调整走“财务 → 管理层”两级；其他审批按单级处理。
 */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final JdbcTemplate jdbcTemplate;
    private final FinanceService financeService;
    private final AuditLogService auditLogService;

    public List<Map<String, Object>> pending() {
        return jdbcTemplate.queryForList("""
                SELECT b.id, b.approval_no, b.type, b.title, b.applicant, b.department_code,
                       b.amount, b.status, b.priority, b.submitted_at, b.biz_type, b.biz_id,
                       b.current_step, b.total_steps,
                       (SELECT s.step_role FROM public.biz_approval_step s
                        WHERE s.approval_id = b.id AND s.step_no = b.current_step LIMIT 1) AS current_step_role
                FROM public.biz_approval b
                WHERE b.status = 'PENDING'
                ORDER BY b.priority DESC, b.submitted_at
                """);
    }

    @Transactional
    public Map<String, Object> act(long id, String decision, String comment, String actorRole) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM public.biz_approval WHERE id = ?", id);
        int currentStep = ((Number) row.get("current_step")).intValue();
        int totalSteps = ((Number) row.get("total_steps")).intValue();
        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT * FROM public.biz_approval_step
                WHERE approval_id = ? AND step_no = ?
                """, id, currentStep);
        String stepRole = steps.isEmpty() ? null : String.valueOf(steps.get(0).get("step_role"));
        if (stepRole != null && !"ADMIN".equals(actorRole) && !stepRole.equals(actorRole)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN,
                    "当前节点需要 " + stepRole + " 角色审批");
        }

        String resultStatus;
        String nextStepRole = null;
        if ("REJECTED".equalsIgnoreCase(decision)) {
            resultStatus = "REJECTED";
            jdbcTemplate.update("""
                    UPDATE public.biz_approval SET status = 'REJECTED' WHERE id = ?
                    """, id);
            jdbcTemplate.update("""
                    UPDATE public.biz_approval_step SET status = 'REJECTED', comment = ?, decided_at = now()
                    WHERE approval_id = ? AND step_no = ?
                    """, comment, id, currentStep);
        } else if (currentStep < totalSteps) {
            // 当前节点通过，但还有下一级
            resultStatus = "PENDING";
            jdbcTemplate.update("""
                    UPDATE public.biz_approval_step SET status = 'APPROVED', comment = ?, decided_at = now()
                    WHERE approval_id = ? AND step_no = ?
                    """, comment, id, currentStep);
            jdbcTemplate.update("""
                    UPDATE public.biz_approval SET current_step = current_step + 1 WHERE id = ?
                    """, id);
            List<Map<String, Object>> next = jdbcTemplate.queryForList("""
                    SELECT step_role FROM public.biz_approval_step
                    WHERE approval_id = ? AND step_no = ?
                    """, id, currentStep + 1);
            nextStepRole = next.isEmpty() ? null : String.valueOf(next.get(0).get("step_role"));
        } else {
            resultStatus = "APPROVED";
            jdbcTemplate.update("""
                    UPDATE public.biz_approval SET status = 'APPROVED' WHERE id = ?
                    """, id);
            jdbcTemplate.update("""
                    UPDATE public.biz_approval_step SET status = 'APPROVED', comment = ?, decided_at = now()
                    WHERE approval_id = ? AND step_no = ?
                    """, comment, id, currentStep);
            Object bizId = row.get("biz_id");
            if ("PAYROLL_ADJ".equals(String.valueOf(row.get("biz_type"))) && bizId != null) {
                financeService.approvePayroll(((Number) bizId).longValue());
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("approvalNo", row.get("approval_no"));
        result.put("status", resultStatus);
        result.put("currentStep", resultStatus.equals("PENDING") ? currentStep + 1 : currentStep);
        result.put("totalSteps", totalSteps);
        result.put("nextStepRole", nextStepRole);
        auditLogService.log("APPROVAL_ACTION", "biz_approval", id,
                "审批 " + row.get("approval_no") + "：" + resultStatus + "，意见：" + comment);
        return result;
    }
}
