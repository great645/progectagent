package com.jiangwei.platform.oa;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.org.ApprovalRouteService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * OA 申请：请假、权限申请、晋升、调薪、其他行政事项。
 * 审批路由解析到具体员工（直属上级/部门负责人/HR/IT/财务/CEO）。
 *
 * P0 修复：
 * - 建单类型白名单、日期/天数/标题校验、部门由员工派生、编号用序列；
 * - 无可用审批人直接阻断，不再静默生成空的 MANAGEMENT 节点；
 * - 审批校验状态/步骤/决策枚举/指定审批人/自批，CAS 更新并检查影响行数；
 * - 列表按角色与组织关系裁剪（本人/待我审批/本部门与下属）。
 */
@Service
@RequiredArgsConstructor
public class OaRequestService {

    private static final Set<String> REQUEST_TYPES =
            Set.of("LEAVE", "PERMISSION", "PROMOTION", "SALARY_ADJUST", "OTHER");
    private static final Set<String> DECISIONS = Set.of("APPROVED", "REJECTED");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final ApprovalRouteService approvalRouteService;

    public List<Map<String, Object>> list() {
        return list(null);
    }

    public List<Map<String, Object>> list(String scope) {
        long userId = StpUtil.getLoginIdAsLong();
        String role = role();
        Map<String, Object> employee = currentEmployee(userId);
        Long employeeId = employee == null ? null : ((Number) employee.get("id")).longValue();
        Long departmentId = employee == null || employee.get("department_id") == null
                ? null : ((Number) employee.get("department_id")).longValue();

        boolean fullScope = "ADMIN".equals(role) || "MANAGEMENT".equals(role) || "HR".equals(role);
        String normalizedScope = scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1 ");
        List<Object> params = new ArrayList<>();

        switch (normalizedScope) {
            case "my" -> {
                where.append(" AND (r.applicant_id = ? OR r.applicant_employee_id = ?)");
                params.add(userId);
                params.add(employeeId);
            }
            case "pending" -> {
                where.append(" AND r.status = 'PENDING'");
                if (!fullScope) {
                    where.append("""
                             AND EXISTS (
                                 SELECT 1 FROM oa.request_step s
                                 WHERE s.request_id = r.id AND s.step_no = r.current_step
                                   AND s.status = 'PENDING'
                                   AND (s.approver_id = ? OR (s.approver_id IS NULL AND s.step_role = ?))
                             )
                            """);
                    params.add(employeeId);
                    params.add(role);
                }
            }
            case "dept" -> {
                if (!fullScope) {
                    appendScope(where, params, role, userId, employeeId, departmentId);
                }
            }
            default -> {
                if (!fullScope) {
                    appendScope(where, params, role, userId, employeeId, departmentId);
                }
            }
        }

        return jdbcTemplate.queryForList("""
                SELECT r.*,
                       (SELECT s.step_role FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step ORDER BY s.id LIMIT 1) AS current_step_role,
                       (SELECT s.approver FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step ORDER BY s.id LIMIT 1) AS current_approver,
                       (SELECT s.approver_id FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step ORDER BY s.id LIMIT 1) AS current_approver_id
                FROM oa.request r
                """ + where + " ORDER BY r.submitted_at DESC, r.id DESC", params.toArray());
    }

