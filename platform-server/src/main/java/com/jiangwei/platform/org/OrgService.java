package com.jiangwei.platform.org;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组织管理基础服务：公司/大区/部门/岗位/职称/员工。
 * P0 先提供可用的组织总览、员工查询和新增/调整；复杂变更审批后续迭代。
 */
@Service
@RequiredArgsConstructor
public class OrgService {

    private final JdbcTemplate jdbcTemplate;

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
        String sql = """
                SELECT e.id, e.employee_no, e.name, e.user_id, e.hire_date, e.leave_date, e.status,
                       e.company_id, e.region_id, e.department_id, e.position_id, e.title_id, e.manager_id,
                       e.email, e.phone, e.job_level, e.employment_type, e.work_location,
                       c.name AS company_name, r.name AS region_name, d.name AS department_name,
                       d.code AS department_code, p.name AS position_name, t.name AS title_name,
                       u.username AS login_name, m.name AS manager_name, m.employee_no AS manager_no
                FROM org.employee e
                LEFT JOIN org.company c ON c.id = e.company_id
                LEFT JOIN org.region r ON r.id = e.region_id
                LEFT JOIN public.md_department d ON d.id = e.department_id
                LEFT JOIN org.position p ON p.id = e.position_id
                LEFT JOIN org.title t ON t.id = e.title_id
                LEFT JOIN public.sys_user u ON u.id = e.user_id
                LEFT JOIN org.employee m ON m.id = e.manager_id
                """;
        if (keyword == null || keyword.isBlank()) {
            return jdbcTemplate.queryForList(sql + " ORDER BY e.id");
        }
        String k = "%" + keyword.trim() + "%";
        return jdbcTemplate.queryForList(sql + """
                 WHERE e.name LIKE ? OR e.employee_no LIKE ? OR d.name LIKE ? OR p.name LIKE ?
                 ORDER BY e.id
                """, k, k, k, k);
    }

    public Map<String, Object> createEmployee(Map<String, Object> body) {
        String employeeNo = text(body.get("employeeNo"));
        String name = text(body.get("name"));
        if (employeeNo.isBlank() || name.isBlank()) {
            throw new IllegalArgumentException("工号和姓名不能为空");
        }
        jdbcTemplate.update("""
                INSERT INTO org.employee
                (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id,
                 manager_id, hire_date, status, email, phone, job_level, employment_type, work_location)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                employeeNo, name, num(body.get("userId")), num(body.get("companyId")),
                num(body.get("regionId")), num(body.get("departmentId")), num(body.get("positionId")),
                num(body.get("titleId")), num(body.get("managerId")), date(body.get("hireDate")),
                body.get("status") == null ? "ACTIVE" : text(body.get("status")),
                body.get("email"), body.get("phone"), body.get("jobLevel"),
                body.get("employmentType") == null ? "FULL_TIME" : text(body.get("employmentType")),
                body.get("workLocation"));
        return employees(employeeNo).stream().findFirst().orElse(Map.of("employeeNo", employeeNo));
    }

    public Map<String, Object> updateEmployee(long id, Map<String, Object> body) {
        jdbcTemplate.update("""
                UPDATE org.employee SET
                    name = COALESCE(?, name),
                    region_id = COALESCE(?, region_id),
                    department_id = COALESCE(?, department_id),
                    position_id = COALESCE(?, position_id),
                    title_id = COALESCE(?, title_id),
                    manager_id = COALESCE(?, manager_id),
                    leave_date = COALESCE(?, leave_date),
                    status = COALESCE(?, status),
                    updated_at = now()
                WHERE id = ?
                """,
                nullableText(body.get("name")), num(body.get("regionId")), num(body.get("departmentId")),
                num(body.get("positionId")), num(body.get("titleId")), num(body.get("managerId")),
                date(body.get("leaveDate")), nullableText(body.get("status")), id);
        return employees(null).stream().filter(x -> String.valueOf(id).equals(String.valueOf(x.get("id"))))
                .findFirst().orElse(Map.of("id", id));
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

    private Long num(Object o) {
        if (o == null || String.valueOf(o).isBlank()) return null;
        return Long.valueOf(String.valueOf(o));
    }

    private LocalDate date(Object o) {
        if (o == null || String.valueOf(o).isBlank()) return null;
        return LocalDate.parse(String.valueOf(o).substring(0, 10));
    }
}
