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

class FinanceReturnServiceTest {

    private final CurrentActor.Actor actor = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");

    private Map<String, Object> returnRow(String status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 7L);
        row.put("return_no", "RET-2026-007");
        row.put("status", status);
        row.put("finance_status", "PENDING");
        row.put("refund_amount", new BigDecimal("100.00"));
        row.put("original_delivery_id", 1L);
        row.put("quantity", 2);
        return row;
    }

    @Test
    void reversalCreatesCreditNoteClawbackAndUpdatesReturn() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceReturnService service = new FinanceReturnService(jdbc, audit);
        when(jdbc.queryForList(contains("FROM sc.return_order WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(returnRow("RESTOCKED")));
        when(jdbc.queryForList(contains("FROM fin.credit_note WHERE return_order_id"), any(Object[].class)))
                .thenReturn(List.of());
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("delivery_id", 1L);
        link.put("invoice_id", 41L);
        link.put("customer_id", 1L);
        link.put("rep_id", 2L);
        link.put("order_rep_id", 2L);
        link.put("invoice_amount", new BigDecimal("1000.00"));
        link.put("invoice_issue_date", java.sql.Date.valueOf("2026-11-05"));
        link.put("order_qty", 20);
        link.put("sales_order_id", 9L);
        link.put("order_status", "COMPLETED");
        link.put("delivery_status", "DELIVERED");
        link.put("invoice_type", "AR");
        when(jdbc.queryForList(contains("FROM sc.outbound_delivery d"), any(Object[].class)))
                .thenReturn(List.of(link));
        when(jdbc.queryForObject(contains("nextval('fin.credit_note_no_seq')"), eq(Long.class)))
                .thenReturn(10001L);
        when(jdbc.queryForObject(contains("INSERT INTO fin.credit_note"), eq(Long.class), any(Object[].class)))
                .thenReturn(5L);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("financeStatus", "REVERSED");
        body.put("creditDate", "2026-11-30");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                    () -> service.reverseReturn(7L, Map.of("refundAmount", 101))).getStatusCode());
            Map<String, Object> result = service.reverseReturn(7L, body);
            assertEquals(false, result.get("idempotent"));
            assertEquals(new BigDecimal("100.00"), result.get("amount"));
            assertEquals("CN-202611-010001", result.get("creditNoteNo"));
            assertEquals(1, result.get("clawbackInserted"));
            assertEquals(2L, result.get("repId"));
            verify(jdbc).update(contains("INSERT INTO perf.bonus_clawback_ledger"), any(Object[].class));
            verify(audit).logStrict(eq("RETURN_FINANCE_REVERSAL"), eq("sc.return_order"), eq(7L),
                    contains("creditNoteNo=CN-202611-010001"));
        }
    }

    @Test
    void reversalIsIdempotentWhenCreditNoteExists() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceReturnService service = new FinanceReturnService(jdbc, mock(AuditLogService.class));
        when(jdbc.queryForList(contains("FROM sc.return_order WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(returnRow("CLOSED")));
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("id", 5L);
        existing.put("credit_note_no", "CN-202611-010001");
        existing.put("amount", new BigDecimal("100.00"));
        existing.put("credit_date", java.sql.Date.valueOf("2026-11-30"));
        existing.put("status", "ISSUED");
        when(jdbc.queryForList(contains("FROM fin.credit_note WHERE return_order_id"), any(Object[].class)))
                .thenReturn(List.of(existing));
        Map<String, Object> result = service.reverseReturn(7L, Map.of());
        assertEquals(true, result.get("idempotent"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.reverseReturn(7L, Map.of("refundAmount", 99))).getStatusCode());
        assertEquals("CN-202611-010001", result.get("creditNoteNo"));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(jdbc, never()).queryForObject(contains("INSERT INTO fin.credit_note"), eq(Long.class),
                any(Object[].class));
    }

    @Test
    void reversalRejectsReturnNotDisposed() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceReturnService service = new FinanceReturnService(jdbc, mock(AuditLogService.class));
        when(jdbc.queryForList(contains("FROM sc.return_order WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(returnRow("QUARANTINE")));
        when(jdbc.queryForList(contains("FROM fin.credit_note WHERE return_order_id"), any(Object[].class)))
                .thenReturn(List.of());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.reverseReturn(7L, Map.of()));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
