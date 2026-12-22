package com.jiangwei.platform.org;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 组织管理基础服务：公司/大区/部门/岗位/职称/员工。
 * 员工新增/更新：事务 + 引用校验 + 工号唯一 + 直属上级环检测 + 审计。
 */
@Service
@RequiredArgsConstructor
public class OrgService {

    private static final Set<String> EMPLOYEE_STATUSES = Set.of("ACTIVE", "INACTIVE", "LEFT", "RESIGNED");

    private static final String EMPLOYEE_SELECT = """
            SELECT e.id, e.employee_no, e.name, e.user_id, e.hire_date, e.leave_date, e.status,
                   e.company_id, e.region_id, e.department_id, e.position_id, e.title_id, e.manager_id,
                   e.email, e.phone, e.job_level, e.employment_type, e.work_location,
                   c.name AS company_name, r.name AS region_name, d.name AS department_name,
                   d.code AS department_code, p.name AS position_name, t.name AS title_name,
                   u.username AS login_name, u.department_id AS account_department_code, m.name AS manager_name, m.employee_no AS manager_no
            FROM org.employee e
            LEFT JOIN org.company c ON c.id = e.company_id
            LEFT JOIN org.region r ON r.id = e.region_id
            LEFT JOIN public.md_department d ON d.id = e.department_id
            LEFT JOIN org.position p ON p.id = e.position_id
            LEFT JOIN org.title t ON t.id = e.title_id
            LEFT JOIN public.sys_user u ON u.id = e.user_id
            LEFT JOIN org.employee m ON m.id = e.manager_id
            """;

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("company", jdbcTemplate.queryForList("""
                SELECT id, code, name, legal_name, status FROM org.company ORDER BY id
                """));
        result.put("regions", jdbcTemplate.queryForList("""
                SELECT r.id, r.company_id, r.parent_id, r.code, r.name, r.region_type, r.status,
                       c.name AS company_name
                FROM org.region r LEFT JOIN org.company c ON c.id = r.company_id
                ORDER BY r.id
                """));
        result.put("departments", jdbcTemplate.queryForList("""
                SELECT d.id, d.code, d.name, d.type, d.manager, d.cost_center, d.headcount,
                       d.company_id, d.region_id, d.parent_dept_id, d.org_level, d.profit_center_code,
                       d.leader_employee_id, d.status, d.description, d.sort_no,
                       c.name AS company_name, r.name AS region_name,
                       le.name AS leader_name, le.employee_no AS leader_no
                FROM public.md_department d
                LEFT JOIN org.company c ON c.id = d.company_id
                LEFT JOIN org.region r ON r.id = d.region_id
                LEFT JOIN org.employee le ON le.id = d.leader_employee_id
                ORDER BY d.org_level, d.sort_no, d.id
                """));
        result.put("positions", jdbcTemplate.queryForList("""
                SELECT id, code, name, job_level, status FROM org.position ORDER BY id
                """));
        result.put("titles", jdbcTemplate.queryForList("""
                SELECT id, code, name, title_type, license_required, status FROM org.title ORDER BY id
                """));
        result.put("employees", employees(null));
        result.put("counts", Map.of(
                "companies", count("org.company"),
                "regions", count("org.region"),
                "departments", count("public.md_department"),
                "positions", count("org.position"),
                "titles", count("org.title"),
                "employees", count("org.employee"),
                "managers", jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM public.md_department WHERE leader_employee_id IS NOT NULL", Long.class),
                "activeEmployees", jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM org.employee WHERE status = 'ACTIVE'", Long.class)
        ));
        return result;
    }

    public List<Map<String, Object>> employees(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return jdbcTemplate.queryForList(EMPLOYEE_SELECT + " ORDER BY e.id");
        }
        String k = "%" + keyword.trim() + "%";
        return jdbcTemplate.queryForList(EMPLOYEE_SELECT + """
                 WHERE e.name LIKE ? OR e.employee_no LIKE ? OR d.name LIKE ? OR p.name LIKE ?
                 ORDER BY e.id
                """, k, k, k, k);
    }

    public Map<String, Object> employeeById(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(EMPLOYEE_SELECT + " WHERE e.id = ?", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "员工不存在");
        }
        return rows.get(0);
    }

    @Transactional
    public Map<String, Object> createEmployee(Map<String, Object> body) {
        if (body == null) {
            throw bad("请求体不能为空");
        }
        String employeeNo = text(body.get("employeeNo"));
        String name = text(body.get("name"));
        if (employeeNo.isBlank() || name.isBlank()) {
            throw bad("工号和姓名不能为空");
        }
        Integer dup = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM org.employee WHERE employee_no = ?", Integer.class, employeeNo);
        if (dup != null && dup > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工号已存在");
        }
        String status = body.get("status") == null || text(body.get("status")).isBlank()
                ? "ACTIVE" : normalizeStatus(body.get("status"));
        LocalDate hireDate = date(body.get("hireDate"), "入职日期");
        LocalDate leaveDate = date(body.get("leaveDate"), "离职日期");
        validateLeaveDates(hireDate, leaveDate, status);

        Long companyId = num(body.get("companyId"), "公司");
        Long regionId = num(body.get("regionId"), "大区");
        Long departmentId = num(body.get("departmentId"), "部门");
        if (departmentId == null) throw bad("请选择员工所属部门");
        Long positionId = num(body.get("positionId"), "岗位");
        Long titleId = num(body.get("titleId"), "职称");
        validateReference("org.company", companyId, "公司");
        validateReference("org.region", regionId, "大区");
        validateReference("public.md_department", departmentId, "部门");
        validateReference("org.position", positionId, "岗位");
        validateReference("org.title", titleId, "职称");

        Long managerId = num(body.get("managerId"), "直属上级");
        if (managerId != null) {
            validateEmployeeExists(managerId);
        }
        Long userId = num(body.get("userId"), "系统账号");
        if (userId != null) {
            throw bad("请先建立员工档案，再核对部门和姓名绑定现有账号");
        }

        String jobLevel = nullableText(body.get("jobLevel"));
        if (jobLevel == null && positionId != null) {
            jobLevel = positionJobLevel(positionId);
        }
        String employmentType = nullableText(body.get("employmentType"));
        if (employmentType == null) {
            employmentType = "FULL_TIME";
        }

        try {
            jdbcTemplate.update("""
                    INSERT INTO org.employee
                    (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id,
                     manager_id, hire_date, leave_date, status, email, phone, job_level, employment_type, work_location)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    employeeNo, name, userId, companyId, regionId, departmentId, positionId, titleId,
                    managerId, hireDate, leaveDate, status,
                    nullableText(body.get("email")), nullableText(body.get("phone")), jobLevel,
                    employmentType, nullableText(body.get("workLocation")));
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工号或账号绑定冲突，请检查后重试");
        }
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM org.employee WHERE employee_no = ?", Long.class, employeeNo);
        auditLogService.logStrict("ORG_EMPLOYEE_CREATE", "org.employee", id,
                "新增员工 " + employeeNo + " " + name);
        return employeeById(id);
    }

    public Map<String, Object> impact(long id) {
        var rows = jdbcTemplate.queryForList("""
                SELECT e.employee_no, e.xmin::text AS version, e.user_id IS NOT NULL AS linked,
                  (SELECT count(*) FROM oa.request r WHERE r.status='PENDING' AND
                     (r.applicant_employee_id=e.id OR r.applicant_id=e.user_id OR EXISTS
                      (SELECT 1 FROM oa.request_step s WHERE s.request_id=r.id
                       AND s.approver_id=e.id AND s.status='PENDING'))) AS approvals,
                  (SELECT count(*) FROM fin.payroll_adjustment a WHERE a.status LIKE 'PENDING%'
                     AND (a.employee_id=e.id OR (a.direct_approver_employee_id=e.id AND a.status='PENDING_DIRECT_MANAGER')
                       OR (a.dept_approver_employee_id=e.id AND a.status IN ('PENDING_DIRECT_MANAGER','PENDING_DEPT_MANAGER')))) AS payroll,
                  (SELECT count(*) FROM org.employee d WHERE d.manager_id=e.id AND d.status='ACTIVE') AS reports,
                  (SELECT count(*) FROM public.md_department d WHERE d.leader_employee_id=e.id) AS departments,
                  (SELECT count(*) FROM org.approval_route_step s JOIN org.approval_route r ON r.id=s.route_id
                    WHERE s.approver_employee_id=e.id AND r.status='ACTIVE') AS routes,
                  (SELECT count(*) FROM sales.customer_assignment a WHERE a.rep_id=e.user_id
                     AND (a.effective_to IS NULL OR a.effective_to>=CURRENT_DATE)) AS customers
                FROM org.employee e WHERE e.id=?
                """, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "员工不存在");
        return rows.getFirst();
    }

    private void checkMovement(long id, Map<String,Object> existing, Map<String,Object> sets, Map<String,Object> body) {
        var changed = sets.keySet().stream().filter(k -> !java.util.Objects.equals(existing.get(k), sets.get(k))).toList();
        boolean move = changed.stream().anyMatch(Set.of("department_id","position_id","region_id","company_id",
                "status","leave_date")::contains);
        if (!move && !changed.contains("manager_id")) return;
        var state = impact(id);
        if (body.containsKey("version") && !state.get("version").equals(body.get("version")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "员工档案已变化，请刷新后核对");
        if ((long)state.get("approvals")>0 || (long)state.get("payroll")>0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请原审批人及财务先办结在途审批，历史审批人保持不变");
        if (move && ((long)state.get("reports")>0 || (long)state.get("departments")>0 || (long)state.get("routes")>0))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请 HR 先核对并交接下属、部门负责人和固定审批节点");
        if (move && (long)state.get("customers")>0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请销售负责人先核对当前和预约客户归属并完成交接");
        if (move && Boolean.TRUE.equals(state.get("linked")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请业务负责人确认异动账号规则，由平台管理员核对权限后办理");
        if (text(body.get("reason")).isBlank() || text(body.get("reason")).length()>200) throw bad("请填写异动原因（200 字内）");
    }

    @Transactional
    public Map<String, Object> updateEmployee(long id, Map<String, Object> body) {
        if (body == null) {
            throw bad("请求体不能为空");
        }
        List<Map<String, Object>> existingRows = jdbcTemplate.queryForList(
                "SELECT * FROM org.employee WHERE id = ? FOR UPDATE", id);
        if (existingRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "员工不存在");
        }
        Map<String, Object> existing = existingRows.get(0);
        Map<String, Object> sets = new LinkedHashMap<>();
        List<Object> params = new ArrayList<>();

        if (body.containsKey("employeeNo")) {
            String employeeNo = text(body.get("employeeNo"));
            if (employeeNo.isBlank()) {
                throw bad("工号不能为空");
            }
            Integer dup = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM org.employee WHERE employee_no = ? AND id <> ?",
                    Integer.class, employeeNo, id);
            if (dup != null && dup > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工号已存在");
            }
            addSet(sets, params, "employee_no", employeeNo);
        }
        if (body.containsKey("name")) {
            String name = text(body.get("name"));
            if (name.isBlank()) {
                throw bad("姓名不能为空");
            }
            addSet(sets, params, "name", name);
        }
        if (body.containsKey("userId")) {
            Long userId = num(body.get("userId"), "系统账号");
            if (body.size() != 1 || userId == null || existing.get("user_id") != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "仅可单独绑定未关联的账号，不能在此解绑或替换");
            }
            var locked = jdbcTemplate.queryForList("SELECT id FROM public.sys_user WHERE id = ? FOR UPDATE", Long.class, userId);
            if (locked.isEmpty() || availableAccounts(id).stream().noneMatch(a -> userId.equals(((Number) a.get("id")).longValue()))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "账号已绑定或姓名、在职状态、所属部门不匹配，请重新核对");
            }
            addSet(sets, params, "user_id", userId);
        }
        if (body.containsKey("companyId")) {
            Long companyId = num(body.get("companyId"), "公司");
            validateReference("org.company", companyId, "公司");
            addSet(sets, params, "company_id", companyId);
        }
        if (body.containsKey("regionId")) {
            Long regionId = num(body.get("regionId"), "大区");
            validateReference("org.region", regionId, "大区");
            addSet(sets, params, "region_id", regionId);
        }
        if (body.containsKey("departmentId")) {
            Long departmentId = num(body.get("departmentId"), "部门");
            if (departmentId == null) throw bad("请选择员工所属部门");
            validateReference("public.md_department", departmentId, "部门");
            addSet(sets, params, "department_id", departmentId);
        }
        if (body.containsKey("positionId")) {
            Long positionId = num(body.get("positionId"), "岗位");
            validateReference("org.position", positionId, "岗位");
            addSet(sets, params, "position_id", positionId);
            if (!body.containsKey("jobLevel") && positionId != null) {
                addSet(sets, params, "job_level", positionJobLevel(positionId));
            }
        }
        if (body.containsKey("titleId")) {
            Long titleId = num(body.get("titleId"), "职称");
            validateReference("org.title", titleId, "职称");
            addSet(sets, params, "title_id", titleId);
        }
        if (body.containsKey("managerId")) {
            Long managerId = num(body.get("managerId"), "直属上级");
            if (managerId != null) {
                if (managerId == id) {
                    throw bad("直属上级不能是本人");
                }
                validateEmployeeExists(managerId);
                ensureNoManagerCycle(id, managerId);
            }
            addSet(sets, params, "manager_id", managerId);
        }
        if (body.containsKey("hireDate")) {
            addSet(sets, params, "hire_date", date(body.get("hireDate"), "入职日期"));
        }
        if (body.containsKey("leaveDate")) {
            addSet(sets, params, "leave_date", date(body.get("leaveDate"), "离职日期"));
        }
        if (body.containsKey("status")) {
            String status = normalizeStatus(body.get("status"));
            addSet(sets, params, "status", status);
        }
        if (body.containsKey("email")) {
            addSet(sets, params, "email", nullableText(body.get("email")));
        }
        if (body.containsKey("phone")) {
            addSet(sets, params, "phone", nullableText(body.get("phone")));
        }
        if (body.containsKey("jobLevel")) {
            addSet(sets, params, "job_level", nullableText(body.get("jobLevel")));
        }
        if (body.containsKey("employmentType")) {
            addSet(sets, params, "employment_type", nullableText(body.get("employmentType")));
        }
        if (body.containsKey("workLocation")) {
            addSet(sets, params, "work_location", nullableText(body.get("workLocation")));
        }

        if (sets.isEmpty()) {
            throw bad("没有可更新的字段");
        }

        // 合并后校验状态与日期
        String finalStatus = sets.containsKey("status")
                ? String.valueOf(sets.get("status"))
                : (existing.get("status") == null ? "ACTIVE" : String.valueOf(existing.get("status")));
        normalizeStatus(finalStatus);
        LocalDate finalHire = sets.containsKey("hire_date")
                ? (LocalDate) sets.get("hire_date") : toDate(existing.get("hire_date"));
        LocalDate finalLeave = sets.containsKey("leave_date")
                ? (LocalDate) sets.get("leave_date") : toDate(existing.get("leave_date"));
        validateLeaveDates(finalHire, finalLeave, finalStatus);

        checkMovement(id, existing, sets, body);
        StringBuilder sql = new StringBuilder("UPDATE org.employee SET ");
        int idx = 0;
        for (String column : sets.keySet()) {
            if (idx++ > 0) {
                sql.append(", ");
            }
            sql.append(column).append(" = ?");
            params.add(sets.get(column));
        }
        sql.append(", updated_at = now() WHERE id = ?");
        params.add(id);
        int updated;
        try {
            updated = jdbcTemplate.update(sql.toString(), params.toArray());
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工号或账号绑定冲突，请检查后重试");
        }
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "员工更新失败，请刷新后重试");
        }
        if (sets.containsKey("user_id")) {
            auditLogService.logStrict("ORG_ACCOUNT_BIND", "org.employee", id,
                    Map.of("message", "首次绑定系统账号 " + existing.get("employee_no"), "accountId", sets.get("user_id")));
        }
        if (!sets.containsKey("user_id")) {
            var before = new LinkedHashMap<String,Object>();
            var after = new LinkedHashMap<String,Object>();
            for (String key : sets.keySet()) {
                if (java.util.Objects.equals(existing.get(key), sets.get(key))) continue;
                boolean sensitive = Set.of("email","phone","work_location","name").contains(key);
                before.put(key, sensitive ? "已隐藏" : existing.get(key));
                after.put(key, sensitive ? "已隐藏" : sets.get(key));
            }
            if (!after.isEmpty()) auditLogService.logStrict("ORG_EMPLOYEE_UPDATE", "org.employee", id,
                    Map.of("employeeNo",existing.get("employee_no"),"before",before,"after",after,"reason",text(body.get("reason"))));
        }
        return employeeById(id);
    }

    private void addSet(Map<String, Object> sets, List<Object> params, String column, Object value) {
        sets.put(column, value);
    }

    private void validateReference(String table, Long id, String label) {
        if (id == null) {
            return;
        }
        Integer c = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE id = ?", Integer.class, id);
        if (c == null || c == 0) {
            throw bad(label + "不存在");
        }
    }

    private void validateEmployeeExists(Long id) {
        Integer c = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM org.employee WHERE id = ? AND status = 'ACTIVE' "
                        + "AND (leave_date IS NULL OR leave_date > CURRENT_DATE)", Integer.class, id);
        if (c == null || c == 0) {
            throw bad("请选择在职的直属上级");
        }
    }

    public List<Map<String, Object>> availableAccounts(long employeeId) {
        return jdbcTemplate.queryForList("""
                SELECT u.id, u.username, u.display_name, d.name AS department_name
                FROM org.employee e JOIN public.md_department d ON d.id = e.department_id
                JOIN public.sys_user u ON u.department_id = d.code AND btrim(u.display_name) = btrim(e.name)
                WHERE e.id = ? AND e.user_id IS NULL AND e.status = 'ACTIVE'
                  AND (e.leave_date IS NULL OR e.leave_date > CURRENT_DATE)
                  AND COALESCE(d.status, 'ACTIVE') = 'ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM org.employee other WHERE other.user_id = u.id)
                ORDER BY u.username
                """, employeeId);
    }

    public List<Map<String, Object>> promotions(long employeeId) {
        return jdbcTemplate.queryForList("""
                SELECT r.request_no, r.finished_at, c.before_job_level, c.after_job_level,
                       p.name AS before_position, q.name AS after_position
                FROM org.employee_change c JOIN oa.request r ON r.id = c.source_id
                LEFT JOIN org.position p ON p.id = c.before_position_id
                LEFT JOIN org.position q ON q.id = c.after_position_id
                WHERE c.employee_id = ? AND c.change_type = 'PROMOTION' AND c.source_type = 'OA'
                ORDER BY c.id DESC
                """, employeeId);
    }

    private void ensureNoManagerCycle(long employeeId, long managerId) {
        Set<Long> visited = new HashSet<>();
        Long current = managerId;
        while (current != null) {
            if (current == employeeId) {
                throw bad("直属上级关系存在环");
            }
            if (!visited.add(current)) {
                throw bad("直属上级关系存在环");
            }
            List<Long> next = jdbcTemplate.queryForList(
                    "SELECT manager_id FROM org.employee WHERE id = ?", Long.class, current);
            if (next.isEmpty() || next.get(0) == null) {
                break;
            }
            current = next.get(0);
        }
    }

    private String positionJobLevel(Long positionId) {
        List<String> levels = jdbcTemplate.queryForList(
                "SELECT job_level FROM org.position WHERE id = ?", String.class, positionId);
        return levels.isEmpty() ? null : levels.get(0);
    }

    private String normalizeStatus(Object raw) {
        String status = text(raw).toUpperCase(Locale.ROOT);
        if (!EMPLOYEE_STATUSES.contains(status)) {
            throw bad("员工状态不合法，仅支持 ACTIVE/INACTIVE/LEFT/RESIGNED");
        }
        return status;
    }

    private void validateLeaveDates(LocalDate hireDate, LocalDate leaveDate, String status) {
        if (leaveDate != null && hireDate != null && leaveDate.isBefore(hireDate)) {
            throw bad("离职日期不能早于入职日期");
        }
        if ("ACTIVE".equals(status) && leaveDate != null && leaveDate.isBefore(LocalDate.now())) {
            throw bad("在职员工不能设置已过去的离职日期");
        }
    }

    private long count(String table) {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return n == null ? 0 : n;
    }

    private String text(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private String nullableText(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
    }

    private Long num(Object o, String label) {
        if (o == null || String.valueOf(o).isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o).trim()).longValueExact();
        } catch (Exception e) {
            throw bad(label + "ID 格式错误");
        }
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

    private LocalDate toDate(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        if (o instanceof LocalDate d) {
            return d;
        }
        return LocalDate.parse(String.valueOf(o).substring(0, 10));
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
