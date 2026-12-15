package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BonusScopeTest {

    private final BonusCalculator.Rule rule = new BonusCalculator.Rule(
            1L, "rule", new BigDecimal("0.0050"), new BigDecimal("80"),
            new BigDecimal("30"), new BigDecimal("0.0010"));
    private final BonusCalculator.Scheme scheme = new BonusCalculator.Scheme(
            1L, "scheme", new BigDecimal("40"), new BigDecimal("30"),
            new BigDecimal("20"), new BigDecimal("10"));

    private CurrentActor.Actor actor(String role, Long userId, Long regionId) {
        return new CurrentActor.Actor(userId, "u" + userId, "用户" + userId, role, regionId);
    }

    @Test
    void controllerMapsSalesManagerToOwnRegion() {
        BonusWorkflowService service = mock(BonusWorkflowService.class);
        DepartmentBonusService dept = mock(DepartmentBonusService.class);
        BonusWorkflowController controller = new BonusWorkflowController(service, dept);
        when(service.resolveYear(2026)).thenReturn(2026);
        when(service.overview("2026-11", 2026, null, 3L)).thenReturn(Map.of("scope", Map.of("regionId", 3L)));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("SALES_MANAGER", 7L, 3L));
            ApiResponse<Map<String, Object>> resp = controller.overview("2026-11", 2026);
            assertEquals(200, resp.getCode());
        }
        verify(service).overview("2026-11", 2026, null, 3L);
    }

    @Test
    void controllerMapsSalesRepToSelf() {
        BonusWorkflowService service = mock(BonusWorkflowService.class);
        BonusWorkflowController controller = new BonusWorkflowController(service, mock(DepartmentBonusService.class));
        when(service.resolveYear(2026)).thenReturn(2026);
        when(service.overview("2026-11", 2026, 8L, null)).thenReturn(Map.of("scope", Map.of("repId", 8L)));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("SALES_REP", 8L, 3L));
            controller.overview("2026-11", 2026);
        }
        verify(service).overview("2026-11", 2026, 8L, null);
    }

    @Test
    void controllerKeepsDirectorFinanceManagementAdminFullScope() {
        for (String role : List.of("SALES_DIRECTOR", "FINANCE", "MANAGEMENT", "ADMIN")) {
            BonusWorkflowService service = mock(BonusWorkflowService.class);
            BonusWorkflowController controller = new BonusWorkflowController(service,
                    mock(DepartmentBonusService.class));
            when(service.resolveYear(2026)).thenReturn(2026);
            when(service.overview("2026-11", 2026, null, null)).thenReturn(Map.of("scope", Map.of("mode", "ALL")));
            try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
                m.when(CurrentActor::current).thenReturn(actor(role, 20L, 1L));
                controller.overview("2026-11", 2026);
            }
            verify(service).overview("2026-11", 2026, null, null);
        }
    }

    @Test
    void controllerResolvesRegionWhenSessionMissingAndFailsClosed() {
        BonusWorkflowService service = mock(BonusWorkflowService.class);
        BonusWorkflowController controller = new BonusWorkflowController(service, mock(DepartmentBonusService.class));
        when(service.resolveYear(2026)).thenReturn(2026);
        when(service.resolveRegionId(7L)).thenReturn(5L);
        when(service.overview("2026-11", 2026, null, 5L)).thenReturn(Map.of());
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("SALES_MANAGER", 7L, null));
            controller.overview("2026-11", 2026);
        }
        verify(service).overview("2026-11", 2026, null, 5L);

        BonusWorkflowService service2 = mock(BonusWorkflowService.class);
        BonusWorkflowController controller2 = new BonusWorkflowController(service2, mock(DepartmentBonusService.class));
        when(service2.resolveYear(2026)).thenReturn(2026);
        when(service2.resolveRegionId(7L)).thenReturn(null);
        when(service2.overview("2026-11", 2026, null, -1L)).thenReturn(Map.of());
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("SALES_MANAGER", 7L, null));
            controller2.overview("2026-11", 2026);
        }
        verify(service2).overview("2026-11", 2026, null, -1L);
    }

    @Test
    void serviceFiltersMonthlyRowsByRegionAtSqlLevel() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BonusCalculator calc = mock(BonusCalculator.class);
        when(calc.loadActiveRule()).thenReturn(rule);
        when(calc.loadActiveScheme()).thenReturn(scheme);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
        BonusWorkflowService service = new BonusWorkflowService(jdbc, mock(AuditLogService.class), calc,
                mock(PayrollWorkflowService.class), mock(FinExpenseService.class));

        service.monthlyRows("2026-11", null, 3L);
        verify(jdbc, atLeastOnce()).queryForList(
                org.mockito.ArgumentMatchers.<String>argThat(sql -> sql.contains(
                        "AND i.rep_id IN (SELECT su.id FROM public.sys_user su WHERE su.region_id = ?)")),
                any(Object[].class));
        verify(jdbc, atLeastOnce()).queryForList(
                org.mockito.ArgumentMatchers.<String>argThat(sql -> sql.contains(
                        "AND b.rep_id IN (SELECT su.id FROM public.sys_user su WHERE su.region_id = ?)")),
                any(Object[].class));
        verify(jdbc, never()).queryForList(
                org.mockito.ArgumentMatchers.<String>argThat(sql -> sql != null && sql.contains("AND i.rep_id = ?")),
                any(Object[].class));
    }

    @Test
    void serviceFiltersMonthlyRowsBySelfAtSqlLevel() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BonusCalculator calc = mock(BonusCalculator.class);
        when(calc.loadActiveRule()).thenReturn(rule);
        when(calc.loadActiveScheme()).thenReturn(scheme);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
        BonusWorkflowService service = new BonusWorkflowService(jdbc, mock(AuditLogService.class), calc,
                mock(PayrollWorkflowService.class), mock(FinExpenseService.class));

        service.monthlyRows("2026-11", 8L, null);
        verify(jdbc, atLeastOnce()).queryForList(
                org.mockito.ArgumentMatchers.<String>argThat(sql -> sql.contains("AND i.rep_id = ?")),
                any(Object[].class));
        verify(jdbc, atLeastOnce()).queryForList(
                org.mockito.ArgumentMatchers.<String>argThat(sql -> sql.contains("AND b.rep_id = ?")),
                any(Object[].class));
    }

    @Test
    void overviewScopedHidesDepartmentBonusAndExposesScopeMode() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BonusCalculator calc = mock(BonusCalculator.class);
        when(calc.loadActiveRule()).thenReturn(rule);
        when(calc.loadActiveScheme()).thenReturn(scheme);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
        BonusWorkflowService service = new BonusWorkflowService(jdbc, mock(AuditLogService.class), calc,
                mock(PayrollWorkflowService.class), mock(FinExpenseService.class));

        Map<String, Object> result = service.overview("2026-11", 2026, null, 3L);
        @SuppressWarnings("unchecked")
        Map<String, Object> scope = (Map<String, Object>) result.get("scope");
        assertEquals("REGION", scope.get("mode"));
        assertEquals(List.of(), result.get("departmentBonus"));
        verify(jdbc, never()).queryForList(contains("FROM perf.department_bonus"), any(Object[].class));
    }
}
