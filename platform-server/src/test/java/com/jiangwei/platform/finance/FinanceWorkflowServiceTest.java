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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinanceWorkflowServiceTest {

    private final CurrentActor.Actor finance = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");
    private final CurrentActor.Actor admin = new CurrentActor.Actor(1L, "admin", "管理员", "ADMIN");

    // ------------------------------------------------------------------ 工资调整

    @Test
    void payrollFinanceApproveReturns409WhenCasAffectsNoRow() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinExpenseService expense = mock(FinExpenseService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, expense);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 1L);
        row.put("status", "PENDING_FINANCE");
        when(jdbc.queryForList(contains("SELECT * FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.financeApproveAdjustment(1L));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(audit, never()).log(anyString(), anyString(), any(), anyString());
        }
    }

    @Test
    void payrollFinanceApproveAdvancesOneStageWithAudit() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinExpenseService expense = mock(FinExpenseService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, expense);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 1L);
        row.put("status", "PENDING_FINANCE");
        when(jdbc.queryForList(contains("SELECT * FROM fin.payroll_adjustment WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.financeApproveAdjustment(1L);
            assertEquals("APPROVED", result.get("status"));
            verify(audit).logStrict(eq("PAYROLL_FINANCE_APPROVE"), eq("fin.payroll_adjustment"), eq(1L),
                    contains("before=status=PENDING_FINANCE"));
            verify(audit).logStrict(eq("PAYROLL_FINANCE_APPROVE"), eq("fin.payroll_adjustment"), eq(1L),
                    contains("after=status=APPROVED"));
        }
    }

    @Test
    void createAdjustmentRejectsInactiveEmployee() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        Map<String, Object> employee = new LinkedHashMap<>();
        employee.put("id", 5L);
        employee.put("user_id", 8L);
        employee.put("status", "RESIGNED");
        when(jdbc.queryForList(contains("FROM org.employee WHERE id"), any(Object[].class)))
                .thenReturn(List.of(employee));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("employeeId", 5);
        body.put("periodMonth", "2026-11");
        body.put("adjustmentType", "BONUS");
        body.put("amount", 100);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.createAdjustment(body));
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatusCode());
        }
    }

    @Test
    void createAdjustmentStoresClawbackAsDeductionDirectionAndDerivesRepFromEmployee() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, mock(FinExpenseService.class));
        Map<String, Object> employee = new LinkedHashMap<>();
        employee.put("id", 8L);
        employee.put("name", "张磊");
        employee.put("user_id", 8L);
        employee.put("status", "ACTIVE");
        // 无直属上级/部门负责人：链只剩财务主管，初始状态 PENDING_FINANCE
        employee.put("manager_id", null);
        employee.put("department_id", null);
        when(jdbc.queryForList(contains("FROM org.employee WHERE id"), any(Object[].class)))
                .thenReturn(List.of(employee));
        when(jdbc.queryForList(contains("WHERE employee_no = ?"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "name", "陈静", "user_id", 20L, "status", "ACTIVE")));
        when(jdbc.queryForList(contains("WHERE e.id = ? AND COALESCE(e.status"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "name", "陈静", "user_id", 20L)));
        when(jdbc.queryForObject(contains("COUNT(*) FROM fin.payroll_adjustment"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        when(jdbc.queryForObject(contains("nextval('fin.payroll_adjustment_no_seq')"), eq(Long.class), any(Object[].class)))
                .thenReturn(10001L);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForObject(contains("SELECT id FROM fin.payroll_adjustment WHERE adjustment_no"), eq(Long.class), any(Object[].class)))
                .thenReturn(66L);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("employeeId", 8);
        body.put("repId", 9); // 错误的旧 repId 应被忽略，按 employee.user_id=8 映射
        body.put("periodMonth", "2026-11");
        body.put("adjustmentType", "CLAWBACK");
        body.put("amount", -120);
        body.put("reason", "跨期退货追回");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.createAdjustment(body);
            assertEquals("DEDUCTION", result.get("direction"));
            assertEquals(8L, result.get("repId"));
            assertEquals(new BigDecimal("-120.00"), result.get("signedAmount"));
            assertEquals("PENDING_FINANCE", result.get("status"));
            verify(audit).logStrict(eq("PAYROLL_CREATE"), eq("fin.payroll_adjustment"), eq(66L),
                    contains("direction=DEDUCTION"));
        }
    }

    @Test
    void createAdjustmentRejectsDuplicateActiveAdjustment() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        Map<String, Object> employee = new LinkedHashMap<>();
        employee.put("id", 8L);
        employee.put("user_id", 8L);
        employee.put("status", "ACTIVE");
        when(jdbc.queryForList(contains("FROM org.employee WHERE id"), any(Object[].class)))
                .thenReturn(List.of(employee));
        when(jdbc.queryForObject(contains("COUNT(*) FROM fin.payroll_adjustment"), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("employeeId", 8);
        body.put("periodMonth", "2026-11");
        body.put("adjustmentType", "BONUS");
        body.put("amount", 100);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.createAdjustment(body));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }

    @Test
    void batchCreateReturnsExistingWhenActiveBatchExistsAndSkipsDuplicateLines() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        Map<String, Object> active = new LinkedHashMap<>();
        active.put("id", 7L);
        active.put("batch_no", "PAYB-202611-000007");
        active.put("status", "PENDING_FINANCE");
        when(jdbc.queryForList(contains("FROM fin.payroll_batch"), any(Object[].class)))
                .thenReturn(List.of(active));
        Map<String, Object> result = service.createBatch("2026-11", List.of());
        assertEquals(false, result.get("created"));
        assertEquals(7L, result.get("batchId"));
        verify(jdbc, never()).update(contains("INSERT INTO fin.payroll_batch"), any(Object[].class));
    }

    // ------------------------------------------------------------------ 预算

    @Test
    void budgetApproveReturns409WhenCasFailsAndAuditsOnlyOnSuccess() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        BudgetWorkflowService service = new BudgetWorkflowService(jdbc, mock(IncomeStatementService.class), audit);
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("id", 1L);
        proposal.put("budget_year", 2027);
        proposal.put("proposed_budget", new BigDecimal("1000"));
        proposal.put("status", "PENDING_FINANCE");
        when(jdbc.queryForList(contains("FOR UPDATE"), any(Object[].class))).thenReturn(List.of(proposal));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.approve(1L, "FINANCE"));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(audit, never()).log(anyString(), anyString(), any(), anyString());
        }
    }

    @Test
    void budgetFinalApprovePublishesTwelveMonthlyBudgetRows() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        BudgetWorkflowService service = new BudgetWorkflowService(jdbc, mock(IncomeStatementService.class), audit);
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("id", 1L);
        proposal.put("budget_year", 2027);
        proposal.put("proposed_budget", new BigDecimal("1200.00"));
        proposal.put("status", "PENDING_SHAREHOLDER_CEO");
        when(jdbc.queryForList(contains("FOR UPDATE"), any(Object[].class))).thenReturn(List.of(proposal));
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", 1L);
        line.put("department_code", "SLS");
        line.put("category", "ACADEMIC");
        line.put("amount", new BigDecimal("1200.00"));
        when(jdbc.queryForList(contains("FROM fin.budget_proposal_line"), any(Object[].class)))
                .thenReturn(List.of(line));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(admin);
            Map<String, Object> result = service.approve(1L, "SHAREHOLDER_CEO", "同意");
            assertEquals("APPROVED", result.get("status"));
            assertEquals(12, result.get("budgetRowsUpserted"));
            verify(jdbc, Mockito.times(13)).update(anyString(), any(Object[].class));
            verify(audit).log(eq("BUDGET_FINAL_APPROVE"), eq("fin.budget_proposal"), eq(1L),
                    contains("fin_budget upserted=12"));
        }
    }

    @Test
    void budgetProposeIsIdempotentWhenActiveProposalExists() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        BudgetWorkflowService service = new BudgetWorkflowService(jdbc, mock(IncomeStatementService.class), audit);
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("id", 9L);
        existing.put("proposed_budget", new BigDecimal("5000"));
        existing.put("formula", "old");
        existing.put("status", "PENDING_FINANCE");
        when(jdbc.queryForList(contains("FROM fin.budget_proposal"), any(Object[].class)))
                .thenReturn(List.of(existing));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.propose(2027);
            assertEquals(true, result.get("existing"));
            assertEquals(9L, result.get("proposalId"));
            verify(jdbc, never()).update(contains("INSERT INTO fin.budget_proposal"), any(Object[].class));
        }
    }

    @Test
    void budgetAdjustValidatesAmountBeforeTouchingDatabase() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BudgetWorkflowService service = new BudgetWorkflowService(jdbc, mock(IncomeStatementService.class),
                mock(AuditLogService.class));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException zero = assertThrows(ResponseStatusException.class,
                    () -> service.adjustAmount(1L, BigDecimal.ZERO));
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, zero.getStatusCode());
            ResponseStatusException scale = assertThrows(ResponseStatusException.class,
                    () -> service.adjustAmount(1L, new BigDecimal("10.123")));
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, scale.getStatusCode());
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }

    // ------------------------------------------------------------------ 费用

    @Test
    void expensePostingUsesIdempotentSourceUpsert() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinExpenseService service = new FinExpenseService(jdbc, audit);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForObject(contains("FROM public.fin_expense WHERE source_type"), eq(Long.class), any(Object[].class)))
                .thenReturn(10L);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Long id = service.postExpense("PAYROLL_BATCH_SALARY", 7L, "ALL", "SALARY",
                    new BigDecimal("800.00"), java.time.LocalDate.of(2026, 11, 1), "陈静");
            assertEquals(10L, id);
            verify(jdbc).update(contains("ON CONFLICT (source_type, source_id)"), any(Object[].class));
            verify(audit).log(eq("FIN_EXPENSE_POST"), eq("public.fin_expense"), eq(10L),
                    contains("source=PAYROLL_BATCH_SALARY:7"));
        }
    }

    @Test
    void expensePostingRejectsUnknownCategory() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinExpenseService service = new FinExpenseService(jdbc, mock(AuditLogService.class));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.postExpense("X", 1L, "ALL", "NOT_A_CATEGORY", BigDecimal.ONE,
                            java.time.LocalDate.now(), "系统"));
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatusCode());
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }

    @Test
    void expenseApproveReturns409WhenAlreadyRejectedAndDoesNotAudit() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinExpenseService service = new FinExpenseService(jdbc, audit);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 3L);
        row.put("status", "REJECTED");
        when(jdbc.queryForMap(contains("FROM public.fin_expense WHERE id"), eq(3L))).thenReturn(row);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.approveExpense(3L, "同意"));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(audit, never()).log(anyString(), anyString(), any(), anyString());
        }
    }

    @Test
    void expenseApproveSucceedsWithRealApprover() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinExpenseService service = new FinExpenseService(jdbc, audit);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 3L);
        row.put("status", "PENDING");
        when(jdbc.queryForMap(contains("FROM public.fin_expense WHERE id"), eq(3L))).thenReturn(row);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.approveExpense(3L, "通过");
            assertEquals("APPROVED", result.get("status"));
            assertEquals("陈静", result.get("approvedBy"));
            verify(audit).log(eq("FIN_EXPENSE_APPROVE"), eq("public.fin_expense"), eq(3L),
                    contains("before=status=PENDING"));
        }
    }

    @Test
    void forbiddenRoleCannotApproveExpense() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinExpenseService service = new FinExpenseService(jdbc, mock(AuditLogService.class));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(new CurrentActor.Actor(8L, "zhanglei", "张磊", "SALES_REP"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.approveExpense(3L, null));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
            assertTrue(ex.getReason().contains("仅财务"));
        }
    }
}
