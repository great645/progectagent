package com.jiangwei.platform.finance;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

/**
 * 审批链节点解析（无状态工具）：财务主管、管理层、VP/CEO、部门/大区负责人。
 * 统一从 org.employee / public.md_department / public.sys_user 读取，避免各 Workflow 各写一套。
 */
final class ApprovalChainLookup {

    private ApprovalChainLookup() {
    }

    record Approver(Long employeeId, String name, Long userId, String role) {
        boolean present() {
            return employeeId != null;
        }
    }

    static Approver empty() {
        return new Approver(null, null, null, null);
    }

    static Approver financeManager(JdbcTemplate jdbc) {
        return byEmployeeNo(jdbc, "E-FIN-01");
    }

    static Approver ceo(JdbcTemplate jdbc) {
        return byEmployeeNo(jdbc, "E-EXEC-01");
    }

    /** 管理层：优先 CEO(E-EXEC-01)，否则明确管理岗（P-EXEC / P-VP）。 */
    static Approver management(JdbcTemplate jdbc) {
        Approver ceo = ceo(jdbc);
        if (ceo.present()) {
            return ceo;
        }
        Approver exec = byPositionCode(jdbc, "P-EXEC");
        return exec.present() ? exec : byPositionCode(jdbc, "P-VP");
    }

    /** VP/CEO：优先 CEO(E-EXEC-01)，否则 VP 岗位(P-VP)。 */
    static Approver vpCeo(JdbcTemplate jdbc) {
        Approver ceo = ceo(jdbc);
        if (ceo.present()) {
            return ceo;
        }
        Approver vp = byPositionCode(jdbc, "P-VP");
        return vp.present() ? vp : management(jdbc);
    }

    static Approver byEmployeeNo(JdbcTemplate jdbc, String employeeNo) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, name, user_id, status FROM org.employee
                WHERE employee_no = ? AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                ORDER BY id LIMIT 1
                """, employeeNo);
        return toApprover(rows);
    }

    static Approver byEmployeeId(JdbcTemplate jdbc, Long employeeId) {
        if (employeeId == null) {
            return empty();
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, name, user_id, status FROM org.employee
                WHERE id = ? AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                ORDER BY id LIMIT 1
                """, employeeId);
        return toApprover(rows);
    }

    static Approver byPositionCode(JdbcTemplate jdbc, String code) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT e.id, e.name, e.user_id, e.status
                FROM org.employee e
                JOIN org.position p ON p.id = e.position_id
                JOIN public.sys_user u ON u.id = e.user_id
                WHERE p.code = ? AND COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY e.id LIMIT 1
                """, code);
        return toApprover(rows);
    }

    /** 部门主管：md_department.leader_employee_id；缺失时沿上级部门或组织负责人（CEO）回退。 */
    static Approver departmentLeader(JdbcTemplate jdbc, Long departmentId) {
        if (departmentId == null) {
            return empty();
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                WITH RECURSIVE d AS (
                    SELECT id, leader_employee_id, parent_dept_id, 0 AS depth
                    FROM public.md_department WHERE id = ?
                    UNION ALL
                    SELECT p.id, p.leader_employee_id, p.parent_dept_id, d.depth + 1
                    FROM public.md_department p JOIN d ON p.id = d.parent_dept_id
                    WHERE d.depth < 8
                )
                SELECT e.id, e.name, e.user_id, e.status
                FROM d
                JOIN org.employee e ON e.id = d.leader_employee_id
                WHERE COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY d.depth, e.id LIMIT 1
                """, departmentId);
        if (!rows.isEmpty()) {
            return toApprover(rows);
        }
        return ceo(jdbc);
    }

    /**
     * 绩效评级/年终奖的部门（大区）负责人：rep 所属员工部门负责人；
     * 部门负责人缺失时回退到 rep 所在大区的销售经理。
     */
    static Approver deptApproverForRep(JdbcTemplate jdbc, Long repUserId) {
        if (repUserId == null) {
            return empty();
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT e.id, e.name, e.user_id, e.status
                FROM public.sys_user ru
                LEFT JOIN org.employee re ON re.user_id = ru.id
                LEFT JOIN public.md_department d ON d.id = re.department_id
                JOIN org.employee e ON e.id = d.leader_employee_id
                WHERE ru.id = ? AND COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY e.id LIMIT 1
                """, repUserId);
        if (!rows.isEmpty()) {
            return toApprover(rows);
        }
        List<Map<String, Object>> fallback = jdbc.queryForList("""
                SELECT e.id, e.name, e.user_id, e.status
                FROM public.sys_user ru
                LEFT JOIN org.employee re ON re.user_id = ru.id
                JOIN public.sys_user se ON se.region_id = COALESCE(ru.region_id, re.region_id)
                JOIN org.employee e ON e.user_id = se.id
                WHERE ru.id = ? AND se.role = 'SALES_MANAGER'
                  AND COALESCE(e.status, 'ACTIVE') = 'ACTIVE' AND e.id <> re.id
                ORDER BY e.id LIMIT 1
                """, repUserId);
        return toApprover(fallback);
    }

    static Approver byUserId(JdbcTemplate jdbc, Long userId) {
        if (userId == null) {
            return empty();
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, name, user_id, status FROM org.employee
                WHERE user_id = ? AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                ORDER BY id LIMIT 1
                """, userId);
        return toApprover(rows);
    }

    private static Approver toApprover(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return empty();
        }
        Map<String, Object> r = rows.get(0);
        Long id = asLong(r.get("id"));
        Long userId = asLong(r.get("user_id"));
        String name = r.get("name") == null ? null : String.valueOf(r.get("name"));
        return new Approver(id, name, userId, null);
    }

    static Long asLong(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
