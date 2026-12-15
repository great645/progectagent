package com.jiangwei.ragkb.security;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RegistrationAuthorizationService P0：D10 注册授权/在职/动态部门/员工绑定")
class RegistrationAuthorizationServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private RegistrationAuthorizationService service;

    private SaSession session(String role) {
        SaSession session = mock(SaSession.class);
        when(session.get("role")).thenReturn(role);
        return session;
    }

    private Map<String, Object> employee(String jobLevel, String positionLevel, long leaderCount, String status) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", 5L);
        m.put("job_level", jobLevel);
        m.put("position_job_level", positionLevel);
        m.put("leader_count", leaderCount);
        m.put("status", status);
        m.put("leave_date", null);
        m.put("department_id", 2L);
        m.put("dept_code", "HR");
        return m;
    }

    @Test
    @DisplayName("未登录 fail-closed")
    void anonymousDenied() {
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(false);
            String msg = service.check("HR");
            assertNotNull(msg);
            assertTrue(msg.contains("注册已关闭"));
        }
    }

    @Test
    @DisplayName("目标部门不存在 → 拒绝（动态校验，无 TECH/ALL 白名单）")
    void unknownDepartmentDenied() {
        when(jdbcTemplate.queryForObject(contains("FROM public.md_department"),
                eq(Integer.class), any(Object[].class))).thenReturn(0);
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            String msg = service.check("TECH");
            assertNotNull(msg);
            assertTrue(msg.contains("部门"));
        }
    }

    @Test
    @DisplayName("HR（在职）可注册")
    void hrAllowed() {
        when(jdbcTemplate.queryForObject(contains("FROM public.md_department"),
                eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("leader_count"), any(Object[].class)))
                .thenReturn(List.of(employee("P5", "P4", 0, "ACTIVE")));
        SaSession session = session("HR");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            assertNull(service.check("HR"));
        }
    }

    @Test
    @DisplayName("普通 P6 员工无注册权限")
    void ordinaryEmployeeDenied() {
        when(jdbcTemplate.queryForObject(contains("FROM public.md_department"),
                eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("leader_count"), any(Object[].class)))
                .thenReturn(List.of(employee("P6", "P6", 0, "ACTIVE")));
        SaSession session = session("MEMBER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            String msg = service.check("HR");
            assertNotNull(msg);
            assertTrue(msg.contains("没有注册权限"));
        }
    }

    @Test
    @DisplayName("真实 P7 管理岗（job_level 与岗位在职级均 P7+）可注册")
    void realP7Allowed() {
        when(jdbcTemplate.queryForObject(contains("FROM public.md_department"),
                eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("leader_count"), any(Object[].class)))
                .thenReturn(List.of(employee("P7", "P7", 0, "ACTIVE")));
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            assertNull(service.check("HR"));
        }
    }

    @Test
    @DisplayName("离职/停用员工不能注册")
    void inactiveEmployeeDenied() {
        when(jdbcTemplate.queryForObject(contains("FROM public.md_department"),
                eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("leader_count"), any(Object[].class)))
                .thenReturn(List.of(employee("P8", "P8", 1, "LEFT")));
        SaSession session = session("MANAGEMENT");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            String msg = service.check("HR");
            assertNotNull(msg);
            assertTrue(msg.contains("离职"));
        }
    }

    @Test
    @DisplayName("员工绑定：缺参/离职/已绑定/跨部门/成功")
    void validateEmployeeBindingCases() {
        assertNotNull(service.validateEmployeeBinding(null, null, "HR").error());

        Map<String, Object> row = new HashMap<>();
        row.put("id", 9L);
        row.put("employee_no", "E-009");
        row.put("name", "张三");
        row.put("status", "LEFT");
        row.put("leave_date", null);
        row.put("user_id", null);
        row.put("dept_code", "HR");
        when(jdbcTemplate.queryForList(contains("e.employee_no"), any(Object[].class)))
                .thenReturn(List.of(row));
        assertTrue(service.validateEmployeeBinding(9L, null, "HR").error().contains("离职"));

        row.put("status", "ACTIVE");
        row.put("user_id", 88L);
        assertTrue(service.validateEmployeeBinding(9L, null, "HR").error().contains("已绑定"));

        row.put("user_id", null);
        row.put("dept_code", "IT");
        assertTrue(service.validateEmployeeBinding(9L, null, "HR").error().contains("不属于"));

        row.put("dept_code", "HR");
        RegistrationAuthorizationService.EmployeeBinding ok =
                service.validateEmployeeBinding(null, "E-009", "HR");
        assertNull(ok.error());
        assertEquals(9L, ok.employeeId());
        assertEquals("张三", ok.employeeName());
    }
}
