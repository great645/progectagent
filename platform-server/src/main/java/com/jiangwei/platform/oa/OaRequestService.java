package com.jiangwei.platform.oa;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.PayrollWorkflowService;
import com.jiangwei.platform.org.ApprovalRouteService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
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
import java.util.regex.Pattern;

/**
 * OA 申请：请假、权限申请、晋升、调薪、其他行政事项。
 * 审批路由解析到具体员工（直属上级/部门负责人/HR/IT/财务/CEO）。
 *
 * WP2.1 新增：
 * - 结构化表单：PROMOTION(targetPositionId/targetJobLevel)、
 *   SALARY_ADJUST(targetAmount/adjustmentType/periodMonth)、PERMISSION(permissionCode)；
 * - 终审通过在同一事务/行锁内回写：
 *   PROMOTION 更新 org.employee 岗位/职级并写 org.employee_change；
 *   SALARY_ADJUST 通过 PayrollWorkflowService 生成 PENDING_FINANCE 工资调整单（sourceType=OA，sourceId=申请 id，去重）；
 *   LEAVE/OTHER/PERMISSION 仅记录审批结果与审计（无考勤/统一授权表时不伪造业务）。
 */
@Service
@RequiredArgsConstructor
public class OaRequestService {

    private static final Set<String> REQUEST_TYPES =
            Set.of("LEAVE", "PERMISSION", "PROMOTION", "SALARY_ADJUST", "OTHER");
    private static final Set<String> DECISIONS = Set.of("APPROVED", "REJECTED");
    private static final Set<String> ADJUSTMENT_TYPES = Set.of("BONUS", "SALARY", "CLAWBACK", "DEDUCTION");
    private static final Pattern JOB_LEVEL_PATTERN = Pattern.compile("^P[4-9]$");
    private static final Pattern MONTH_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");
    private static final Pattern PERMISSION_CODE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_.:-]{1,79}$");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("100000000");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final ApprovalRouteService approvalRouteService;
    private final PayrollWorkflowService payrollWorkflowService;

    private record Writeback(String type, Long refId, String status, String detail) {
    }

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

        if (!fullScope) {
            where.append("""
                     AND (r.request_type <> 'SALARY_ADJUST' OR r.applicant_id = ?
                          OR EXISTS (SELECT 1 FROM oa.request_step t WHERE t.request_id = r.id AND t.approver_id = ?))
                    """);
            params.add(userId);
            params.add(employeeId);
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.*,
                       (SELECT p.name FROM org.position p WHERE p.id = r.target_position_id) AS target_position_name,
                       (SELECT s.step_role FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step ORDER BY s.id LIMIT 1) AS current_step_role,
                       (SELECT s.approver FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step ORDER BY s.id LIMIT 1) AS current_approver,
                       (SELECT s.approver_id FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step ORDER BY s.id LIMIT 1) AS current_approver_id
                FROM oa.request r
                """ + where + " ORDER BY r.submitted_at DESC, r.id DESC", params.toArray());
        // Keep comments private to the applicant. Department scope alone does not grant access.
        Map<Long, Map<String, Object>> ownRequests = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            row.remove("submission_key");
            boolean own = Long.valueOf(userId).equals(asLong(row.get("applicant_id")));
            boolean self = own || (employeeId != null && employeeId.equals(asLong(row.get("applicant_employee_id"))));
            boolean assigned = employeeId != null && employeeId.equals(asLong(row.get("current_approver_id")));
            row.put("can_approve", "PENDING".equals(row.get("status")) && !self && (assigned || "ADMIN".equals(role)));
            if (own) {
                ownRequests.put(asLong(row.get("id")), row);
            }
        }
        if (!ownRequests.isEmpty()) {
            Map<Long, List<Map<String, Object>>> history = new LinkedHashMap<>();
            for (Map<String, Object> step : jdbcTemplate.queryForList("""
                    SELECT s.request_id, s.step_no, s.step_role, s.approver, s.status, s.comment, s.decided_at
                    FROM oa.request_step s JOIN oa.request r ON r.id = s.request_id
                    WHERE r.applicant_id = ? AND s.decided_at IS NOT NULL
                    ORDER BY s.request_id, s.step_no
                    """, userId)) {
                history.computeIfAbsent(asLong(step.get("request_id")), k -> new ArrayList<>()).add(step);
            }
            ownRequests.forEach((id, row) -> row.put("history", history.getOrDefault(id, List.of())));
            // 仅向申请人返回本人调整单的业务号和当前状态，不暴露批次内其他员工及金额。
            if (ownRequests.values().stream().anyMatch(row -> "SALARY_ADJUST".equals(row.get("request_type")))) {
                for (var adjustment : jdbcTemplate.queryForList("""
                        SELECT r.id AS request_id, a.adjustment_no, a.status AS adjustment_status, b.status AS batch_status,
                               (b.status = 'PAID' AND b.receipt_reference IS NOT NULL AND b.receipt_amount = b.total_amount)
                                   AS receipt_recorded
                        FROM oa.request r JOIN fin.payroll_adjustment a ON a.source_type = 'OA'
                            AND a.source_id = r.id AND a.employee_id = r.applicant_employee_id
                        LEFT JOIN fin.payroll_batch_line l ON l.source_type = 'ADJUSTMENT' AND l.source_id = a.id
                        LEFT JOIN fin.payroll_batch b ON b.id = l.batch_id
                        WHERE r.applicant_id = ? AND r.request_type = 'SALARY_ADJUST'
                        """, userId)) {
                    var request = ownRequests.get(asLong(adjustment.get("request_id")));
                    if (request != null) request.put("payroll", adjustment);
                }
            }
        }
        return rows;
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

        Long targetPositionId = number(body.get("targetPositionId"), "目标岗位");
        String targetJobLevel = nullableUpper(body.get("targetJobLevel"));
        BigDecimal targetAmount = decimal(body.get("targetAmount"), "目标金额");
        String adjustmentType = nullableUpper(body.get("adjustmentType"));
        LocalDate periodMonth = resolvePeriodMonth(body.get("periodMonth"), startDate);
        String permissionCode = nullableUpper(body.get("permissionCode"));

        if ("PROMOTION".equals(type)) {
            if (targetPositionId == null) {
                throw bad("晋升申请需填写目标岗位 targetPositionId");
            }
            if (targetJobLevel == null || !JOB_LEVEL_PATTERN.matcher(targetJobLevel).matches()) {
                throw bad("晋升申请需填写合法目标职级 targetJobLevel（P4-P9）");
            }
        } else {
            targetPositionId = null;
            targetJobLevel = null;
        }
        if ("SALARY_ADJUST".equals(type)) {
            if (targetAmount == null) {
                throw bad("调薪申请需填写目标金额 targetAmount");
            }
            if (targetAmount.signum() <= 0) {
                throw bad("调薪金额必须大于 0");
            }
            if (targetAmount.stripTrailingZeros().scale() > 2) {
                throw bad("调薪金额最多保留两位小数");
            }
            if (targetAmount.compareTo(MAX_AMOUNT) > 0) {
                throw bad("调薪金额超出允许范围");
            }
            targetAmount = targetAmount.setScale(2, RoundingMode.HALF_UP);
            if (adjustmentType == null || !ADJUSTMENT_TYPES.contains(adjustmentType)) {
                throw bad("调薪类型 adjustmentType 仅支持 BONUS/SALARY/CLAWBACK/DEDUCTION");
            }
            if (periodMonth == null) {
                throw bad("调薪申请需填写期间 periodMonth（YYYY-MM）");
            }
        } else {
            targetAmount = null;
            adjustmentType = null;
            periodMonth = null;
        }
        if ("PERMISSION".equals(type)) {
            if (permissionCode == null || !PERMISSION_CODE_PATTERN.matcher(permissionCode).matches()) {
                throw bad("权限申请需填写合法权限码 permissionCode（2-80位字母/数字/_.:-）");
            }
        } else {
            permissionCode = null;
        }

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
        if ("PROMOTION".equals(type)) {
            validatePromotionTarget(employeeId, employee, targetPositionId, targetJobLevel);
        }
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

        // 晋升按目标岗位/职级动态生成审批链；其他类型仍按 APPROVAL_ROUTE 配置解析
        List<Map<String, Object>> route = approvalRouteService.resolve(
                type, employeeId, targetJobLevel, targetPositionId);
        if (route == null || route.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "当前申请类型没有可用审批人，请检查部门负责人、账号绑定与审批路由配置");
        }
        String applicantName = String.valueOf(employee.get("name"));
        String requestNo = nextRequestNo();
        int totalSteps = route.size();

        UUID submissionKey = null;
        if (body.get("submissionKey") != null) {
            try {
                submissionKey = UUID.fromString(text(body.get("submissionKey")));
            } catch (IllegalArgumentException e) {
                throw bad("申请提交标识无效");
            }
        }
        Long id;
        try {
            id = jdbcTemplate.queryForObject("""
                    INSERT INTO oa.request
                    (request_no, request_type, title, content, applicant_id, applicant_name,
                     applicant_employee_id, department_code, start_date, end_date, days,
                     target_position_id, target_job_level, target_amount, adjustment_type, period_month, permission_code,
                     status, current_step, total_steps, submission_key)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::date, ?::date, ?, ?, ?, ?, ?, ?::date, ?, 'PENDING', 1, ?, ?)
                    ON CONFLICT (applicant_id, submission_key) WHERE submission_key IS NOT NULL DO NOTHING
                    RETURNING id
                    """, Long.class,
                    requestNo, type, title, content, userId, applicantName, employeeId,
                    departmentCode, startDate, endDate, days,
                    targetPositionId, targetJobLevel, targetAmount, adjustmentType, periodMonth, permissionCode,
                    totalSteps, submissionKey);
        } catch (EmptyResultDataAccessException duplicate) {
            // A concurrent insert with the same key committed first. Read its persisted outcome.
            if (submissionKey == null) throw duplicate;
            Map<String, Object> previous = jdbcTemplate.queryForMap("""
                    SELECT id, request_no AS "requestNo", status, total_steps AS steps,
                           (request_type = ? AND title = ? AND coalesce(content, '') = ?
                            AND start_date IS NOT DISTINCT FROM ?::date AND end_date IS NOT DISTINCT FROM ?::date
                            AND days IS NOT DISTINCT FROM ?::numeric
                            AND target_position_id IS NOT DISTINCT FROM ?::bigint
                            AND target_job_level IS NOT DISTINCT FROM ?::varchar
                            AND target_amount IS NOT DISTINCT FROM ?::numeric
                            AND adjustment_type IS NOT DISTINCT FROM ?::varchar
                            AND period_month IS NOT DISTINCT FROM ?::date
                            AND permission_code IS NOT DISTINCT FROM ?::varchar) AS matches
                    FROM oa.request WHERE applicant_id = ? AND submission_key = ?
                    """, type, title, content, startDate, endDate, days, targetPositionId, targetJobLevel,
                    targetAmount, adjustmentType, periodMonth, permissionCode, userId, submissionKey);
            if (!Boolean.TRUE.equals(previous.remove("matches"))) {
                throw conflict("提交标识已用于其他申请，请重新发起");
            }
            previous.put("route", jdbcTemplate.queryForList("""
                    SELECT step_role AS "stepType", approver_id AS "approverId", approver AS "approverName"
                    FROM oa.request_step WHERE request_id = ? ORDER BY step_no
                    """, previous.get("id")));
            previous.put("replayed", true);
            return previous;
        }

        int stepNo = 1;
        for (Map<String, Object> person : route) {
            jdbcTemplate.update("""
                    INSERT INTO oa.request_step
                    (request_id, step_no, step_role, approver_id, approver, status)
                    VALUES (?, ?, ?, ?, ?, 'PENDING')
                    """, id, stepNo++, person.get("stepType"), person.get("approverId"), person.get("approverName"));
        }
        auditLogService.logStrict("OA_SUBMIT", "oa.request", id,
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
        if ("REJECTED".equals(normalizedDecision) && safeComment.isBlank()) throw bad("请说明驳回原因和补充要求");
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

        if (actor != null && !"ACTIVE".equals(actor.get("status"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前员工已停用，请由人事核实审批人");
        }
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
        boolean virtualStep = "SHAREHOLDER".equalsIgnoreCase(String.valueOf(step.get("step_role")))
                && approverIdObj == null;
        boolean adminFallback = admin && virtualStep;
        int stepUpdated = jdbcTemplate.update("""
                UPDATE oa.request_step
                SET status = ?,
                    approver = CASE WHEN approver_id IS NULL AND step_role = 'SHAREHOLDER'
                                    THEN approver ELSE ? END,
                    approver_id = CASE WHEN approver_id IS NULL AND step_role = 'SHAREHOLDER'
                                       THEN approver_id ELSE COALESCE(approver_id, ?) END,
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
        Writeback writeback = null;
        if (rejected) {
            writeback = new Writeback(null, null, "NO_WRITEBACK", "审批驳回，无业务回写");
            int updated = jdbcTemplate.update("""
                    UPDATE oa.request
                    SET status = 'REJECTED', finished_at = now(),
                        writeback_type = NULL, writeback_ref_id = NULL,
                        writeback_status = ?, writeback_detail = ?, writeback_at = now()
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, writeback.status(), writeback.detail(), id, currentStep);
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
            // 终审：先在同一事务内完成业务回写，再以 CAS 落审批终态；任一步失败整体回滚
            writeback = performWriteback(row, id, actorUserId(userId), actorName);
            int updated = jdbcTemplate.update("""
                    UPDATE oa.request
                    SET status = 'APPROVED', finished_at = now(),
                        writeback_type = ?, writeback_ref_id = ?, writeback_status = ?,
                        writeback_detail = ?, writeback_at = now()
                    WHERE id = ? AND status = 'PENDING' AND current_step = ?
                    """, writeback.type(), writeback.refId(), writeback.status(),
                    truncate(writeback.detail(), 500), id, currentStep);
            if (updated != 1) {
                throw conflict("申请状态已变化，请刷新后重试");
            }
            resultStatus = "APPROVED";
            resultStep = currentStep;
        }
        String auditMessage = "OA审批 " + row.get("request_no") + "：" + normalizedDecision
                + "，意见：" + safeComment + "；before=PENDING,after=" + resultStatus
                + (adminFallback ? "；管理员代录股东会决议（虚拟步骤）" : "")
                + (writeback == null || writeback.type() == null ? ""
                    : "；writeback=" + writeback.type() + ":" + writeback.refId() + ":" + writeback.status());
        auditLogService.logStrict("OA_APPROVE", "oa.request", id, auditMessage);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", resultStatus);
        result.put("currentStep", resultStep);
        result.put("totalSteps", actualTotal);
        result.put("decision", normalizedDecision);
        result.put("comment", safeComment);
        result.put("writebackType", writeback == null ? null : writeback.type());
        result.put("writebackRefId", writeback == null ? null : writeback.refId());
        result.put("writebackStatus", writeback == null ? null : writeback.status());
        result.put("writebackDetail", writeback == null ? null : writeback.detail());
        return result;
    }

    private long actorUserId(long userId) {
        return userId;
    }

    private Writeback performWriteback(Map<String, Object> row, long requestId, long actorUserId, String actorName) {
        String type = String.valueOf(row.get("request_type"));
        return switch (type) {
            case "PROMOTION" -> writebackPromotion(row, requestId, actorUserId, actorName);
            case "SALARY_ADJUST" -> writebackSalary(row, requestId);
            case "LEAVE" -> writebackLeave(row, requestId);
            case "PERMISSION" -> writebackPermission(row, requestId);
            case "OTHER" -> writebackOther(row, requestId);
            default -> new Writeback("RECORD_ONLY", null, "RECORDED", "未知申请类型仅记录审批结果");
        };
    }

    private Writeback writebackPromotion(Map<String, Object> row, long requestId, long actorUserId, String actorName) {
        Long employeeId = asLong(row.get("applicant_employee_id"));
        if (employeeId == null) {
            throw unprocessable("晋升申请缺少申请人员工档案，无法回写");
        }
        Long targetPositionId = asLong(row.get("target_position_id"));
        String targetJobLevel = nullableUpper(row.get("target_job_level"));
        if (targetPositionId == null || targetJobLevel == null) {
            throw unprocessable("晋升申请缺少目标岗位/目标职级，无法回写（请驳回后按新表单重新提交）");
        }
        List<Long> existing = jdbcTemplate.queryForList("""
                SELECT id FROM org.employee_change
                WHERE change_type = 'PROMOTION' AND source_type = 'OA' AND source_id = ?
                """, Long.class, requestId);
        if (!existing.isEmpty()) {
            return new Writeback("EMPLOYEE_PROMOTION", existing.get(0), "APPLIED", "晋升回写已存在（幂等）");
        }
        List<Map<String, Object>> employees = jdbcTemplate.queryForList(
                "SELECT * FROM org.employee WHERE id = ? FOR UPDATE", employeeId);
        if (employees.isEmpty()) {
            throw unprocessable("申请人员工档案不存在，无法回写晋升");
        }
        Map<String, Object> employee = employees.get(0);
        if (!"ACTIVE".equalsIgnoreCase(String.valueOf(employee.get("status")))) {
            throw unprocessable("员工非在职状态，无法回写晋升");
        }
        Map<String, Object> targetPosition = validatePromotionTarget(employeeId, employee,
                targetPositionId, targetJobLevel);
        Long beforePositionId = asLong(employee.get("position_id"));
        String beforeJobLevel = nullableUpper(employee.get("job_level"));
        Long beforeManagerId = asLong(employee.get("manager_id"));
        int updated = jdbcTemplate.update("""
                UPDATE org.employee SET position_id = ?, job_level = ?, updated_at = now()
                WHERE id = ?
                """, targetPositionId, targetJobLevel, employeeId);
        if (updated != 1) {
            throw conflict("员工组织信息已变化，晋升回写失败");
        }
        String reason = truncate("OA " + row.get("request_no") + "：" + text(row.get("title"))
                + (text(row.get("content")).isBlank() ? "" : "；" + text(row.get("content"))), 500);
        Long historyId;
        try {
            historyId = jdbcTemplate.queryForObject("""
                    INSERT INTO org.employee_change
                    (employee_id, change_type, before_position_id, after_position_id,
                     before_job_level, after_job_level, before_manager_id, after_manager_id,
                     source_type, source_id, reason, operator_user_id, operator_name)
                    VALUES (?, 'PROMOTION', ?, ?, ?, ?, ?, ?, 'OA', ?, ?, ?, ?)
                    RETURNING id
                    """, Long.class, employeeId, beforePositionId, targetPositionId,
                    beforeJobLevel, targetJobLevel, beforeManagerId, beforeManagerId,
                    requestId, reason, actorUserId, actorName);
        } catch (DuplicateKeyException e) {
            List<Long> again = jdbcTemplate.queryForList("""
                    SELECT id FROM org.employee_change
                    WHERE change_type = 'PROMOTION' AND source_type = 'OA' AND source_id = ?
                    """, Long.class, requestId);
            if (again.isEmpty()) {
                throw conflict("晋升回写冲突，请重试");
            }
            return new Writeback("EMPLOYEE_PROMOTION", again.get(0), "APPLIED", "晋升回写已存在（幂等）");
        }
        String positionName = targetPosition.get("name") == null ? String.valueOf(targetPositionId)
                : String.valueOf(targetPosition.get("name"));
        String detail = "晋升回写：岗位 " + beforePositionId + "→" + targetPositionId + "（" + positionName
                + "），职级 " + beforeJobLevel + "→" + targetJobLevel;
        auditLogService.logStrict("OA_PROMOTION_WRITEBACK", "org.employee", employeeId,
                "OA晋升 " + row.get("request_no") + "：beforePosition=" + beforePositionId
                        + ",beforeJobLevel=" + beforeJobLevel + "; afterPosition=" + targetPositionId
                        + ",afterJobLevel=" + targetJobLevel + "; historyId=" + historyId
                        + "; manager=" + beforeManagerId);
        return new Writeback("EMPLOYEE_PROMOTION", historyId, "APPLIED", detail);
    }

    private Writeback writebackSalary(Map<String, Object> row, long requestId) {
        Long employeeId = asLong(row.get("applicant_employee_id"));
        if (employeeId == null) {
            throw unprocessable("调薪申请缺少申请人员工档案，无法回写");
        }
        BigDecimal targetAmount = asDecimal(row.get("target_amount"));
        String adjustmentType = nullableUpper(row.get("adjustment_type"));
        LocalDate periodDate = asLocalDate(row.get("period_month"));
        if (targetAmount == null || targetAmount.signum() <= 0 || adjustmentType == null
                || !ADJUSTMENT_TYPES.contains(adjustmentType) || periodDate == null) {
            throw unprocessable("调薪申请缺少合法金额/类型/期间，无法回写");
        }
        List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                SELECT id, adjustment_no, status FROM fin.payroll_adjustment
                WHERE source_type = 'OA' AND source_id = ?
                """, requestId);
        if (!existing.isEmpty()) {
            Map<String, Object> ex = existing.get(0);
            return new Writeback("PAYROLL_ADJUSTMENT", asLong(ex.get("id")),
                    String.valueOf(ex.getOrDefault("status", "PENDING_FINANCE")),
                    "工资调整单已存在（幂等）：" + ex.get("adjustment_no"));
        }
        List<Map<String, Object>> employees = jdbcTemplate.queryForList(
                "SELECT * FROM org.employee WHERE id = ? FOR UPDATE", employeeId);
        if (employees.isEmpty()) {
            throw unprocessable("申请人员工档案不存在，无法回写工资调整");
        }
        Map<String, Object> employee = employees.get(0);
        if (!"ACTIVE".equalsIgnoreCase(String.valueOf(employee.get("status")))) {
            throw unprocessable("员工非在职状态，无法回写工资调整");
        }
        Long repId = asLong(employee.get("user_id"));
        String period = YearMonth.from(periodDate).toString();
        BigDecimal signedAmount = ("CLAWBACK".equals(adjustmentType) || "DEDUCTION".equals(adjustmentType))
                ? targetAmount.negate() : targetAmount;
        String reason = truncate("OA " + row.get("request_no") + " " + text(row.get("title"))
                + (text(row.get("content")).isBlank() ? "" : "；" + text(row.get("content"))), 300);
        Map<String, Object> created;
        try {
            created = payrollWorkflowService.createAdjustmentFromSource(
                    employeeId, repId, period, adjustmentType, signedAmount, reason, "OA", requestId);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工资调整回写失败：" + e.getMessage());
        }
        if (created == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工资调整回写失败");
        }
        Long adjustmentId = asLong(created.get("id"));
        if (adjustmentId == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工资调整回写失败：未返回调整单 id");
        }
        String adjustmentNo = created.get("adjustmentNo") == null ? null : String.valueOf(created.get("adjustmentNo"));
        String adjustmentStatus = created.get("status") == null ? null : String.valueOf(created.get("status"));
        if (adjustmentNo == null || adjustmentStatus == null) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT adjustment_no, status FROM fin.payroll_adjustment WHERE id = ?", adjustmentId);
            if (!rows.isEmpty()) {
                adjustmentNo = adjustmentNo == null ? String.valueOf(rows.get(0).get("adjustment_no")) : adjustmentNo;
                adjustmentStatus = adjustmentStatus == null ? String.valueOf(rows.get(0).get("status")) : adjustmentStatus;
            }
        }
        if (adjustmentStatus == null) {
            adjustmentStatus = "PENDING_FINANCE";
        }
        boolean existed = Boolean.TRUE.equals(created.get("existing"));
        String detail = (existed ? "工资调整单已存在：" : "已生成工资调整单：") + adjustmentNo
                + "（" + adjustmentType + "，" + period + "，" + signedAmount.toPlainString()
                + "，状态 " + adjustmentStatus + "，sourceType=OA，sourceId=" + requestId + "）";
        auditLogService.logStrict("OA_SALARY_WRITEBACK", "fin.payroll_adjustment", adjustmentId,
                "OA调薪 " + row.get("request_no") + "：before=none; after=id=" + adjustmentId
                        + ",no=" + adjustmentNo + ",status=" + adjustmentStatus
                        + ",type=" + adjustmentType + ",amount=" + signedAmount.toPlainString()
                        + ",period=" + period + ",sourceType=OA,sourceId=" + requestId);
        return new Writeback("PAYROLL_ADJUSTMENT", adjustmentId, adjustmentStatus, detail);
    }

    private Writeback writebackLeave(Map<String, Object> row, long requestId) {
        String detail = "请假记录：" + displayDate(row.get("start_date")) + " 至 "
                + displayDate(row.get("end_date")) + "，共 " + displayNumber(row.get("days"))
                + " 天（无考勤表，仅写入 OA 审批结果与审计，不生成考勤）";
        auditLogService.logStrict("OA_LEAVE_RECORD", "oa.request", requestId,
                "OA请假 " + row.get("request_no") + " 终审通过：" + detail);
        return new Writeback("LEAVE_RECORD", null, "RECORDED", detail);
    }

    private Writeback writebackPermission(Map<String, Object> row, long requestId) {
        String code = nullableUpper(row.get("permission_code"));
        String detail = (code == null ? "未提供权限码" : "权限码 " + code)
                + " 的权限申请审批通过；当前无统一权限授权机制，仅记录审批结果，未实际授权";
        auditLogService.logStrict("OA_PERMISSION_RECORD", "oa.request", requestId,
                "OA权限申请 " + row.get("request_no") + " 终审通过：" + detail);
        return new Writeback("PERMISSION_RECORD", null, "RECORDED", detail);
    }

    private Writeback writebackOther(Map<String, Object> row, long requestId) {
        String detail = "其他行政事项终审通过，仅记录 OA 审批结果";
        auditLogService.logStrict("OA_OTHER_RECORD", "oa.request", requestId,
                "OA其他申请 " + row.get("request_no") + " 终审通过：" + detail);
        return new Writeback("RECORD_ONLY", null, "RECORDED", detail);
    }

    private Map<String, Object> validatePromotionTarget(long employeeId, Map<String, Object> employee,
                                                         Long targetPositionId, String targetJobLevel) {
        List<Map<String, Object>> positions = jdbcTemplate.queryForList(
                "SELECT id, code, name, job_level, status FROM org.position WHERE id = ?", targetPositionId);
        if (positions.isEmpty()) {
            throw bad("目标岗位不存在");
        }
        Map<String, Object> position = positions.get(0);
        if (position.get("status") != null
                && !"ACTIVE".equalsIgnoreCase(String.valueOf(position.get("status")))) {
            throw bad("目标岗位已停用");
        }
        String positionLevel = nullableUpper(position.get("job_level"));
        if (positionLevel == null || !positionLevel.equals(targetJobLevel)) {
            throw bad("目标职级与目标岗位职级不一致");
        }
        int currentLevel = levelValue(employee.get("job_level"));
        int targetLevel = levelValue(targetJobLevel);
        if (currentLevel > 0 && targetLevel < currentLevel) {
            throw bad("晋升目标职级不能低于当前职级");
        }
        Long managerId = asLong(employee.get("manager_id"));
        if (managerId != null && managerId == employeeId) {
            throw bad("汇报关系异常：直属上级不能为本人");
        }
        if (targetLevel >= 7) {
            long ceoId = requireCeoEmployeeId();
            String positionCode = String.valueOf(position.get("code"));
            if (targetLevel == 9) {
                if (!"P-EXEC".equals(positionCode) || managerId != null) {
                    throw bad("P9 总经理仅支持现任总经理岗位且汇报关系为空");
                }
            } else if (managerId == null || managerId.longValue() != ceoId) {
                throw bad("P7/P8 晋升要求直属上级为 CEO，请先调整汇报关系");
            }
        } else if (managerId != null) {
            List<Map<String, Object>> managers = jdbcTemplate.queryForList(
                    "SELECT id, status FROM org.employee WHERE id = ?", managerId);
            if (managers.isEmpty()
                    || !"ACTIVE".equalsIgnoreCase(String.valueOf(managers.get(0).get("status")))) {
                throw bad("直属上级不存在或非在职");
            }
        }
        return position;
    }

    private long requireCeoEmployeeId() {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM org.employee WHERE employee_no = ?", Long.class, "E-EXEC-01");
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "缺少 CEO 员工档案，无法校验汇报关系");
        }
        return ids.get(0);
    }

    private LocalDate resolvePeriodMonth(Object periodMonthObj, LocalDate startDate) {
        String raw = nullableText(periodMonthObj);
        if (raw != null) {
            if (!MONTH_PATTERN.matcher(raw).matches()) {
                throw bad("期间格式错误，应为 YYYY-MM");
            }
            try {
                YearMonth ym = YearMonth.parse(raw);
                if (ym.getYear() < 2000 || ym.getYear() > 2100) {
                    throw bad("期间年份必须在 2000-2100 之间");
                }
                return ym.atDay(1);
            } catch (DateTimeParseException e) {
                throw bad("期间格式错误，应为 YYYY-MM");
            }
        }
        return startDate == null ? null : startDate.withDayOfMonth(1);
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
            if (days.stripTrailingZeros().scale() > 1) throw bad("请假天数最多保留一位小数");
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
                SELECT id, name, department_id, status, position_id, job_level, manager_id, user_id
                FROM org.employee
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

    private int levelValue(Object raw) {
        if (raw == null) {
            return 0;
        }
        String s = String.valueOf(raw).trim().toUpperCase(Locale.ROOT);
        if (s.length() >= 2 && s.charAt(0) == 'P') {
            try {
                return Integer.parseInt(s.substring(1));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private String text(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private String nullableText(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
    }

    private String nullableUpper(Object o) {
        String s = nullableText(o);
        return s == null ? null : s.toUpperCase(Locale.ROOT);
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

    private Long number(Object o, String label) {
        if (o == null || String.valueOf(o).isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o).trim()).longValueExact();
        } catch (Exception e) {
            throw bad(label + "格式错误");
        }
    }

    private Long asLong(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return new BigDecimal(String.valueOf(o).trim()).longValueExact();
        } catch (Exception e) {
            return null;
        }
    }

    private BigDecimal asDecimal(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private LocalDate asLocalDate(Object o) {
        if (o == null) {
            return null;
        }
        try {
            if (o instanceof java.sql.Date d) {
                return d.toLocalDate();
            }
            if (o instanceof LocalDate d) {
                return d;
            }
            if (o instanceof Timestamp t) {
                return t.toLocalDateTime().toLocalDate();
            }
            String s = String.valueOf(o).trim();
            return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            return null;
        }
    }

    private String displayDate(Object o) {
        LocalDate d = asLocalDate(o);
        return d == null ? "未填" : d.toString();
    }

    private String displayNumber(Object o) {
        BigDecimal d = asDecimal(o);
        if (d == null) {
            return "0";
        }
        return d.stripTrailingZeros().scale() < 0
                ? d.setScale(0).toPlainString() : d.stripTrailingZeros().toPlainString();
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        String cleaned = s.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException unprocessable(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
