package com.jiangwei.platform.oa;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.org.ApprovalRouteService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * OA 申请：请假、权限申请、晋升、调薪、其他行政事项。
 * 审批路由解析到具体员工（直属上级/部门负责人/HR/IT/财务/CEO）。
 */
@Service
@RequiredArgsConstructor
public class OaRequestService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final ApprovalRouteService approvalRouteService;

    public List<Map<String, Object>> list() {
        return jdbcTemplate.queryForList("""
                SELECT r.*,
                       (SELECT s.step_role FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step LIMIT 1) AS current_step_role,
                       (SELECT s.approver FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step LIMIT 1) AS current_approver
                FROM oa.request r
                ORDER BY r.submitted_at DESC, r.id DESC
                """);
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        String type = String.valueOf(body.getOrDefault("requestType", "PERMISSION"));
        String title = String.valueOf(body.getOrDefault("title", "OA申请"));
        Long userId = StpUtil.getLoginIdAsLong();
        List<Map<String, Object>> employees = jdbcTemplate.queryForList("""
                SELECT id, name, department_id FROM org.employee WHERE user_id = ? LIMIT 1
                """, userId);
        Long employeeId = employees.isEmpty() ? null : ((Number) employees.get(0).get("id")).longValue();
        String name = employees.isEmpty()
                ? String.valueOf(StpUtil.getSession().get("displayName") == null
                    ? StpUtil.getSession().get("username") : StpUtil.getSession().get("displayName"))
                : String.valueOf(employees.get(0).get("name"));
        List<Map<String, Object>> route = employeeId == null
                ? List.of() : approvalRouteService.resolve(type, employeeId);
        int totalSteps = Math.max(1, route.size());
        String no = "OA-" + System.currentTimeMillis();
        jdbcTemplate.update("""
                INSERT INTO oa.request
                (request_no, request_type, title, content, applicant_id, applicant_name,
                 applicant_employee_id, department_code, start_date, end_date, days,
                 status, current_step, total_steps)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::date, ?::date, ?, 'PENDING', 1, ?)
                """, no, type, title, body.getOrDefault("content", ""), userId, name, employeeId,
                StpUtil.getSession().get("departmentId"), body.get("startDate"), body.get("endDate"),
                body.get("days"), totalSteps);
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM oa.request WHERE request_no = ?", Long.class, no);
        if (route.isEmpty()) {
            jdbcTemplate.update("""
                    INSERT INTO oa.request_step (request_id, step_no, step_role, status)
                    VALUES (?, 1, 'MANAGEMENT', 'PENDING')
                    """, id);
        } else {
            int step = 1;
            for (Map<String, Object> person : route) {
                jdbcTemplate.update("""
                        INSERT INTO oa.request_step
                        (request_id, step_no, step_role, approver_id, approver, status)
                        VALUES (?, ?, ?, ?, ?, 'PENDING')
                        """, id, step++, person.get("stepType"), person.get("approverId"), person.get("approverName"));
            }
        }
        auditLogService.log("OA_SUBMIT", "oa.request", id, "提交" + type + "申请：" + title);
        return Map.of("id", id, "requestNo", no, "status", "PENDING", "steps", totalSteps);
    }

    @Transactional
    public Map<String, Object> approve(long id, String decision, String comment) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM oa.request WHERE id = ?", id);
        int currentStep = ((Number) row.get("current_step")).intValue();
        int totalSteps = ((Number) row.get("total_steps")).intValue();
        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT step_role, approver_id FROM oa.request_step
                WHERE request_id = ? AND step_no = ?
                """, id, currentStep);
        if (!steps.isEmpty()) {
            Object approverId = steps.get(0).get("approver_id");
            String role = String.valueOf(StpUtil.getSession().get("role"));
            if (approverId != null && !"ADMIN".equals(role)) {
                List<Long> loginEmployee = jdbcTemplate.queryForList("""
                        SELECT id FROM org.employee WHERE user_id = ? LIMIT 1
                        """, Long.class, StpUtil.getLoginIdAsLong());
                long expected = ((Number) approverId).longValue();
                if (loginEmployee.isEmpty() || loginEmployee.get(0) != expected) {
                    throw new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.FORBIDDEN, "当前审批节点指定审批人不是您");
                }
            }
        }
        String approver = String.valueOf(StpUtil.getSession().get("displayName") == null
                ? StpUtil.getSession().get("username") : StpUtil.getSession().get("displayName"));
        boolean rejected = "REJECTED".equalsIgnoreCase(decision);
        jdbcTemplate.update("""
                UPDATE oa.request_step SET status = ?, approver = COALESCE(approver, ?), comment = ?, decided_at = now()
                WHERE request_id = ? AND step_no = ?
                """, rejected ? "REJECTED" : "APPROVED", approver, comment, id, currentStep);
        if (rejected) {
            jdbcTemplate.update("UPDATE oa.request SET status = 'REJECTED', finished_at = now() WHERE id = ?", id);
        } else if (currentStep < totalSteps) {
            jdbcTemplate.update("UPDATE oa.request SET current_step = current_step + 1 WHERE id = ?", id);
        } else {
            jdbcTemplate.update("UPDATE oa.request SET status = 'APPROVED', finished_at = now() WHERE id = ?", id);
        }
        auditLogService.log("OA_APPROVE", "oa.request", id,
                "OA审批 " + row.get("request_no") + "：" + (rejected ? "驳回" : "通过") + "，" + comment);
        return Map.of("id", id, "status", rejected ? "REJECTED"
                : currentStep < totalSteps ? "PENDING" : "APPROVED");
    }
}
