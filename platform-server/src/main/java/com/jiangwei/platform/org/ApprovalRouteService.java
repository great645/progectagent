package com.jiangwei.platform.org;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把审批节点解析成具体员工：直属上级、部门负责人、HR、财务、CEO。
 * 审批中心/ OA 不再只显示“部门主管”，而是显示具体姓名。
 */
@Service
@RequiredArgsConstructor
public class ApprovalRouteService {

    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> resolve(String requestType, long employeeId) {
        Map<String, Object> employee = jdbcTemplate.queryForMap("""
                SELECT id, name, manager_id, department_id FROM org.employee WHERE id = ?
                """, employeeId);
        List<Map<String, Object>> route = jdbcTemplate.queryForList("""
                SELECT id FROM org.approval_route
                WHERE request_type = ? AND status = 'ACTIVE'
                ORDER BY priority, id LIMIT 1
                """, requestType);
        if (route.isEmpty()) {
            return fallback(employee);
        }
        List<Map<String, Object>> steps = jdbcTemplate.queryForList("""
                SELECT step_no, approver_type FROM org.approval_route_step
                WHERE route_id = ? ORDER BY step_no
                """, route.get(0).get("id"));
        List<Map<String, Object>> result = new ArrayList<>();
        Long previous = null;
        for (Map<String, Object> step : steps) {
            Long id = resolveEmployee(String.valueOf(step.get("approver_type")), employee);
            if (id == null || id.equals(employeeId) || id.equals(previous)) continue;
            Map<String, Object> person = jdbcTemplate.queryForMap("""
                    SELECT e.id, e.name, e.user_id, e.department_id,
                           COALESCE(p.name, '员工') AS position_name
                    FROM org.employee e LEFT JOIN org.position p ON p.id = e.position_id
                    WHERE e.id = ?
                    """, id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("approverId", id);
            m.put("approverName", person.get("name"));
            m.put("userId", person.get("user_id"));
            m.put("positionName", person.get("position_name"));
            m.put("stepType", step.get("approver_type"));
            result.add(m);
            previous = id;
        }
        return result;
    }

    private Long resolveEmployee(String type, Map<String, Object> employee) {
        return switch (type) {
            case "MANAGER" -> employee.get("manager_id") == null ? null : ((Number) employee.get("manager_id")).longValue();
            case "DEPT_HEAD" -> {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                        SELECT leader_employee_id FROM public.md_department WHERE id = ?
                        """, employee.get("department_id"));
                yield rows.isEmpty() || rows.get(0).get("leader_employee_id") == null
                        ? null : ((Number) rows.get(0).get("leader_employee_id")).longValue();
            }
            case "HR" -> idByEmployeeNo("E-HR-01");
            case "IT_ADMIN" -> idByEmployeeNo("E-IT-01");
            case "FINANCE" -> idByEmployeeNo("E-FIN-01");
            case "CEO" -> idByEmployeeNo("E-EXEC-01");
            default -> null;
        };
    }

    private Long idByEmployeeNo(String employeeNo) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM org.employee WHERE employee_no = ?", Long.class, employeeNo);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private List<Map<String, Object>> fallback(Map<String, Object> employee) {
        List<Map<String, Object>> result = new ArrayList<>();
        Long managerId = employee.get("manager_id") == null ? null : ((Number) employee.get("manager_id")).longValue();
        if (managerId != null) {
            Map<String, Object> person = jdbcTemplate.queryForMap(
                    "SELECT id, name, user_id FROM org.employee WHERE id = ?", managerId);
            result.add(Map.of("approverId", managerId, "approverName", person.get("name"),
                    "userId", person.get("user_id") == null ? 0L : person.get("user_id"),
                    "positionName", "直属上级", "stepType", "MANAGER"));
        }
        return result;
    }
}
