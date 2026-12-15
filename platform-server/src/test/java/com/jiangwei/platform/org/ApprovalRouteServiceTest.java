package com.jiangwei.platform.org;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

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
}
