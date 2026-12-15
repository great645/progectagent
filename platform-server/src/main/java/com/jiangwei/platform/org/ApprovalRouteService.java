package com.jiangwei.platform.org;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把审批节点解析成具体员工：直属上级、部门负责人、HR、财务、CEO。
 * 审批中心/ OA 不再只显示“部门主管”，而是显示具体姓名。
 *
 * P0 修复：
 * - 优先使用 org.approval_route_step.approver_employee_id / role_code，缺失时才按原规则解析；
 * - 按员工 id 全局去重（同一审批人不会在链路中出现两次）；
 * - 审批人必须绑定可用账号且在职，否则跳过；无可用审批人时返回空，由建单方阻断；
 * - 申请人本人不会出现在审批链中。
 */
@Service
@RequiredArgsConstructor
public class ApprovalRouteService {

    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> resolve(String requestType, long employeeId) {
        List<Map<String, Object>> employees = jdbcTemplate.queryForList(
                "SELECT id, name, manager_id, department_id FROM org.employee WHERE id = ?", employeeId);
        if (employees.isEmpty()) {
            return List.of();
        }
        Map<String, Object> employee = employees.get(0);
        List<Map<String, Object>> route = jdbcTemplate.queryForList("""
                SELECT id FROM org.approval_route
                WHERE request_type = ? AND status = 'ACTIVE'
                ORDER BY priority, id LIMIT 1
                """, requestType);
        List<Map<String, Object>> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        // 申请人本人不参与审批（防自批）
        seen.add(employeeId);
        if (route.isEmpty()) {
            addCandidate(result, seen, resolveEmployee("MANAGER", employee), "MANAGER");
            return result;
        }
        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT step_no, approver_type, approver_employee_id, role_code
                FROM org.approval_route_step
                WHERE route_id = ? ORDER BY step_no
                """, route.get(0).get("id"));
        for (Map<String, Object> step : steps) {
            String type = String.valueOf(step.get("approver_type"));
            Long id = null;
            if (step.get("approver_employee_id") != null) {
                id = ((Number) step.get("approver_employee_id")).longValue();
            } else {
                String roleKey = step.get("role_code") == null || String.valueOf(step.get("role_code")).isBlank()
                        ? type : String.valueOf(step.get("role_code"));
                id = resolveEmployee(roleKey, employee);
            }
            addCandidate(result, seen, id, type);
        }
        return result;
    }

    private void addCandidate(List<Map<String, Object>> result, Set<Long> seen, Long id, String stepType) {
        if (id == null || seen.contains(id)) {
            return;
        }
        // 审批人必须是在职员工且已绑定账号，避免生成无人可批的节点
        List<Map<String, Object>> people = jdbcTemplate.queryForList("""
                SELECT e.id, e.name, e.user_id, e.department_id,
                       COALESCE(p.name, '员工') AS position_name
                FROM org.employee e
                JOIN public.sys_user u ON u.id = e.user_id
                LEFT JOIN org.position p ON p.id = e.position_id
                WHERE e.id = ? AND COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
                """, id);
        if (people.isEmpty()) {
            return;
        }
        Map<String, Object> person = people.get(0);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("approverId", id);
        m.put("approverName", person.get("name"));
        m.put("userId", person.get("user_id"));
        m.put("positionName", person.get("position_name"));
        m.put("stepType", stepType);
        result.add(m);
        seen.add(id);
    }

    private Long resolveEmployee(String type, Map<String, Object> employee) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case "MANAGER" -> employee.get("manager_id") == null
                    ? null : ((Number) employee.get("manager_id")).longValue();
            case "DEPT_HEAD" -> departmentLeader(employee.get("department_id"));
            case "HR" -> idByEmployeeNoOrDeptLeader("E-HR-01", "HR");
            case "IT_ADMIN" -> idByEmployeeNoOrDeptLeader("E-IT-01", "IT");
            case "FINANCE" -> idByEmployeeNoOrDeptLeader("E-FIN-01", "FIN");
            case "CEO" -> idByEmployeeNoOrDeptLeader("E-EXEC-01", "EXEC");
            case "HQ" -> departmentLeaderByCode("HQ");
            default -> null;
        };
    }

    private Long departmentLeader(Object departmentId) {
        if (departmentId == null) {
            return null;
        }
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT leader_employee_id FROM public.md_department
                WHERE id = ? AND leader_employee_id IS NOT NULL
                """, Long.class, ((Number) departmentId).longValue());
        return ids.isEmpty() ? null : ids.get(0);
    }

    private Long departmentLeaderByCode(String code) {
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT leader_employee_id FROM public.md_department
                WHERE code = ? AND leader_employee_id IS NOT NULL
                """, Long.class, code);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private Long idByEmployeeNoOrDeptLeader(String employeeNo, String departmentCode) {
        Long id = idByEmployeeNo(employeeNo);
        return id != null ? id : departmentLeaderByCode(departmentCode);
    }

    private Long idByEmployeeNo(String employeeNo) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM org.employee WHERE employee_no = ?", Long.class, employeeNo);
        return ids.isEmpty() ? null : ids.get(0);
    }
}
