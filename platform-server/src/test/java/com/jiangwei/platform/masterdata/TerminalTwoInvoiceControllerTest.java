package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.finance.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("两票制 Controller 权限与请求兼容")
class TerminalTwoInvoiceControllerTest {

    private static CurrentActor.Actor actor(String role) {
        return new CurrentActor.Actor(1L, "tester", "测试用户", role);
    }

    @Test
    @DisplayName("MEMBER/HR 等无关角色不可读取")
    void readDeniedForUnrelatedRoles() {
        TerminalTwoInvoiceService service = mock(TerminalTwoInvoiceService.class);
        TerminalTwoInvoiceController controller = new TerminalTwoInvoiceController(service);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("MEMBER"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class, controller::list);
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("销售代表/销售经理/财务/供应链可读，但销售代表不可复核")
    void readAllowedForBusinessRolesButReviewDenied() {
        TerminalTwoInvoiceService service = mock(TerminalTwoInvoiceService.class);
        when(service.list()).thenReturn(List.of());
        TerminalTwoInvoiceController controller = new TerminalTwoInvoiceController(service);
        for (String role : List.of("SALES_REP", "SALES_MANAGER", "FINANCE", "SUPPLY_CHAIN")) {
            try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
                m.when(CurrentActor::current).thenReturn(actor(role));
                assertEquals(200, controller.list().getCode());
            }
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("SALES_REP"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.review(1L, Map.of("status", "CONFIRMED_RISK", "note", "说明")));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        verify(service, Mockito.never()).review(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("复核角色可复核，兼容 status/review_status 与 assigneeRole/assignee_role 字段")
    void reviewAcceptsLegacyAndNewFields() {
        TerminalTwoInvoiceService service = mock(TerminalTwoInvoiceService.class);
        when(service.review(eq(1L), eq("CONFIRMED_RISK"), eq("确认风险"), eq("SALES"),
                isNull(), any(CurrentActor.Actor.class))).thenReturn(Map.of("id", 1L));
        when(service.review(eq(2L), eq("NEED_EVIDENCE"), eq("补证据"), eq("FINANCE"),
                eq("李四"), any(CurrentActor.Actor.class))).thenReturn(Map.of("id", 2L));
        TerminalTwoInvoiceController controller = new TerminalTwoInvoiceController(service);

        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            assertEquals(200, controller.review(1L, Map.of(
                    "status", "CONFIRMED_RISK", "note", "确认风险", "assigneeRole", "SALES")).getCode());
            assertEquals(200, controller.review(2L, Map.of(
                    "review_status", "NEED_EVIDENCE", "review_note", "补证据",
                    "assignee_role", "FINANCE", "assignee_name", "李四")).getCode());
        }
        verify(service).review(eq(1L), eq("CONFIRMED_RISK"), eq("确认风险"), eq("SALES"),
                isNull(), any(CurrentActor.Actor.class));
        verify(service).review(eq(2L), eq("NEED_EVIDENCE"), eq("补证据"), eq("FINANCE"),
                eq("李四"), any(CurrentActor.Actor.class));
    }

    @Test
    @DisplayName("重开仅 ADMIN，其他复核角色在 Controller 即被拒绝")
    void reopenAdminOnly() {
        TerminalTwoInvoiceService service = mock(TerminalTwoInvoiceService.class);
        when(service.reopen(eq(1L), eq("重开"), any(CurrentActor.Actor.class))).thenReturn(Map.of("id", 1L));
        TerminalTwoInvoiceController controller = new TerminalTwoInvoiceController(service);

        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("FINANCE"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.reopen(1L, Map.of("note", "重开")));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("ADMIN"));
            assertEquals(200, controller.reopen(1L, Map.of("note", "重开")).getCode());
        }
        verify(service).reopen(eq(1L), eq("重开"), any(CurrentActor.Actor.class));
    }

    @Test
    @DisplayName("工单关闭/转派遵循复核角色白名单")
    void ticketEndpointsRequireReviewRole() {
        TerminalTwoInvoiceService service = mock(TerminalTwoInvoiceService.class);
        when(service.closeTicket(eq(9L), eq("完成"), any(CurrentActor.Actor.class))).thenReturn(Map.of("id", 9L));
        when(service.transferTicket(eq(9L), eq("COMPLIANCE"), eq("李四"), isNull(),
                any(CurrentActor.Actor.class))).thenReturn(Map.of("id", 9L));
        TerminalTwoInvoiceController controller = new TerminalTwoInvoiceController(service);

        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("SALES_REP"));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.closeTicket(9L, Map.of("note", "完成")));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor("MANAGEMENT"));
            assertEquals(200, controller.closeTicket(9L, Map.of("note", "完成")).getCode());
            assertEquals(200, controller.transferTicket(9L, Map.of(
                    "assigneeRole", "COMPLIANCE", "assigneeName", "李四")).getCode());
        }
        verify(service).closeTicket(eq(9L), eq("完成"), any(CurrentActor.Actor.class));
        verify(service).transferTicket(eq(9L), eq("COMPLIANCE"), eq("李四"), isNull(),
                any(CurrentActor.Actor.class));
    }
}
