package com.jiangwei.platform.finance;

import org.junit.jupiter.api.DisplayName;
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

@DisplayName("FinanceController /finance/tob-performance 权限：仅 FINANCE/MANAGEMENT/ADMIN")
class FinanceControllerTobPerformanceTest {

    private static CurrentActor.Actor actor(String role) {
        return new CurrentActor.Actor(20L, "user", "测试用户", role);
    }

    @Test
    void financeTobPerformanceAllowsFinanceManagementAdmin() {
        FinanceService service = mock(FinanceService.class);
        FinanceController controller = new FinanceController(service, mock(FinExpenseService.class));
        when(service.tobPerformance("2026-11")).thenReturn(Map.of("month", "2026-11"));
        for (String role : new String[]{"FINANCE", "MANAGEMENT", "ADMIN"}) {
            try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
                m.when(CurrentActor::current).thenReturn(actor(role));
                assertEquals(200, controller.tobPerformance("2026-11").getCode());
            }
        }
    }

    @Test
    void financeTobPerformanceRejectsSalesAndOtherRoles() {
        FinanceService service = mock(FinanceService.class);
        FinanceController controller = new FinanceController(service, mock(FinExpenseService.class));
        for (String role : new String[]{"SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR", "SUPPLY_CHAIN"}) {
            try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
                m.when(CurrentActor::current).thenReturn(actor(role));
                ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                        () -> controller.tobPerformance("2026-11"));
                assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
            }
        }
    }
}
