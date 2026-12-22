package com.jiangwei.platform.org;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrgService P0：员工唯一/引用校验/环检测/清空字段/审计")
class OrgServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private OrgService service;

    private ResponseStatusException expectStatus(Runnable action, HttpStatus status) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, e.getStatusCode());
        return e;
    }

    private Map<String, Object> existingEmployee() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", 1L);
        row.put("employee_no", "E-001");
        row.put("name", "张三");
        row.put("phone", "private-test-number");
        row.put("status", "ACTIVE");
        row.put("hire_date", Date.valueOf("2024-01-01"));
        row.put("leave_date", null);
        row.put("manager_id", null);
        return row;
    }

    @Test
    @DisplayName("create: 工号重复 → 409")
    void createRejectsDuplicateEmployeeNo() {
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM org.employee WHERE employee_no"),
                eq(Integer.class), any(Object[].class))).thenReturn(1);
        Map<String, Object> body = Map.of("employeeNo", "E-001", "name", "张三");
        expectStatus(() -> service.createEmployee(body), HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("create: 缺少工号/姓名 → 400")
    void createRejectsBlank() {
        expectStatus(() -> service.createEmployee(Map.of("employeeNo", "", "name", "张三")),
                HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 非法状态 → 400")
    void createRejectsInvalidStatus() {
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM org.employee WHERE employee_no"),
                eq(Integer.class), any(Object[].class))).thenReturn(0);
        Map<String, Object> body = Map.of("employeeNo", "E-001", "name", "张三", "status", "UNKNOWN");
        expectStatus(() -> service.createEmployee(body), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 部门不存在 → 400")
    void createRejectsMissingDepartment() {
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM org.employee WHERE employee_no"),
                eq(Integer.class), any(Object[].class))).thenReturn(0);
        when(jdbcTemplate.queryForObject(contains("FROM public.md_department"),
                eq(Integer.class), any(Object[].class))).thenReturn(0);
        Map<String, Object> body = Map.of("employeeNo", "E-001", "name", "张三", "departmentId", 999);
        expectStatus(() -> service.createEmployee(body), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("update: 员工不存在 → 404")
    void createRequiresDepartment() {
        assertThrows(ResponseStatusException.class,
                () -> service.createEmployee(Map.of("employeeNo", "E-QA", "name", "测试员工")));
    }

    @Test
    void updateMissingEmployee() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM org.employee WHERE id"),
                any(Object[].class))).thenReturn(List.of());
        expectStatus(() -> service.updateEmployee(99L, Map.of("name", "李四")), HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("update: 直属上级不能是本人 → 400")
    void updateRejectsSelfManager() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM org.employee WHERE id"),
                any(Object[].class))).thenReturn(List.of(existingEmployee()));
        expectStatus(() -> service.updateEmployee(1L, Map.of("managerId", 1)), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("update: 直属上级成环 → 400")
    void updateRejectsManagerCycle() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM org.employee WHERE id"),
                any(Object[].class))).thenReturn(List.of(existingEmployee()));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM org.employee WHERE id"),
                eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("SELECT manager_id FROM org.employee WHERE id"),
                eq(Long.class), any(Object[].class))).thenReturn(List.of(1L));
        expectStatus(() -> service.updateEmployee(1L, Map.of("managerId", 2)), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("update: 支持清空 phone 等字段并写审计")
    void updateCanClearFields() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM org.employee WHERE id"),
                any(Object[].class))).thenReturn(List.of(existingEmployee()));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("WHERE e.id = ?"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "phone", "cleared")));
        Map<String, Object> body = new HashMap<>();
        body.put("phone", "");
        Map<String, Object> result = service.updateEmployee(1L, body);
        assertEquals(1L, result.get("id"));
        verify(jdbcTemplate).update(anyString(), any(Object[].class));
        verify(auditLogService).logStrict(eq("ORG_EMPLOYEE_UPDATE"), eq("org.employee"), eq(1L), org.mockito.ArgumentMatchers.<Map<String,Object>>argThat(detail ->
                detail.containsKey("before") && detail.containsKey("after") && !detail.toString().contains("private-test-number")));
    }
}
