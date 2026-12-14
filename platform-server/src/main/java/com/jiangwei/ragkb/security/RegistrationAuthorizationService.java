package com.jiangwei.ragkb.security;

import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 新员工账号注册授权：
 * 仅 HR、所属部门负责人、P7 及以上员工可以创建账号。
 */
@Service
@RequiredArgsConstructor
public class RegistrationAuthorizationService {

    private final JdbcTemplate jdbcTemplate;

    public String check(String targetDepartmentCode) {
        if (!StpUtil.isLogin()) {
            return "注册已关闭：仅 HR、部门负责人或 P7 以上员工可创建新员工账号";
        }
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if ("ADMIN".equals(role) || "HR".equals(role)) {
            return null;
        }
        List<Map<String, Object>> employees = jdbcTemplate.queryForList("""
                SELECT e.id, e.job_level, e.department_id, d.code AS dept_code
                FROM org.employee e LEFT JOIN public.md_department d ON d.id = e.department_id
                WHERE e.user_id = ? LIMIT 1
                """, StpUtil.getLoginIdAsLong());
        if (employees.isEmpty()) {
            return "当前登录账号未绑定员工档案，不能注册新员工账号";
        }
        Map<String, Object> employee = employees.get(0);
        String level = String.valueOf(employee.get("job_level"));
        if (level.matches("P[7-9]")) {
            return null;
        }
        if (targetDepartmentCode != null && !targetDepartmentCode.isBlank()) {
            List<Map<String, Object>> leader = jdbcTemplate.queryForList("""
                    SELECT leader_employee_id FROM public.md_department WHERE code = ?
                    """, targetDepartmentCode);
            if (!leader.isEmpty() && leader.get(0).get("leader_employee_id") != null
                    && ((Number) leader.get(0).get("leader_employee_id")).longValue()
                    == ((Number) employee.get("id")).longValue()) {
                return null;
            }
        }
        return "没有注册权限：需要 HR、所属部门负责人或 P7 以上员工";
    }
}
