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

class FinanceApServiceTest {

    private final CurrentActor.Actor actor = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");

    private Map<String, Object> apRow(String status, String matchStatus) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 1L);
        row.put("status", status);
        row.put("match_status", matchStatus);
        row.put("amount", new BigDecimal("23100.00"));
        row.put("paid_amount", BigDecimal.ZERO);
        row.put("grn_qty", new BigDecimal("1100.0000"));
        row.put("po_qty", null);
        row.put("invoice_no", null);
        row.put("grn_line_id", 4L);
        return row;
    }

    @Test
    void threeWayMatchExactSetsMatched() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceApService service = new FinanceApService(jdbc, audit);
        when(jdbc.queryForList(contains("FROM fin.ap_payable a"), any(Object[].class)))
                .thenReturn(List.of(apRow("OPEN", "PENDING_INVOICE")));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("invoiceNo", "PINV-001");
        body.put("invoiceQty", new BigDecimal("1100"));
        body.put("invoiceAmount", new BigDecimal("23100.00"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service.matchPayable(1L, body);
            assertEquals("MATCHED", result.get("matchStatus"));
            assertEquals(0, new BigDecimal("0.00").compareTo((BigDecimal) result.get("diffAmount")));
            verify(audit).logStrict(eq("AP_THREE_WAY_MATCH"), eq("fin.ap_payable"), eq(1L),
                    contains("matchStatus=MATCHED"));
        }
    }

    @Test
    void threeWayMatchMismatchMarksDifferences() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceApService service = new FinanceApService(jdbc, audit);
        when(jdbc.queryForList(contains("FROM fin.ap_payable a"), any(Object[].class)))
                .thenReturn(List.of(apRow("OPEN", "PENDING_INVOICE")));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("invoiceNo", "PINV-002");
        body.put("invoiceQty", new BigDecimal("1100"));
        body.put("invoiceAmount", new BigDecimal("23000.00"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service.matchPayable(1L, body);
            assertEquals("MISMATCH", result.get("matchStatus"));
            assertEquals(0, new BigDecimal("-100.00").compareTo((BigDecimal) result.get("diffAmount")));
        }
    }

    @Test
    void settlementBlockedWhenMatchMismatch() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceApService service = new FinanceApService(jdbc, audit);
        when(jdbc.queryForList(contains("SELECT * FROM fin.ap_payable WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(apRow("OPEN", "MISMATCH")));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", new BigDecimal("100.00"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.settlePayable(1L, body));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(jdbc, never()).update(anyString(), any(Object[].class));
        }
    }

    @Test
    void paymentNeverExceedsBalanceByACentOrLosesReceipt() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceApService service = new FinanceApService(jdbc, mock(AuditLogService.class));
        when(jdbc.queryForList(contains("SELECT * FROM fin.ap_payable WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(apRow("OPEN", "MATCHED")));
        for (Map<String, Object> request : List.<Map<String, Object>>of(
                Map.of("amount", "0.005", "reference", "QA"), Map.of("amount", "23100.01", "reference", "QA"),
                Map.of("amount", "100"))) {
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, assertThrows(ResponseStatusException.class,
                    () -> service.settlePayable(1L, request)).getStatusCode());
        }
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void overrideThenSettleWritesPaymentAndAudit() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceApService service = new FinanceApService(jdbc, audit);
        when(jdbc.queryForList(contains("SELECT * FROM fin.ap_payable WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(apRow("OPEN", "MISMATCH")));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> override = service.overrideMatch(1L, "供应商折让已确认");
            assertEquals("MATCHED_OVERRIDE", override.get("matchStatus"));
            verify(audit).logStrict(eq("AP_MATCH_OVERRIDE"), eq("fin.ap_payable"), eq(1L),
                    contains("matchStatus=MATCHED_OVERRIDE"));
        }

        JdbcTemplate jdbc2 = mock(JdbcTemplate.class);
        AuditLogService audit2 = mock(AuditLogService.class);
        FinanceApService service2 = new FinanceApService(jdbc2, audit2);
        when(jdbc2.queryForList(contains("SELECT * FROM fin.ap_payable WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(apRow("OPEN", "MATCHED_OVERRIDE")));
        when(jdbc2.queryForObject(contains("nextval('fin.ap_payment_no_seq')"), eq(Long.class)))
                .thenReturn(10001L);
        when(jdbc2.update(anyString(), any(Object[].class))).thenReturn(1);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", 1L);
        after.put("status", "PAID");
        after.put("amount", new BigDecimal("100.00"));
        after.put("paid_amount", new BigDecimal("100.00"));
        after.put("match_status", "MATCHED_OVERRIDE");
        when(jdbc2.queryForMap(contains("SELECT id, status, amount, paid_amount, match_status"), eq(1L)))
                .thenReturn(after);
        Map<String, Object> settle = new LinkedHashMap<>();
        settle.put("amount", new BigDecimal("100.00"));
        settle.put("reference", "QA-RECEIPT-001");
        settle.put("paymentDate", "2025-12-01");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service2.settlePayable(1L, settle);
            assertEquals("PAID", result.get("status"));
            assertEquals("APPAY-202512-010001", result.get("paymentNo"));
            verify(audit2).logStrict(eq("AP_PAYMENT"), eq("fin.ap_payable"), eq(1L),
                    contains("paymentNo=APPAY-202512-010001"));
        }
    }

    @Test
    void apSyncForReleasedGrnSkipsExistingGrnLine() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceApService service = new FinanceApService(jdbc, mock(AuditLogService.class));
        Map<String, Object> grn = new LinkedHashMap<>();
        grn.put("id", 1L);
        grn.put("status", "RELEASED");
        grn.put("quality_status", "RELEASED");
        grn.put("receipt_no", "GRN-TEST");
        when(jdbc.queryForList(contains("SELECT * FROM sc.inbound_receipt WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(grn));
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("grn_line_id", 4L);
        line.put("po_line_id", null);
        line.put("po_id", null);
        line.put("supplier_id", 1L);
        line.put("qty", new BigDecimal("1100"));
        line.put("unit_cost", new BigDecimal("21.00"));
        line.put("due_date", java.sql.Date.valueOf("2026-12-01"));
        when(jdbc.queryForList(contains("FROM sc.inbound_receipt_line rl"), any(Object[].class)))
                .thenReturn(List.of(line));
        when(jdbc.queryForList(contains("SELECT id FROM fin.ap_payable WHERE grn_line_id"), eq(Long.class),
                any(Object[].class)))
                .thenReturn(List.of(9L));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service.createPayablesForGrn(1L);
            assertEquals(0, result.get("created"));
            assertEquals(1, result.get("skippedExisting"));
            verify(jdbc, never()).queryForObject(contains("INSERT INTO fin.ap_payable"), eq(Long.class),
                    any(Object[].class));
        }
    }
}