    private void appendScope(StringBuilder where, List<Object> params, String role,
                             long userId, Long employeeId, Long departmentId) {
        if (employeeId == null) {
            where.append(" AND r.applicant_id = ?");
            params.add(userId);
            return;
        }
        boolean managerRole = "DEPT_MANAGER".equals(role) || "SALES_MANAGER".equals(role);
        if (!managerRole) {
            where.append(" AND (r.applicant_id = ? OR r.applicant_employee_id = ?)");
            params.add(userId);
            params.add(employeeId);
            return;
        }
        Set<Long> visible = new LinkedHashSet<>();
        visible.add(employeeId);
        if (departmentId != null) {
            visible.addAll(jdbcTemplate.queryForList(
                    "SELECT id FROM org.employee WHERE department_id = ?", Long.class, departmentId));
        }
        visible.addAll(jdbcTemplate.queryForList("""
                WITH RECURSIVE sub AS (
                    SELECT id FROM org.employee WHERE manager_id = ?
                    UNION
                    SELECT e.id FROM org.employee e JOIN sub ON e.manager_id = sub.id
                )
                SELECT id FROM sub
                """, Long.class, employeeId));
        where.append(" AND (r.applicant_id = ? OR r.applicant_employee_id IN (");
        params.add(userId);
        int i = 0;
        for (Long id : visible) {
            if (i++ > 0) {
                where.append(",");
            }
            where.append("?");
            params.add(id);
        }
        where.append("))");
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        if (body == null) {
            throw bad("请求体不能为空");
        }
        String type = text(body.get("requestType"));
        if (type.isBlank()) {
            type = "PERMISSION";
        }
        type = type.toUpperCase(Locale.ROOT);
        if (!REQUEST_TYPES.contains(type)) {
            throw bad("不支持的申请类型：" + type);
        }
        String title = text(body.get("title"));
        if (title.isBlank() || "null".equalsIgnoreCase(title)) {
            throw bad("标题不能为空");
        }
        if (title.length() > 200) {
            throw bad("标题不能超过 200 个字");
        }
        String content = text(body.get("content"));
        if (content.length() > 1000) {
            throw bad("申请说明不能超过 1000 个字");
        }
        LocalDate startDate = date(body.get("startDate"), "开始日期");
        LocalDate endDate = date(body.get("endDate"), "结束日期");
        BigDecimal days = decimal(body.get("days"), "天数");
        days = validateDatesAndDays(type, startDate, endDate, days);

        long userId = StpUtil.getLoginIdAsLong();
        Map<String, Object> employee = currentEmployee(userId);
        if (employee == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "当前账号未绑定员工档案，无法发起 OA 申请");
        }
        String employeeStatus = String.valueOf(employee.get("status"));
        if (!"ACTIVE".equals(employeeStatus)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "仅在职员工可以发起 OA 申请");
        }
        long employeeId = ((Number) employee.get("id")).longValue();
        Object departmentIdObj = employee.get("department_id");
        if (departmentIdObj == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "员工未归属部门，无法确定申请部门");
        }
        List<String> deptCodes = jdbcTemplate.queryForList(
                "SELECT code FROM public.md_department WHERE id = ?",
                String.class, ((Number) departmentIdObj).longValue());
        if (deptCodes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "员工所属部门不存在");
        }
        String departmentCode = deptCodes.get(0);

        List<Map<String, Object>> route = approvalRouteService.resolve(type, employeeId);
        if (route == null || route.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "当前申请类型没有可用审批人，请检查部门负责人、账号绑定与审批路由配置");
        }
        String applicantName = String.valueOf(employee.get("name"));
        String requestNo = nextRequestNo();
        int totalSteps = route.size();

        Long id = jdbcTemplate.queryForObject("""
                INSERT INTO oa.request
                (request_no, request_type, title, content, applicant_id, applicant_name,
                 applicant_employee_id, department_code, start_date, end_date, days,
                 status, current_step, total_steps)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::date, ?::date, ?, 'PENDING', 1, ?)
                RETURNING id
                """, Long.class,
                requestNo, type, title, content, userId, applicantName, employeeId,
                departmentCode, startDate, endDate, days, totalSteps);

        int stepNo = 1;
        for (Map<String, Object> person : route) {
            jdbcTemplate.update("""
                    INSERT INTO oa.request_step
                    (request_id, step_no, step_role, approver_id, approver, status)
                    VALUES (?, ?, ?, ?, ?, 'PENDING')
                    """, id, stepNo++, person.get("stepType"), person.get("approverId"), person.get("approverName"));
        }
        auditLogService.log("OA_SUBMIT", "oa.request", id,
                "提交" + type + "申请：" + title + "，审批步数：" + totalSteps);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("requestNo", requestNo);
        result.put("status", "PENDING");
        result.put("steps", totalSteps);
        result.put("route", route);
        return result;
    }

    @Transactional
    public Map<String, Object> approve(long id, String decision, String comment) {
        String normalizedDecision = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        if (!DECISIONS.contains(normalizedDecision)) {
            throw bad("审批决定只能是 APPROVED 或 REJECTED");
        }
        String safeComment = comment == null ? "" : comment.trim();
        if (safeComment.length() > 500) {
            throw bad("审批意见不能超过 500 个字");
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM oa.request WHERE id = ? FOR UPDATE", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "OA 申请不存在");
        }
        Map<String, Object> row = rows.get(0);
        String currentStatus = String.valueOf(row.get("status"));
        if (!"PENDING".equals(currentStatus)) {
            throw conflict("该申请已处理，当前状态：" + currentStatus);
        }
        int currentStep = row.get("current_step") == null ? 1 : ((Number) row.get("current_step")).intValue();
        int totalSteps = row.get("total_steps") == null ? 1 : ((Number) row.get("total_steps")).intValue();
        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT * FROM oa.request_step
                WHERE request_id = ? AND step_no = ?
                ORDER BY id LIMIT 1
                """, id, currentStep);
        if (steps.isEmpty()) {
            throw conflict("当前审批步骤不存在");
        }
        Map<String, Object> step = steps.get(0);
        if (!"PENDING".equals(String.valueOf(step.get("status")))) {
            throw conflict("当前审批步骤已处理");
        }

        long userId = StpUtil.getLoginIdAsLong();
        String role = role();
        boolean admin = "ADMIN".equals(role);
        Map<String, Object> actor = currentEmployee(userId);
        Long actorEmployeeId = actor == null ? null : ((Number) actor.get("id")).longValue();
        String actorName = actor != null ? String.valueOf(actor.get("name"))
                : String.valueOf(StpUtil.getSession().get("displayName") == null
                    ? StpUtil.getSession().get("username") : StpUtil.getSession().get("displayName"));

        Object approverIdObj = step.get("approver_id");
        if (approverIdObj != null) {
            long expected = ((Number) approverIdObj).longValue();
            if (!admin && (actorEmployeeId == null || actorEmployeeId != expected)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "当前审批节点指定审批人不是您");
            }
        } else if (!admin) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "当前节点未指定审批人，仅管理员可兜底处理");
        }

        Object applicantIdObj = row.get("applicant_id");
        Object applicantEmployeeObj = row.get("applicant_employee_id");
        boolean selfByUser = applicantIdObj != null && ((Number) applicantIdObj).longValue() == userId;
        boolean selfByEmployee = applicantEmployeeObj != null && actorEmployeeId != null
                && ((Number) applicantEmployeeObj).longValue() == actorEmployeeId;
        if (selfByUser || selfByEmployee) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "不能审批本人提交的申请");
        }

        boolean rejected = "REJECTED".equals(normalizedDecision);
        int stepUpdated = jdbcTemplate.update("""
                UPDATE oa.request_step
                SET status = ?, approver = ?, approver_id = COALESCE(approver_id, ?),
                    comment = ?, decided_at = now()
                WHERE id = ? AND status = 'PENDING'
                """, rejected ? "REJECTED" : "APPROVED", actorName, actorEmployeeId, safeComment, step.get("id"));
        if (stepUpdated != 1) {
            throw conflict("当前审批步骤已被处理，请刷新后重试");
        }

        Integer maxStep = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(step_no), ?) FROM oa.request_step WHERE request_id = ?",
                Integer.class, currentStep, id);
        int actualTotal = maxStep == null ? totalSteps : Math.max(maxStep, 1);
        String resultStatus;
        int resultStep;
        if (rejected) {
            int updated = jdbcTemplate.update("""
                    UPDATE oa.request SET status = 'REJECTED', finished_at = now()
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, id, currentStep);
            if (updated != 1) {
                throw conflict("申请状态已变化，请刷新后重试");
            }
            resultStatus = "REJECTED";
            resultStep = currentStep;
        } else if (currentStep < actualTotal) {
            int updated = jdbcTemplate.update("""
                    UPDATE oa.request SET current_step = current_step + 1, total_steps = ?
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, actualTotal, id, currentStep);
            if (updated != 1) {
                throw conflict("申请状态已变化，请刷新后重试");
            }
            resultStatus = "PENDING";
            resultStep = currentStep + 1;
        } else {
            int updated = jdbcTemplate.update("""
                    UPDATE oa.request SET status = 'APPROVED', finished_at = now()
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, id, currentStep);
            if (updated != 1) {
                throw conflict("申请状态已变化，请刷新后重试");
            }
            resultStatus = "APPROVED";
            resultStep = currentStep;
        }
        auditLogService.log("OA_APPROVE", "oa.request", id,
                "OA审批 " + row.get("request_no") + "：" + normalizedDecision + "，" + safeComment);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", resultStatus);
        result.put("currentStep", resultStep);
        result.put("totalSteps", actualTotal);
        result.put("decision", normalizedDecision);
        result.put("comment", safeComment);
        return result;
    }

    private BigDecimal validateDatesAndDays(String type, LocalDate startDate, LocalDate endDate, BigDecimal days) {
        if ("LEAVE".equals(type)) {
            if (startDate == null || endDate == null) {
                throw bad("请假申请必须填写开始日期和结束日期");
            }
            if (endDate.isBefore(startDate)) {
                throw bad("结束日期不能早于开始日期");
            }
            long span = ChronoUnit.DAYS.between(startDate, endDate) + 1;
            if (span > 366) {
                throw bad("请假天数不能超过 366 天");
            }
            if (days == null) {
                days = BigDecimal.valueOf(span);
            }
            if (days.compareTo(BigDecimal.ZERO) <= 0) {
                throw bad("请假天数必须大于 0");
            }
            if (days.compareTo(BigDecimal.valueOf(span)) > 0) {
                throw bad("请假天数不能超过起止日期范围");
            }
        } else {
            if ((startDate == null) != (endDate == null)) {
                throw bad("开始日期和结束日期需同时填写");
            }
            if (startDate != null && endDate.isBefore(startDate)) {
                throw bad("结束日期不能早于开始日期");
            }
            if (days != null && (days.compareTo(BigDecimal.ZERO) <= 0
                    || days.compareTo(BigDecimal.valueOf(366)) > 0)) {
                throw bad("天数必须在 0 到 366 之间");
            }
        }
        return days;
    }

    private Map<String, Object> currentEmployee(long userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, department_id, status FROM org.employee
                WHERE user_id = ? ORDER BY id LIMIT 1
                """, userId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String role() {
        Object role = StpUtil.getSession().get("role");
        return role == null ? "" : String.valueOf(role);
    }

    private String nextRequestNo() {
        String datePart = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        try {
            Long seq = jdbcTemplate.queryForObject("SELECT nextval('oa.request_no_seq')", Long.class);
            return "OA-" + datePart + "-" + String.format("%06d", seq == null ? 1 : seq);
        } catch (DataAccessException e) {
            return "OA-" + datePart + "-" + UUID.randomUUID().toString().substring(0, 8);
        }
    }

    private String text(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private LocalDate date(Object o, String label) {
        if (o == null || String.valueOf(o).isBlank()) {
            return null;
        }
        String s = String.valueOf(o).trim();
        try {
            return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
        } catch (DateTimeParseException | StringIndexOutOfBoundsException e) {
            throw bad(label + "格式错误，应为 yyyy-MM-dd");
        }
    }

    private BigDecimal decimal(Object o, String label) {
        if (o == null || String.valueOf(o).isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw bad(label + "格式错误");
        }
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
