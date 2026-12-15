package com.jiangwei.ragkb.security;

import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 新员工账号注册授权（D10）：
 * 仅 HR、部门负责人、真实 P7+ 管理岗/专家可以创建账号，且必须绑定在职员工档案。
 *
 * P0 修复：
 * - 目标部门从组织主数据动态校验（支持 HQ 等合法部门），去掉 TECH/ALL 硬编码；
 * - 校验操作人绑定的员工为 ACTIVE 且未离职；
 * - P7+ 按真实岗位映射（employee.job_level 与 position.job_level 同时达到 P7+）；
 * - 部门负责人按 md_department.leader_employee_id（HR/IT/HQ 已回填）；
 * - 未知/无档案账号一律拒绝（fail-closed）。
 */
@Service
@RequiredArgsConstructor
public class RegistrationAuthorizationService {

    private final JdbcTemplate jdbcTemplate;

    public record EmployeeBinding(Long employeeId, String employeeName, String error) {}

    public String check(String targetDepartmentCode) {
        if (!StpUtil.isLogin()) {
            return "注册已关闭：仅 HR、部门负责人或 P7 以上员工可创建新员工账号";
        }
        if (targetDepartmentCode == null || targetDepartmentCode.isBlank()) {
            return "请选择所属部门";
        }
        if (!departmentExists(targetDepartmentCode)) {
            return "目标部门不存在或已停用";
        }
        Object roleObj = StpUtil.getSession().get("role");
        String role = roleObj == null ? "" : String.valueOf(roleObj);
        long loginUserId = StpUtil.getLoginIdAsLong();

        List<Map<String, Object>> employees = jdbcTemplate.queryForList("""
                SELECT e.id, e.job_level, e.status, e.leave_date, e.department_id,
                       d.code AS dept_code, p.job_level AS position_job_level,
                       (SELECT COUNT(*) FROM public.md_department md WHERE md.leader_employee_id = e.id) AS leader_count
                FROM org.employee e
                LEFT JOIN public.md_department d ON d.id = e.department_id
                LEFT JOIN org.position p ON p.id = e.position_id
                WHERE e.user_id = ?
                ORDER BY e.id LIMIT 1
                """, loginUserId);

        Map<String, Object> employee = employees.isEmpty() ? null : employees.get(0);
        if ("ADMIN".equals(role)) {
            return null;
        }
        if ("HR".equals(role)) {
            if (employee != null && !isActiveEmployee(employee)) {
                return "当前 HR 账号绑定的员工已离职或停用，不能注册新员工账号";
            }
            return null;
        }
        if (employee == null) {
            return "当前登录账号未绑定员工档案，不能注册新员工账号";
        }
        if (!isActiveEmployee(employee)) {
            return "当前员工已离职或停用，不能注册新员工账号";
        }
        boolean leader = employee.get("leader_count") != null
                && ((Number) employee.get("leader_count")).longValue() > 0;
        boolean realP7Plus = isP7Plus(employee);
        if (realP7Plus) {
            return null;
        }
        if (leader) {
            // 部门负责人只能给本人负责的部门创建账号（HR/IT/HQ 负责人已由 leader_employee_id 回填）
            List<Long> leaderIds = jdbcTemplate.queryForList("""
                    SELECT leader_employee_id FROM public.md_department WHERE code = ?
                    """, Long.class, targetDepartmentCode);
            if (!leaderIds.isEmpty() && leaderIds.get(0) != null
                    && leaderIds.get(0).longValue() == ((Number) employee.get("id")).longValue()) {
                return null;
            }
        }
        return "没有注册权限：需要 HR、目标部门负责人或真实 P7 以上管理岗/核心专家";
    }

    /** 校验待绑定员工：存在、在职、未绑定其他账号、属于目标部门。 */
    public EmployeeBinding validateEmployeeBinding(Long employeeId, String employeeNo, String targetDepartmentCode) {
        List<Map<String, Object>> rows;
        if (employeeId != null) {
            rows = jdbcTemplate.queryForList("""
                    SELECT e.id, e.employee_no, e.name, e.status, e.leave_date, e.user_id,
                           e.department_id, d.code AS dept_code
                    FROM org.employee e
                    LEFT JOIN public.md_department d ON d.id = e.department_id
                    WHERE e.id = ?
                    """, employeeId);
        } else if (employeeNo != null && !employeeNo.isBlank()) {
            rows = jdbcTemplate.queryForList("""
                    SELECT e.id, e.employee_no, e.name, e.status, e.leave_date, e.user_id,
                           e.department_id, d.code AS dept_code
                    FROM org.employee e
                    LEFT JOIN public.md_department d ON d.id = e.department_id
                    WHERE e.employee_no = ?
                    """, employeeNo.trim());
        } else {
            return new EmployeeBinding(null, null, "必须绑定员工档案（请提供 employeeId 或 employeeNo）");
        }
        if (rows.isEmpty()) {
            return new EmployeeBinding(null, null, "未找到要绑定的员工档案");
        }
        Map<String, Object> employee = rows.get(0);
        if (!isActiveEmployee(employee)) {
            return new EmployeeBinding(null, null, "员工已离职或停用，不能绑定新账号");
        }
        if (employee.get("user_id") != null) {
            return new EmployeeBinding(null, null, "该员工已绑定其他系统账号");
        }
        Object deptCode = employee.get("dept_code");
        if (deptCode == null || !String.valueOf(deptCode).equals(targetDepartmentCode)) {
            return new EmployeeBinding(null, null, "员工不属于所选部门");
        }
        return new EmployeeBinding(((Number) employee.get("id")).longValue(),
                String.valueOf(employee.get("name")), null);
    }

    /** 绑定账号到员工；条件更新防止并发重复绑定。 */
    public boolean bindEmployee(long userId, long employeeId) {
        int updated = jdbcTemplate.update("""
                UPDATE org.employee SET user_id = ?, updated_at = now()
                WHERE id = ? AND (user_id IS NULL OR user_id = ?)
                """, userId, employeeId, userId);
        return updated == 1;
    }

    private boolean departmentExists(String code) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.md_department
                WHERE code = ? AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                """, Integer.class, code);
        return count != null && count > 0;
    }

    private boolean isActiveEmployee(Map<String, Object> employee) {
        String status = employee.get("status") == null ? "" : String.valueOf(employee.get("status"));
        if (!"ACTIVE".equals(status)) {
            return false;
        }
        Object leaveDate = employee.get("leave_date");
        if (leaveDate == null) {
            return true;
        }
        try {
            LocalDate leave = leaveDate instanceof java.sql.Date d
                    ? d.toLocalDate() : LocalDate.parse(String.valueOf(leaveDate).substring(0, 10));
            return !leave.isBefore(LocalDate.now());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isP7Plus(Map<String, Object> employee) {
        int employeeLevel = levelValue(employee.get("job_level"));
        int positionLevel = levelValue(employee.get("position_job_level"));
        return employeeLevel >= 7 && positionLevel >= 7;
    }

    private int levelValue(Object raw) {
        if (raw == null) {
            return 0;
        }
        String s = String.valueOf(raw).trim().toUpperCase();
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
}
