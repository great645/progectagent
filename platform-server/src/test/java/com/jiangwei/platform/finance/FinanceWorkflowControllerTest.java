package com.jiangwei.platform.finance;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FinanceWorkflowControllerTest {

    private CurrentActor.Actor actor(String role) {
        return new CurrentActor.Actor(20L, "user", "测试用户", role);
    }

    @Test
    void financeNodeRejectsManagementRole() {
        PayrollWorkflowService service = mock(PayrollWorkflowService.class);
        PayrollWorkflowController controller = new PayrollWorkflowController(service);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("MANAGEMENT"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.financeApprove(1L));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
    }

    @Test
    void financeNodeAllowsFinanceAndAdminOnly() {
        PayrollWorkflowService service = mock(PayrollWorkflowService.class);
        PayrollWorkflowController controller = new PayrollWorkflowController(service);
        when(service.financeApproveAdjustment(1L)).thenReturn(Map.of("id", 1L, "status", "PENDING_MANAGEMENT"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            assertEquals(200, controller.financeApprove(1L).getCode());
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("ADMIN"));
            assertEquals(200, controller.financeApprove(1L).getCode());
        }
    }

    @Test
    void managementNodeAllowsManagementButNotFinance() {
        PayrollWorkflowService service = mock(PayrollWorkflowService.class);
        PayrollWorkflowController controller = new PayrollWorkflowController(service);
        when(service.managementApproveAdjustment(1L)).thenReturn(Map.of("id", 1L, "status", "APPROVED"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("MANAGEMENT"));
            assertEquals(200, controller.managementApprove(1L).getCode());
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.managementApprove(1L));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
    }

    @Test
    void legacyPayrollSingleStepEndpointReturnsGone() {
        FinanceService financeService = mock(FinanceService.class);
        FinExpenseService expenseService = mock(FinExpenseService.class);
        FinanceController controller = new FinanceController(financeService, expenseService);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.approvePayroll(1L));
            assertEquals(HttpStatus.GONE, ex.getStatusCode());
        }
    }

    @Test
    void budgetStagePermissionsAreSeparated() {
        BudgetWorkflowService service = mock(BudgetWorkflowService.class);
        BudgetWorkflowController controller = new BudgetWorkflowController(service);
        when(service.approve(1L, "FINANCE", null)).thenReturn(Map.of("id", 1L, "status", "PENDING_MANAGEMENT"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("MANAGEMENT"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.approve(1L, "FINANCE", null));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            assertEquals(200, controller.approve(1L, "FINANCE", null).getCode());
        }
        // 终审仅 ADMIN/治理角色，FINANCE/MANAGEMENT 均无权
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("MANAGEMENT"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.approve(1L, "SHAREHOLDER_CEO", null));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.approve(1L, "FINAL", null));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
    }
}
