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

/**
 * ApprovalService legacy PAYROLL_ADJ 回调兼容性：禁止未完成两级审批的调整单单步落 APPROVED。
 */
class FinanceLegacyCallbackTest {

    private final CurrentActor.Actor actor = new CurrentActor.Actor(22L, "liujianguo", "刘建国", "MANAGEMENT");

    private Map<String, Object> row(String status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 1L);
        row.put("adjustment_no", "PA-2026-11-001");
        row.put("amount", new BigDecimal("884.37"));
        row.put("status", status);
        return row;
    }

    private FinanceService service(JdbcTemplate jdbc, AuditLogService audit) {
        return new FinanceService(jdbc, mock(PnlService.class), audit, mock(FinanceOverviewService.class));
    }

    @Test
    void pendingFinanceWithoutApprovedTwoStepBizApprovalIsRejected() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(jdbc.queryForList(contains("FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("PENDING_FINANCE")));
        when(jdbc.queryForObject(contains("FROM public.biz_approval"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service(jdbc, audit).approvePayroll(1L));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(jdbc, never()).update(anyString(), any(Object[].class));
            verify(audit, never()).log(anyString(), anyString(), any(), anyString());
        }
    }

    @Test
    void pendingFinanceWithApprovedTwoStepBizApprovalIsAllowed() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(jdbc.queryForList(contains("FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("PENDING_FINANCE")));
        when(jdbc.queryForObject(contains("FROM public.biz_approval"), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service(jdbc, audit).approvePayroll(1L);
            assertEquals("APPROVED", result.get("status"));
            verify(jdbc).update(contains("SET status = 'APPROVED'"), any(Object[].class));
            verify(audit).log(eq("PAYROLL_COMPAT_APPROVE"), eq("fin.payroll_adjustment"), eq(1L),
                    contains("paymentPlanWritten=false"));
        }
    }

    @Test
    void pendingManagementCanCompleteWithoutBizApprovalQuery() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(jdbc.queryForList(contains("FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("PENDING_MANAGEMENT")));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service(jdbc, audit).approvePayroll(1L);
            assertEquals("APPROVED", result.get("status"));
            verify(jdbc, never()).queryForObject(contains("FROM public.biz_approval"), eq(Long.class),
                    any(Object[].class));
        }
    }

    @Test
    void draftAdjustmentCannotBeApprovedByLegacyCallback() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(jdbc.queryForList(contains("FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("DRAFT")));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service(jdbc, audit).approvePayroll(1L));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }

    @Test
    void alreadyApprovedIsIdempotentReadOnly() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        when(jdbc.queryForList(contains("FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("APPROVED")));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service(jdbc, audit).approvePayroll(1L);
            assertEquals("APPROVED", result.get("status"));
            assertEquals(null, result.get("planNo"));
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }
}
