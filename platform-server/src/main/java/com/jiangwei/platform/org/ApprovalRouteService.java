package com.jiangwei.platform.org;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
 *
 * 审批链 v2：
 * - PROMOTION 按目标岗位/职级动态生成链（P1-P4 / P5-P6 / P7-P8 / P-VP / P-EXEC）；
 * - 股东会决议为虚拟步骤（approverId=null，approverName='股东会'，仅 ADMIN 可代录确认）；
 * - 其他申请类型仍优先读取 org.approval_route 配置。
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

    /**
     * 带目标岗位/职级的解析入口：PROMOTION 走动态晋升链，其余类型保持配置路由解析。
     */
    public List<Map<String, Object>> resolve(String requestType, long employeeId,
                                             String targetJobLevel, Long targetPositionId) {
        if ("PROMOTION".equalsIgnoreCase(requestType)
                && targetJobLevel != null && !targetJobLevel.isBlank()) {
            return resolvePromotion(employeeId, targetJobLevel.trim().toUpperCase(Locale.ROOT), targetPositionId);
        }
        return resolve(requestType, employeeId);
    }

    /**
     * 晋升动态审批链：
     * - P1-P4：直属上级 → 部门主管；
     * - P5-P6：直属上级 → 部门主管 → 管理层（CEO 或明确管理岗）；
     * - P7-P8（非 VP）：直属上级 → 部门主管 → VP/CEO；
     * - 目标岗位 P-VP：CEO → 股东会决议（虚拟步骤）；
     * - 目标岗位 P-EXEC 或目标职级 P9：股东会决议（虚拟步骤）。
     * 仍排除申请人本人、按员工 id 去重，普通节点无可用审批人时跳过。
     */
    public List<Map<String, Object>> resolvePromotion(long employeeId, String targetJobLevel, Long targetPositionId) {
        List<Map<String, Object>> employees = jdbcTemplate.queryForList(
                "SELECT id, name, manager_id, department_id FROM org.employee WHERE id = ?", employeeId);
        if (employees.isEmpty()) {
            return List.of();
        }
        Map<String, Object> employee = employees.get(0);
        String positionCode = null;
        if (targetPositionId != null) {
            List<Map<String, Object>> positions = jdbcTemplate.queryForList(
                    "SELECT code, job_level FROM org.position WHERE id = ?", targetPositionId);
            if (!positions.isEmpty() && positions.get(0).get("code") != null) {
                positionCode = String.valueOf(positions.get(0).get("code")).trim().toUpperCase(Locale.ROOT);
            }
        }
        String level = targetJobLevel == null ? "" : targetJobLevel.trim().toUpperCase(Locale.ROOT);
        List<String> chain = new ArrayList<>();
        if ("P-VP".equals(positionCode)) {
            chain.add("CEO");
            chain.add("SHAREHOLDER");
        } else if ("P-EXEC".equals(positionCode) || "P9".equals(level)) {
            chain.add("SHAREHOLDER");
        } else {
            int lv = levelValue(level);
            chain.add("MANAGER");
            chain.add("DEPT_HEAD");
            if (lv >= 7) {
                chain.add("VP_CEO");
            } else if (lv >= 5) {
                chain.add("MANAGEMENT");
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        // 申请人本人不参与审批（防自批）
        seen.add(employeeId);
        for (String stepType : chain) {
            if ("SHAREHOLDER".equals(stepType)) {
                result.add(shareholderStep());
                continue;
            }
            Long id = resolveEmployee(stepType, employee);
            addCandidate(result, seen, id, stepType);
        }
        return result;
    }

    private Map<String, Object> shareholderStep() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("approverId", null);
        m.put("approverName", "股东会");
        m.put("userId", null);
        m.put("positionName", "股东会决议");
        m.put("stepType", "SHAREHOLDER");
        m.put("stepLabel", stepLabel("SHAREHOLDER"));
        m.put("virtual", true);
        return m;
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
        m.put("stepLabel", stepLabel(stepType));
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
            case "MANAGEMENT" -> managementEmployee();
            case "VP_CEO" -> vpCeoEmployee();
            case "HQ" -> departmentLeaderByCode("HQ");
            default -> null;
        };
    }

    private Long managementEmployee() {
        Long ceo = idByEmployeeNo("E-EXEC-01");
        if (ceo != null) {
            return ceo;
        }
        Long exec = idByPositionCode("P-EXEC");
        return exec != null ? exec : idByPositionCode("P-VP");
    }

    private Long vpCeoEmployee() {
        Long ceo = idByEmployeeNo("E-EXEC-01");
        if (ceo != null) {
            return ceo;
        }
        Long vp = idByPositionCode("P-VP");
        return vp != null ? vp : managementEmployee();
    }

    private Long idByPositionCode(String code) {
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT e.id FROM org.employee e
                JOIN org.position p ON p.id = e.position_id
                JOIN public.sys_user u ON u.id = e.user_id
                WHERE p.code = ? AND COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY e.id LIMIT 1
                """, Long.class, code);
        return ids.isEmpty() ? null : ids.get(0);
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

    private int levelValue(String level) {
        if (level == null || level.length() < 2 || level.charAt(0) != 'P') {
            return 0;
        }
        try {
            return Integer.parseInt(level.substring(1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static String stepLabel(String stepType) {
        if (stepType == null) {
            return "审批";
        }
        return switch (stepType.trim().toUpperCase(Locale.ROOT)) {
            case "MANAGER" -> "直属上级";
            case "DEPT_HEAD", "DEPT" -> "部门主管";
            case "MANAGEMENT" -> "管理层";
            case "VP_CEO" -> "VP/CEO";
            case "CEO" -> "CEO";
            case "SHAREHOLDER" -> "股东会决议";
            case "SHAREHOLDER_CEO" -> "股东会+CEO";
            case "FINANCE" -> "财务主管";
            case "HR" -> "HR";
            case "IT_ADMIN" -> "IT管理员";
            case "HQ" -> "集团总部";
            default -> stepType;
        };
    }
}
