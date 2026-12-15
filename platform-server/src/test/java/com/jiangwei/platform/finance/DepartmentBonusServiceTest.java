package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DepartmentBonusServiceTest {

    private final CurrentActor.Actor finance = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");

    private Map<String, Object> row(long id, String status, String employeeName) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", id);
        r.put("period_month", java.sql.Date.valueOf("2026-11-01"));
        r.put("department_code", "SCM");
        r.put("department_name", "供应链中心");
        r.put("employee_name", employeeName);
        r.put("kpi_score", new BigDecimal("92.00"));
        r.put("coefficient", new BigDecimal("0.9500"));
        r.put("base_amount", new BigDecimal("2800.00"));
        r.put("amount", new BigDecimal("2450.00"));
        r.put("status", status);
        return r;
    }

    @Test
    void generateRecomputesByUnifiedFormula() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        DepartmentBonusService service = new DepartmentBonusService(jdbc, audit, mock(PayrollWorkflowService.class));
        when(jdbc.queryForList(contains("FROM perf.department_bonus"), any(Object[].class)))
                .thenReturn(List.of(row(2L, "CALCULATED", "王强")));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.generate("2026-11");
            assertEquals(1, result.get("updated"));
            assertEquals(new BigDecimal("2447.20"), result.get("totalAmount"));
            verify(audit).log(eq("DEPT_BONUS_GENERATE"), eq("perf.department_bonus"), eq(2L),
                    contains("amount=2450.00"));
        }
    }

    @Test
    void generateDoesNotInventRowsWhenNoConfig() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DepartmentBonusService service = new DepartmentBonusService(jdbc, mock(AuditLogService.class),
                mock(PayrollWorkflowService.class));
        when(jdbc.queryForList(contains("FROM perf.department_bonus"), any(Object[].class)))
                .thenReturn(List.of());
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.generate("2026-11");
            assertEquals(0, result.get("updated"));
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }

    @Test
    void approveReturns409WhenCasFailsAndAuditsOnlyOnSuccess() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        DepartmentBonusService service = new DepartmentBonusService(jdbc, audit, mock(PayrollWorkflowService.class));
        when(jdbc.queryForMap(contains("FROM perf.department_bonus WHERE id"), eq(2L)))
                .thenReturn(row(2L, "APPROVED", "王强"));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.approve(2L, "同意"));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(audit, never()).log(anyString(), anyString(), any(), anyString());
        }
    }

    @Test
    void approveRecordsRealApproverAndAudit() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        DepartmentBonusService service = new DepartmentBonusService(jdbc, audit, mock(PayrollWorkflowService.class));
        when(jdbc.queryForMap(contains("FROM perf.department_bonus WHERE id"), eq(2L)))
                .thenReturn(row(2L, "PENDING_FINANCE", "王强"));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.approve(2L, "同意");
            assertEquals("APPROVED", result.get("status"));
            assertEquals("陈静", result.get("actor"));
            verify(audit).log(eq("DEPT_BONUS_APPROVE"), eq("perf.department_bonus"), eq(2L),
                    contains("before=status=PENDING_FINANCE"));
        }
    }

    @Test
    void pushToPayrollCreatesIdempotentAdjustmentForApprovedRow() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        PayrollWorkflowService payroll = mock(PayrollWorkflowService.class);
        DepartmentBonusService service = new DepartmentBonusService(jdbc, audit, payroll);
        when(jdbc.queryForList(contains("FROM perf.department_bonus"), any(Object[].class)))
                .thenReturn(List.of(row(2L, "APPROVED", "王强")));
        Map<String, Object> emp = new LinkedHashMap<>();
        emp.put("id", 5L);
        emp.put("user_id", 21L);
        when(jdbc.queryForList(contains("FROM org.employee"), any(Object[].class))).thenReturn(List.of(emp));
        when(payroll.createAdjustmentFromSource(eq(5L), eq(21L), eq("2026-11"), eq("BONUS"),
                any(BigDecimal.class), contains("部门奖金"), eq("DEPARTMENT_BONUS"), eq(2L)))
                .thenReturn(Map.of("id", 77L));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.pushToPayroll("2026-11");
            assertEquals(1, result.get("pushed"));
            assertEquals(List.of(77L), result.get("adjustmentIds"));
            verify(audit).log(eq("DEPT_BONUS_PUSH_PAYROLL"), eq("perf.department_bonus"), eq(2L),
                    contains("adjustmentId=77"));
        }
    }

    @Test
    void pushSkipsRowWithoutEmployeeAndDoesNotFakePayment() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DepartmentBonusService service = new DepartmentBonusService(jdbc, mock(AuditLogService.class),
                mock(PayrollWorkflowService.class));
        when(jdbc.queryForList(contains("FROM perf.department_bonus"), any(Object[].class)))
                .thenReturn(List.of(row(3L, "APPROVED", "研发团队")));
        when(jdbc.queryForList(contains("FROM org.employee"), any(Object[].class))).thenReturn(List.of());
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.pushToPayroll("2026-11");
            assertEquals(0, result.get("pushed"));
            assertEquals(1, result.get("skippedNoEmployee"));
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }
}
