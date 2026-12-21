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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinanceBatchLinkServiceTest {

    private final CurrentActor.Actor actor = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");

    @Test
    void linkWritesBothSidesAndBatchCost() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceBatchLinkService service = new FinanceBatchLinkService(jdbc, audit);
        Map<String, Object> delivery = new LinkedHashMap<>();
        delivery.put("id", 1L);
        delivery.put("status", "DELIVERED");
        delivery.put("invoice_id", null);
        delivery.put("sales_order_id", 1470L);
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("id", 41L);
        invoice.put("invoice_no", "INV-BATCH-1470");
        invoice.put("outbound_delivery_id", null);
        invoice.put("sales_order_id", 1470L);
        when(jdbc.queryForList(contains("FROM sc.outbound_delivery WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(delivery));
        when(jdbc.queryForList(contains("FROM public.fin_invoice WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(invoice));
        when(jdbc.queryForObject(contains("SUM(quantity * unit_cost)"), eq(BigDecimal.class), any(Object[].class)))
                .thenReturn(new BigDecimal("31.00"));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(actor);
            Map<String, Object> result = service.link(1L, 41L);
            assertEquals(true, result.get("linked"));
            assertEquals(false, result.get("existing"));
            assertEquals(new BigDecimal("31.00"), result.get("costAmount"));
            verify(jdbc).update(contains("UPDATE sc.outbound_delivery SET invoice_id"), any(Object[].class));
            verify(jdbc).update(contains("UPDATE public.fin_invoice"), any(Object[].class));
            verify(audit).logStrict(eq("FIN_BATCH_LINK"), eq("sc.outbound_delivery"), eq(1L),
                    contains("costAmount=31.00"));
        }
    }

    @Test
    void linkIsIdempotentWhenAlreadyLinked() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceBatchLinkService service = new FinanceBatchLinkService(jdbc, mock(AuditLogService.class));
        Map<String, Object> delivery = new LinkedHashMap<>();
        delivery.put("id", 1L);
        delivery.put("status", "DELIVERED");
        delivery.put("invoice_id", 41L);
        delivery.put("sales_order_id", 1470L);
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("id", 41L);
        invoice.put("invoice_no", "INV-BATCH-1470");
        invoice.put("outbound_delivery_id", 1L);
        invoice.put("sales_order_id", 1470L);
        when(jdbc.queryForList(contains("FROM sc.outbound_delivery WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(delivery));
        when(jdbc.queryForList(contains("FROM public.fin_invoice WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(invoice));
        Map<String, Object> result = service.link(1L, 41L);
        assertEquals(true, result.get("existing"));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void linkRejectsInvoiceAlreadyLinkedToAnotherDelivery() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceBatchLinkService service = new FinanceBatchLinkService(jdbc, mock(AuditLogService.class));
        Map<String, Object> delivery = new LinkedHashMap<>();
        delivery.put("id", 1L);
        delivery.put("status", "DELIVERED");
        delivery.put("sales_order_id", 1470L);
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("id", 41L);
        invoice.put("outbound_delivery_id", 99L);
        invoice.put("sales_order_id", 1470L);
        when(jdbc.queryForList(contains("FROM sc.outbound_delivery WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(delivery));
        when(jdbc.queryForList(contains("FROM public.fin_invoice WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(invoice));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.link(1L, 41L));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    void coverageReturnsPassWhenDeliveriesAndBatchInvoicesAllLinked() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceBatchLinkService service = new FinanceBatchLinkService(jdbc, mock(AuditLogService.class));
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM sc.outbound_delivery WHERE status <> 'CANCELLED'"), eq(Long.class)))
                .thenReturn(4L);
        when(jdbc.queryForObject(contains("JOIN public.fin_invoice i ON i.id = d.invoice_id AND i.outbound_delivery_id = d.id"), eq(Long.class)))
                .thenReturn(4L);
        when(jdbc.queryForObject(argThat(sql -> sql != null && sql.contains("FROM public.fin_invoice")
                && sql.contains("outbound_delivery_id IS NOT NULL OR sales_order_id IS NOT NULL")
                && !sql.contains("JOIN")), eq(Long.class))).thenReturn(4L);
        when(jdbc.queryForObject(contains("JOIN sc.outbound_delivery d ON d.id = i.outbound_delivery_id AND d.invoice_id = i.id"), eq(Long.class)))
                .thenReturn(4L);
        when(jdbc.queryForObject(argThat(sql -> sql != null && sql.trim().equals("SELECT COUNT(*) FROM public.fin_invoice")), eq(Long.class)))
                .thenReturn(44L);
        Map<String, Object> cov = service.coverage();
        assertEquals("PASS", cov.get("status"));
        assertEquals(4L, cov.get("linkedDeliveries"));
        assertEquals(4L, cov.get("linkedBatchInvoices"));
    }
}
