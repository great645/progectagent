package com.jiangwei.platform.sales.tob;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import com.jiangwei.platform.finance.FinanceReturnService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ToB 销售订单/信用/退货最小闭环")
class SalesTobServiceTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private AuditLogService audit;
    @Mock
    private FinanceReturnService financeReturnService;

    private static final CurrentActor.Actor ADMIN =
            new CurrentActor.Actor(1L, "admin", "管理员", "ADMIN", null);
    private static final CurrentActor.Actor SALES_REP =
            new CurrentActor.Actor(2L, "rep", "销售代表", "SALES_REP", 1L);
    private static final CurrentActor.Actor FINANCE =
            new CurrentActor.Actor(20L, "fin", "财务", "FINANCE", null);
    private static final CurrentActor.Actor MEMBER =
            new CurrentActor.Actor(30L, "member", "普通员工", "MEMBER", null);

    private SalesTobService service() {
        return new SalesTobService(jdbc, audit, financeReturnService);
    }

    private Map<String, Object> customer(long id, String limit, boolean hold) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("code", "C-" + id);
        m.put("name", "客户" + id);
        m.put("status", "ACTIVE");
        m.put("credit_limit", new BigDecimal(limit));
        m.put("credit_hold", hold);
        m.put("credit_hold_reason", hold ? "超期应收冻结" : null);
        m.put("payment_terms_days", 30);
        return m;
    }

    private Map<String, Object> product(long id, String price, String cost) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("sku_code", "PH-" + id);
        m.put("name", "药品" + id);
        m.put("unit_price", new BigDecimal(price));
        m.put("cost", new BigDecimal(cost));
        m.put("status", "ACTIVE");
        return m;
    }

    private void stubCredit(String invoiceOpen, String openOrders, String creditNotes) {
        when(jdbc.queryForObject(contains("FROM public.fin_invoice"), eq(BigDecimal.class), any(Object[].class)))
                .thenReturn(new BigDecimal(invoiceOpen));
        when(jdbc.queryForObject(contains("FROM sales.sales_order"), eq(BigDecimal.class), any(Object[].class)))
                .thenReturn(new BigDecimal(openOrders));
        when(jdbc.queryForObject(contains("FROM fin.credit_note"), eq(BigDecimal.class), any(Object[].class)))
                .thenReturn(new BigDecimal(creditNotes));
    }

    private void stubRepRegion(long repId, long regionId) {
        when(jdbc.queryForList(contains("SELECT region_id FROM public.sys_user WHERE id = ?"), eq(Long.class), any(Object[].class)))
                .thenReturn(List.of(regionId));
    }

    @Test
    @DisplayName("信用检查：占用 = 未收发票 + 未开票订单 - 红字贷项，超额度可见")
    void creditCheckComputesAvailableAndOverLimit() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", false)));
        stubCredit("30000.00", "20000.00", "5000.00");

        Map<String, Object> result = service().creditCheck(ADMIN, 10L);

        assertEquals(0, new BigDecimal("45000.00").compareTo((BigDecimal) result.get("usedCredit")));
        assertEquals(0, new BigDecimal("55000.00").compareTo((BigDecimal) result.get("availableCredit")));
        assertFalse((Boolean) result.get("frozen"));
        assertFalse((Boolean) result.get("overLimit"));
        assertTrue((Boolean) result.get("canCreateOrder"));
    }

    @Test
    @DisplayName("冻结客户信用检查标记 frozen，并禁止下单")
    void frozenCustomerBlocked() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", true)));
        stubCredit("0", "0", "0");

        Map<String, Object> check = service().creditCheck(ADMIN, 10L);
        assertTrue((Boolean) check.get("frozen"));
        assertFalse((Boolean) check.get("canCreateOrder"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createOrder(ADMIN, orderBody(10L, 1L, 2, null), null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(jdbc, never()).update(contains("INSERT INTO sales.sales_order"), any(Object[].class));
    }

    @Test
    @DisplayName("价格高于目录价被拒绝")
    void priceAboveListRejected() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", false)));
        when(jdbc.queryForList(contains("FROM sales.product WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(product(1L, "100.00", "50.00")));
        stubRepRegion(1L, 1L);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createOrder(ADMIN, orderBody(10L, 1L, 2, "120.00"), null));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(jdbc, never()).update(contains("INSERT INTO sales.sales_order"), any(Object[].class));
    }

    @Test
    @DisplayName("库存不足被拒绝")
    void insufficientStockRejected() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", false)));
        when(jdbc.queryForList(contains("FROM sales.product WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(product(1L, "100.00", "50.00")));
        stubRepRegion(1L, 1L);
        when(jdbc.queryForObject(contains("FROM public.sc_inventory"), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createOrder(ADMIN, orderBody(10L, 1L, 2, null), null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertTrue(String.valueOf(ex.getReason()).contains("库存不足"));
    }

    @Test
    @DisplayName("超信用额度被拒绝")
    void overCreditRejected() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "1000.00", false)));
        when(jdbc.queryForList(contains("FROM sales.product WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(product(1L, "100.00", "50.00")));
        stubRepRegion(1L, 1L);
        when(jdbc.queryForObject(contains("FROM public.sc_inventory"), eq(Long.class), any(Object[].class)))
                .thenReturn(1000L);
        stubCredit("900.00", "0", "0");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createOrder(ADMIN, orderBody(10L, 1L, 2, null), null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertTrue(String.valueOf(ex.getReason()).contains("信用额度"));
        verify(jdbc, never()).update(contains("INSERT INTO sales.sales_order"), any(Object[].class));
    }

    @Test
    @DisplayName("幂等键重放返回已有订单，不重复写入")
    void idempotentReplay() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", false)));
        when(jdbc.queryForList(contains("FROM sales.product WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(product(1L, "100.00", "50.00")));
        when(jdbc.queryForObject(contains("FROM public.sc_inventory"), eq(Long.class), any(Object[].class)))
                .thenReturn(100L);
        stubRepRegion(1L, 1L);
        stubCredit("0", "0", "0");
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("id", 5L);
        existing.put("order_no", "SO-EXIST");
        existing.put("customer_id", 10L);
        existing.put("product_id", 1L);
        existing.put("quantity", 2);
        existing.put("amount", new BigDecimal("200.00"));
        existing.put("status", "PENDING");
        when(jdbc.queryForList(contains("FROM sales.sales_order WHERE idempotency_key = ?"), eq("idem-1")))
                .thenReturn(List.of(existing));

        Map<String, Object> result = service().createOrder(ADMIN, orderBody(10L, 1L, 2, null), "idem-1");

        assertEquals(Boolean.TRUE, result.get("idempotent"));
        assertEquals(5L, result.get("id"));
        verify(jdbc, never()).update(contains("INSERT INTO sales.sales_order"), any(Object[].class));
    }

    @Test
    @DisplayName("销售代表只能访问本人订单，跨人订单 403")
    void salesRepCannotAccessOthersOrder() {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", 1L);
        order.put("order_no", "SO-1");
        order.put("status", "PENDING");
        order.put("rep_id", 9L);
        order.put("region_id", 1L);
        order.put("customer_id", 10L);
        order.put("amount", new BigDecimal("200.00"));
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().transitionOrder(SALES_REP, 1L, "CONFIRMED", "确认"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    @DisplayName("订单状态机：PENDING 不能直接 COMPLETED")
    void invalidTransitionRejected() {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", 1L);
        order.put("order_no", "SO-1");
        order.put("status", "PENDING");
        order.put("rep_id", 2L);
        order.put("region_id", 1L);
        order.put("customer_id", 10L);
        order.put("amount", new BigDecimal("200.00"));
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().transitionOrder(ADMIN, 1L, "COMPLETED", null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    @DisplayName("完成订单生成/关联发票与出库单")
    void completeOrderCreatesInvoiceAndDelivery() {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", 1L);
        order.put("order_no", "SO-1");
        order.put("status", "CONFIRMED");
        order.put("rep_id", 2L);
        order.put("region_id", 1L);
        order.put("customer_id", 10L);
        order.put("product_id", 1L);
        order.put("quantity", 2);
        order.put("amount", new BigDecimal("200.00"));
        order.put("cost", new BigDecimal("100.00"));
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(order));
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", false)));
        when(jdbc.update(contains("UPDATE sales.sales_order SET status = 'COMPLETED'"), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForList(contains("SELECT id, invoice_no FROM public.fin_invoice"), eq(1L)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(contains("INSERT INTO public.fin_invoice"), eq(Long.class), any(Object[].class)))
                .thenReturn(100L);
        when(jdbc.queryForList(contains("SELECT id FROM sc.outbound_delivery"), eq(Long.class), eq(1L)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(contains("INSERT INTO sc.outbound_delivery"), eq(Long.class), any(Object[].class)))
                .thenReturn(200L);

        Map<String, Object> result = service().transitionOrder(ADMIN, 1L, "COMPLETED", "完成");

        assertEquals("COMPLETED", result.get("status"));
        assertEquals("INV-SO-1", result.get("invoiceNo"));
        assertEquals(200L, result.get("deliveryId"));
        verify(jdbc).update(contains("UPDATE public.fin_invoice SET outbound_delivery_id"), any(Object[].class));
    }

    @Test
    @DisplayName("退货复用 sc.return_order + 财务红字贷项并回写 REFUNDED")
    void returnOrderLinksFinanceCreditNote() {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", 1L);
        order.put("order_no", "SO-1");
        order.put("status", "COMPLETED");
        order.put("rep_id", 2L);
        order.put("region_id", 1L);
        order.put("customer_id", 10L);
        order.put("customer_name", "客户10");
        order.put("product_id", 1L);
        order.put("quantity", 2);
        order.put("unit_price", new BigDecimal("100.00"));
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(order));
        when(jdbc.queryForList(contains("SELECT id FROM sc.outbound_delivery WHERE sales_order_id"), eq(Long.class), eq(1L)))
                .thenReturn(List.of(3L));
        when(jdbc.queryForObject(contains("INSERT INTO sc.return_order"), eq(Long.class), any(Object[].class)))
                .thenReturn(7L);
        when(financeReturnService.reverseReturn(eq(7L), anyMap()))
                .thenReturn(Map.of("creditNoteNo", "CN-1", "amount", new BigDecimal("200.00")));
        when(jdbc.update(contains("UPDATE sales.sales_order SET status = 'REFUNDED'"), any(Object[].class)))
                .thenReturn(1);

        Map<String, Object> result = service().returnOrder(ADMIN, 1L, Map.of("reason", "质量问题"));

        assertEquals("REFUNDED", result.get("status"));
        assertEquals(7L, result.get("returnId"));
        assertEquals(0, new BigDecimal("200.00").compareTo((BigDecimal) result.get("refundAmount")));
        verify(financeReturnService).reverseReturn(eq(7L), anyMap());
    }

    @Test
    @DisplayName("销售代表无权冻结客户信用；财务无权创建订单；普通员工无权查看")
    void rolePermissions() {
        ResponseStatusException ex1 = assertThrows(ResponseStatusException.class,
                () -> service().setCreditHold(SALES_REP, 10L, true, "冻结"));
        assertEquals(HttpStatus.FORBIDDEN, ex1.getStatusCode());
        ResponseStatusException ex2 = assertThrows(ResponseStatusException.class,
                () -> service().createOrder(FINANCE, orderBody(10L, 1L, 1, null), null));
        assertEquals(HttpStatus.FORBIDDEN, ex2.getStatusCode());
        ResponseStatusException ex3 = assertThrows(ResponseStatusException.class,
                () -> service().listOrders(MEMBER, 0, 20, null, null));
        assertEquals(HttpStatus.FORBIDDEN, ex3.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    private Map<String, Object> orderBody(long customerId, long productId, int quantity, String unitPrice) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customerId", customerId);
        body.put("productId", productId);
        body.put("quantity", quantity);
        if (unitPrice != null) body.put("unitPrice", unitPrice);
        return body;
    }
}
