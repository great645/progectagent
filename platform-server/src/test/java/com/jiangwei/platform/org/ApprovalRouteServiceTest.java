package com.jiangwei.platform.org;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ApprovalRouteService P0：配置优先/全局去重/账号校验")
class ApprovalRouteServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private ApprovalRouteService service;

    private Map<String, Object> employee() {
        return Map.of("id", 10L, "name", "小A", "manager_id", 9L, "department_id", 5L);
    }

    @Test
    @DisplayName("按员工 id 全局去重，CEO 不会重复出现")
    void dedupByEmployeeId() {
        List<Map<String, Object>> steps = List.of(
                Map.of("step_no", 1, "approver_type", "MANAGER"),
                Map.of("step_no", 2, "approver_type", "DEPT_HEAD"),
                Map.of("step_no", 3, "approver_type", "HR"),
                Map.of("step_no", 4, "approver_type", "FINANCE"),
                Map.of("step_no", 5, "approver_type", "CEO"));
        // MANAGER=9，DEPT_HEAD 部门 5 负责人=9（重复），HR=20，FINANCE=20（重复），CEO=9（重复）
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(employee()))
                .thenReturn(List.of(Map.of("id", 1L)))
                .thenReturn(steps)
                .thenReturn(List.of(Map.of("id", 9L, "name", "刘建国", "user_id", 22L, "position_name", "总经理")))
                .thenReturn(List.of(Map.of("id", 20L, "name", "陈静", "user_id", 20L, "position_name", "部门负责人")));
        when(jdbcTemplate.queryForList(contains("SELECT leader_employee_id FROM public.md_department"),
                eq(Long.class), any(Object[].class))).thenReturn(List.of(9L));
        when(jdbcTemplate.queryForList(contains("SELECT id FROM org.employee WHERE employee_no"),
                eq(Long.class), any(Object[].class)))
                .thenReturn(List.of(20L), List.of(20L), List.of(9L));

        List<Map<String, Object>> route = service.resolve("PROMOTION", 10L);
        assertEquals(2, route.size());
        assertEquals(9L, route.get(0).get("approverId"));
        assertEquals(20L, route.get(1).get("approverId"));
    }

    @Test
    @DisplayName("配置 approver_employee_id 优先于角色解析")
    void configuredApproverWins() {
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(employee()))
                .thenReturn(List.of(Map.of("id", 1L)))
                .thenReturn(List.of(Map.of("step_no", 1, "approver_type", "HR",
                        "approver_employee_id", 30L, "role_code", "HR")))
                .thenReturn(List.of(Map.of("id", 30L, "name", "王敏", "user_id", 30L, "position_name", "部门负责人")));

        List<Map<String, Object>> route = service.resolve("LEAVE", 10L);
        assertEquals(1, route.size());
        assertEquals(30L, route.get(0).get("approverId"));
        assertEquals("HR", route.get(0).get("stepType"));
    }

    @Test
    @DisplayName("未绑定账号的审批人被跳过，无可用审批人时返回空")
    void skipUnboundAndReturnEmpty() {
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(employee()))
                .thenReturn(List.of(Map.of("id", 1L)))
                .thenReturn(List.of(Map.of("step_no", 1, "approver_type", "MANAGER")))
                .thenReturn(List.of());

        assertTrue(service.resolve("LEAVE", 10L).isEmpty());
    }

    @Test
    @DisplayName("未配置路由时回退直属上级")
    void fallbackManager() {
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(employee()))
                .thenReturn(List.of())
                .thenReturn(List.of(Map.of("id", 9L, "name", "刘建国", "user_id", 22L, "position_name", "总经理")));

        List<Map<String, Object>> route = service.resolve("OTHER", 10L);
        assertEquals(1, route.size());
        assertEquals("MANAGER", route.get(0).get("stepType"));
    }

    // ------------------------------------------------------------------ 晋升动态审批链

    private void stubPromotionDb(String positionCode, Long managerId, Long deptLeaderId, Long ceoId,
                                 Map<Long, String> approvers) {
        Map<String, Object> emp = new HashMap<>();
        emp.put("id", 10L);
        emp.put("name", "小A");
        emp.put("manager_id", managerId);
        emp.put("department_id", 5L);
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            Object[] args = inv.getArguments();
            Object firstArg = args.length > 1 ? args[1] : null;
            if (sql.contains("FROM org.employee WHERE id = ?")) {
                return List.of(emp);
            }
            if (sql.contains("FROM org.position WHERE id = ?")) {
                return positionCode == null ? List.of()
                        : List.of(Map.of("code", positionCode, "job_level", "P8"));
            }
            if (sql.contains("SELECT leader_employee_id FROM public.md_department")) {
                return deptLeaderId == null ? List.of() : List.of(deptLeaderId);
            }
            if (sql.contains("WHERE employee_no = ?")) {
                if ("E-EXEC-01".equals(firstArg) && ceoId != null) return List.of(ceoId);
                return List.of();
            }
            if (sql.contains("WHERE e.id = ? AND COALESCE(e.status")) {
                Long id = firstArg instanceof Number n ? n.longValue() : null;
                if (id != null && approvers.containsKey(id)) {
                    return List.of(Map.of("id", id, "name", approvers.get(id), "user_id", 100L + id));
                }
                return List.of();
            }
            if (sql.contains("JOIN public.sys_user") || sql.contains("FROM org.employee e")) {
                return List.of();
            }
            return List.of();
        });
        // JdbcTemplate.queryForList(sql, Long.class, arg) 重载（部门负责人/工号查询）
        when(jdbcTemplate.queryForList(anyString(), any(Class.class), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            Object arg = inv.getArguments().length > 2 ? inv.getArguments()[2] : null;
            if (sql.contains("SELECT leader_employee_id FROM public.md_department")) {
                return deptLeaderId == null ? List.of() : List.of(deptLeaderId);
            }
            if (sql.contains("WHERE employee_no = ?")) {
                if ("E-EXEC-01".equals(arg) && ceoId != null) return List.of(ceoId);
                return List.of();
            }
            return List.of();
        });
    }

    @Test
    @DisplayName("P4 晋升：直属上级 + 部门主管")
    void promotionP4ManagerAndDeptHead() {
        stubPromotionDb("P-SALES-REP", 9L, 3L, 22L, Map.of(9L, "刘建国", 3L, "李明", 22L, "CEO"));
        List<Map<String, Object>> route = service.resolve("PROMOTION", 10L, "P4", 6L);
        assertEquals(2, route.size());
        assertEquals("MANAGER", route.get(0).get("stepType"));
        assertEquals("直属上级", route.get(0).get("stepLabel"));
        assertEquals(9L, route.get(0).get("approverId"));
        assertEquals("DEPT_HEAD", route.get(1).get("stepType"));
        assertEquals("部门主管", route.get(1).get("stepLabel"));
        assertEquals(3L, route.get(1).get("approverId"));
    }

    @Test
    @DisplayName("P6 晋升：直属上级 + 部门主管 + 管理层(CEO)")
    void promotionP6AddsManagement() {
        stubPromotionDb("P-IT-MGR", 9L, 3L, 22L, Map.of(9L, "刘建国", 3L, "李明", 22L, "CEO"));
        List<Map<String, Object>> route = service.resolve("PROMOTION", 10L, "P6", 10L);
        assertEquals(3, route.size());
        assertEquals("MANAGER", route.get(0).get("stepType"));
        assertEquals("DEPT_HEAD", route.get(1).get("stepType"));
        assertEquals("MANAGEMENT", route.get(2).get("stepType"));
        assertEquals(22L, route.get(2).get("approverId"));
    }

    @Test
    @DisplayName("P7 晋升非 VP：直属上级 + 部门主管 + VP/CEO，且与直属/部门去重")
    void promotionP7DedupsVpCeo() {
        stubPromotionDb("P-DEPT-HEAD", 22L, 3L, 22L, Map.of(22L, "CEO", 3L, "李明"));
        List<Map<String, Object>> route = service.resolve("PROMOTION", 10L, "P7", 9L);
        assertEquals(2, route.size());
        assertEquals(22L, route.get(0).get("approverId"));
        assertEquals("DEPT_HEAD", route.get(1).get("stepType"));
        assertTrue(route.stream().noneMatch(s -> "VP_CEO".equals(s.get("stepType"))));
    }

    @Test
    @DisplayName("目标岗位 P-VP：CEO + 股东会虚拟步骤（approverId 为空）")
    void promotionVpTargetChain() {
        stubPromotionDb("P-VP", 9L, 3L, 22L, Map.of(9L, "刘建国", 3L, "李明", 22L, "CEO"));
        List<Map<String, Object>> route = service.resolve("PROMOTION", 10L, "P8", 8L);
        assertEquals(2, route.size());
        assertEquals("CEO", route.get(0).get("stepType"));
        assertEquals(22L, route.get(0).get("approverId"));
        Map<String, Object> shareholder = route.get(1);
        assertEquals("SHAREHOLDER", shareholder.get("stepType"));
        assertEquals("股东会决议", shareholder.get("stepLabel"));
        assertEquals("股东会", shareholder.get("approverName"));
        assertEquals(null, shareholder.get("approverId"));
        assertEquals(Boolean.TRUE, shareholder.get("virtual"));
        assertTrue(route.stream().noneMatch(s -> "MANAGER".equals(s.get("stepType"))));
    }

    @Test
    @DisplayName("目标岗位 P-EXEC / P9：仅股东会虚拟步骤")
    void promotionExecOnlyShareholder() {
        stubPromotionDb("P-EXEC", 9L, 3L, 22L, Map.of(9L, "刘建国", 3L, "李明", 22L, "CEO"));
        List<Map<String, Object>> route = service.resolve("PROMOTION", 10L, "P9", 7L);
        assertEquals(1, route.size());
        assertEquals("SHAREHOLDER", route.get(0).get("stepType"));
        assertEquals("股东会", route.get(0).get("approverName"));
        assertEquals(null, route.get(0).get("approverId"));
    }

    @Test
    @DisplayName("普通节点无可用审批人时返回空，由建单方阻断")
    void promotionWithoutApproverReturnsEmpty() {
        stubPromotionDb("P-SALES-REP", null, null, 22L, Map.of());
        assertTrue(service.resolve("PROMOTION", 10L, "P4", 6L).isEmpty());
    }
}
