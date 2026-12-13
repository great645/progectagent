package com.jiangwei.platform.oa;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * OA 申请：请假、权限申请、其他行政事项。
 * 员工提交 → 部门主管 → 管理层（权限类可配置财务节点）。
 */
@Service
@RequiredArgsConstructor
public class OaRequestService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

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
        String applicant = String.valueOf(StpUtil.getSession().get("username"));
        Object display = StpUtil.getSession().get("displayName");
        String name = display == null ? applicant : String.valueOf(display);
        String no = "OA-" + System.currentTimeMillis();
        jdbcTemplate.update("""
                INSERT INTO oa.request
                (request_no, request_type, title, content, applicant_name, department_code,
                 start_date, end_date, days, status, current_step, total_steps)
                VALUES (?, ?, ?, ?, ?, ?, ?::date, ?::date, ?, 'PENDING', 1, 2)
                """, no, type, title, body.getOrDefault("content", ""), name,
                StpUtil.getSession().get("departmentId"), body.get("startDate"), body.get("endDate"),
                body.get("days"));
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM oa.request WHERE request_no = ?", Long.class, no);
        jdbcTemplate.update("""
                INSERT INTO oa.request_step (request_id, step_no, step_role, status)
                VALUES (?, 1, 'DEPT', 'PENDING')
                """, id);
        jdbcTemplate.update("""
                INSERT INTO oa.request_step (request_id, step_no, step_role, status)
                VALUES (?, 2, 'MANAGEMENT', 'PENDING')
                """, id);
        auditLogService.log("OA_SUBMIT", "oa.request", id, "提交" + type + "申请：" + title);
        return Map.of("id", id, "requestNo", no, "status", "PENDING");
    }

    @Transactional
    public Map<String, Object> approve(long id, String decision, String comment) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM oa.request WHERE id = ?", id);
        int currentStep = ((Number) row.get("current_step")).intValue();
        int totalSteps = ((Number) row.get("total_steps")).intValue();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT step_role FROM oa.request_step WHERE request_id = ? AND step_no = ?
                """, id, currentStep);
        String stepRole = steps.isEmpty() ? "" : String.valueOf(steps.get(0).get("step_role"));
        if ("MANAGEMENT".equals(stepRole) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "当前节点需要管理层审批");
        }
        if ("FINANCE".equals(stepRole) && !"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "当前节点需要财务主管审批");
        }
        if ("DEPT".equals(stepRole) && ("MEMBER".equals(role) || "SALES_REP".equals(role))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "当前节点需要部门主管审批");
        }
        String approver = String.valueOf(StpUtil.getSession().get("username"));
        boolean rejected = "REJECTED".equalsIgnoreCase(decision);
        jdbcTemplate.update("""
                UPDATE oa.request_step SET status = ?, approver = ?, comment = ?, decided_at = now()
                WHERE request_id = ? AND step_no = ?
                """, rejected ? "REJECTED" : "APPROVED", approver, comment, id, currentStep);
        if (rejected) {
            jdbcTemplate.update("""
                    UPDATE oa.request SET status = 'REJECTED', finished_at = now() WHERE id = ?
                    """, id);
        } else if (currentStep < totalSteps) {
            jdbcTemplate.update("UPDATE oa.request SET current_step = current_step + 1 WHERE id = ?", id);
        } else {
            jdbcTemplate.update("""
                    UPDATE oa.request SET status = 'APPROVED', finished_at = now() WHERE id = ?
                    """, id);
        }
        auditLogService.log("OA_APPROVE", "oa.request", id,
                "OA审批 " + row.get("request_no") + "：" + (rejected ? "驳回" : "通过") + "，" + comment);
        return Map.of("id", id, "status", rejected ? "REJECTED"
                : currentStep < totalSteps ? "PENDING" : "APPROVED");
    }
}
