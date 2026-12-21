package com.jiangwei.platform.sales.tob;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import com.jiangwei.platform.supplychain.SupplyChainPlanningService;
import com.jiangwei.platform.supplychain.SupplyChainService;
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
    private SupplyChainPlanningService returnService;
    @Mock
    private SupplyChainService supplyChainService;

    private static final CurrentActor.Actor ADMIN =
            new CurrentActor.Actor(1L, "admin", "管理员", "ADMIN", null);
    private static final CurrentActor.Actor SALES_REP =
            new CurrentActor.Actor(2L, "rep", "销售代表", "SALES_REP", 1L);
    private static final CurrentActor.Actor FINANCE =
            new CurrentActor.Actor(20L, "fin", "财务", "FINANCE", null);
    private static final CurrentActor.Actor MEMBER =
            new CurrentActor.Actor(30L, "member", "普通员工", "MEMBER", null);

    private SalesTobService service() {
        return new SalesTobService(jdbc, audit, returnService, supplyChainService);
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
    void salesCannotSetCreditOnCreation() {
        var director = new CurrentActor.Actor(77L, "director", "销售总监", "SALES_DIRECTOR", null);
        var denied = assertThrows(ResponseStatusException.class,
                () -> service().createCustomer(director, Map.of("name","客户","code","X","creditLimit","100")));
        assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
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
        stubRepRegion(1L, 1L);
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("rep_id", 1L);
        existing.put("region_id", 1L);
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
        when(supplyChainService.allocateFefo(1L)).thenReturn(Map.of("id", 200L, "deliveryNo", "OUT-FEFO-1",
                "alreadyAllocated", false));
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "100000.00", false)));
        when(jdbc.update(contains("UPDATE sales.sales_order SET status = 'COMPLETED'"), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForList(contains("SELECT id, invoice_no FROM public.fin_invoice"), eq(1L)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(contains("INSERT INTO public.fin_invoice"), eq(Long.class), any(Object[].class)))
                .thenReturn(100L);

        Map<String, Object> result = service().transitionOrder(ADMIN, 1L, "COMPLETED", "完成");

        assertEquals("COMPLETED", result.get("status"));
        assertEquals("INV-SO-1", result.get("invoiceNo"));
        assertEquals(200L, result.get("deliveryId"));
        verify(supplyChainService).allocateFefo(1L);
        verify(jdbc, never()).update(contains("INSERT INTO sc.outbound_delivery"), any(Object[].class));
        verify(jdbc).update(contains("UPDATE public.fin_invoice SET outbound_delivery_id"), any(Object[].class));
    }

    @Test
    @DisplayName("FEFO 分配失败（库存/质量/召回）时订单不能完成，也不生成发票")
    void completeOrderFefoConflictAborts() {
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
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(order));
        when(supplyChainService.allocateFefo(1L)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "可用库存不足"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().transitionOrder(ADMIN, 1L, "COMPLETED", "完成"));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(jdbc, never()).update(contains("UPDATE sales.sales_order SET status = 'COMPLETED'"), any(Object[].class));
        verify(jdbc, never()).queryForObject(contains("INSERT INTO public.fin_invoice"), eq(Long.class), any(Object[].class));
    }

    @Test
    @DisplayName("仅按实际发货明细交仓库隔离，申请时不生成贷项、不提前关闭订单")
    void returnOrderHandsOffToWarehouse() {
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
        when(jdbc.queryForList(contains("b.id AS outbound_batch_id"), eq(1L)))
                .thenReturn(List.of(Map.of("delivery_id", 3L, "outbound_batch_id", 6L, "batch_no", "AB")));
        when(returnService.createReturn(anyMap()))
                .thenReturn(Map.of("id", 7L, "return_no", "R-7", "status", "CREATED"));

        Map<String, Object> result = service().returnOrder(ADMIN, 1L,
                Map.of("reason", "质量问题", "quantity", 1, "outboundBatchId", 6, "requestKey", "test"));

        assertEquals("CREATED", result.get("status"));
        assertEquals(7L, result.get("returnId"));
        assertEquals("AB", result.get("batchNo"));
        verify(returnService).createReturn(Map.of("originalDeliveryId", 3L, "outboundBatchId", 6L,
                "reason", "质量问题", "quantity", 1, "requestKey", "test"));
        verify(jdbc, never()).update(contains("UPDATE sales.sales_order"), any(Object[].class));
        verify(jdbc, never()).update(contains("INSERT INTO fin.credit_note"), any(Object[].class));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service().returnOrder(
                ADMIN, 1L, Map.of("reason", "错批次", "quantity", 1, "outboundBatchId", 25, "requestKey", "test")));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    @DisplayName("退货幂等：已是 REFUNDED 的订单再次退货返回 409，不重复生成红字贷项")
    void duplicateReturnRejected() {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", 1L);
        order.put("order_no", "SO-1");
        order.put("status", "REFUNDED");
        order.put("rep_id", 2L);
        order.put("region_id", 1L);
        order.put("customer_id", 10L);
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(1L)))
                .thenReturn(List.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().returnOrder(ADMIN, 1L, Map.of("reason", "重复退货")));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(returnService, never()).createReturn(anyMap());
        verify(jdbc, never()).queryForObject(contains("INSERT INTO sc.return_order"), eq(Long.class), any(Object[].class));
    }

    @Test
    @DisplayName("客户冻结兼容旧状态字段：status=FROZEN 即使 credit_hold=false 也拦截下单")
    void legacyFrozenStatusBlocks() {
        Map<String, Object> customer = customer(10L, "100000.00", false);
        customer.put("status", "FROZEN");
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer));

        Map<String, Object> check = service().creditCheck(ADMIN, 10L);
        assertTrue((Boolean) check.get("frozen"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createOrder(ADMIN, orderBody(10L, 1L, 1, null), null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    @DisplayName("客户创建校验 party_id 唯一、写入终端别名映射，并默认按 legacy 字段可查")
    void createCustomerValidatesPartyIdAndSyncsAlias() {
        when(jdbc.queryForList(contains("SELECT partner_id"), eq(Long.class), any(String.class))).thenReturn(List.of());
        when(jdbc.queryForObject(contains("lower(btrim(code))"),
                eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForObject(contains("party_id = ?"),
                eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForObject(contains("INSERT INTO public.md_customer"), eq(Long.class), any(Object[].class)))
                .thenReturn(9L);
        Map<String, Object> saved = customer(9L, "5000.00", false);
        saved.put("party_id", "HC-P-99-001");
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(9L))).thenReturn(List.of(saved));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "T-901");
        body.put("name", "终端测试药房");
        body.put("type", "PHARMACY");
        body.put("partyId", "HC-P-99-001");

        Map<String, Object> result = service().createCustomer(ADMIN, body);

        assertEquals(9L, result.get("id"));
        assertEquals("HC-P-99-001", result.get("party_id"));
        verify(jdbc).update(contains("INSERT INTO public.md_terminal_alias"), any(Object[].class));
    }

    @Test
    @DisplayName("party_id 重复时拒绝创建客户")
    void duplicatePartyIdRejected() {
        when(jdbc.queryForList(contains("SELECT partner_id"), eq(Long.class), any(String.class))).thenReturn(List.of());
        when(jdbc.queryForObject(contains("lower(btrim(code))"),
                eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForObject(contains("party_id = ?"),
                eq(Long.class), any(Object[].class))).thenReturn(1L);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "T-902");
        body.put("name", "重复终端");
        body.put("type", "PHARMACY");
        body.put("partyId", "HC-P-99-001");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createCustomer(ADMIN, body));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(jdbc, never()).queryForObject(contains("INSERT INTO public.md_customer"), eq(Long.class), any(Object[].class));
    }

    @Test
    @DisplayName("销售经理不可调整信用额度/冻结字段（仅财务/管理层/管理员）")
    void salesManagerCannotAdjustCredit() {
        CurrentActor.Actor manager = new CurrentActor.Actor(4L, "mgr", "经理", "SALES_MANAGER", 1L);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().updateCustomer(manager, 10L, Map.of("creditLimit", "999999")));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("信用占用随退货红字贷项释放：未收发票 200 - 贷项 200 = 占用 0")
    void creditReleasedByCreditNoteAfterReturn() {
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(customer(10L, "1000.00", false)));
        stubCredit("200.00", "0", "200.00");

        Map<String, Object> check = service().creditCheck(ADMIN, 10L);

        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) check.get("usedCredit")));
        assertEquals(0, new BigDecimal("1000.00").compareTo((BigDecimal) check.get("availableCredit")));
        assertTrue((Boolean) check.get("canCreateOrder"));
    }

    @Test
    @DisplayName("取消 PENDING 订单后状态变为 CANCELLED（释放未开票占用）并审计")
    void cancelPendingOrderReleasesCredit() {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", 1L);
        order.put("order_no", "SO-1");
        order.put("status", "PENDING");
        order.put("rep_id", 2L);
        order.put("region_id", 1L);
        order.put("customer_id", 10L);
        order.put("product_id", 1L);
        order.put("quantity", 2);
        order.put("amount", new BigDecimal("200.00"));
        when(jdbc.queryForList(contains("SELECT * FROM sales.sales_order WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(order));
        when(jdbc.update(contains("UPDATE sales.sales_order SET status = 'CANCELLED'"), any(Object[].class)))
                .thenReturn(1);

        Map<String, Object> result = service().transitionOrder(ADMIN, 1L, "CANCELLED", "客户取消");

        assertEquals("CANCELLED", result.get("status"));
        verify(jdbc).update(contains("UPDATE sales.sales_order SET status = 'CANCELLED'"), any(Object[].class));
        verify(audit).logStrictAs(eq(1L), eq("admin"), eq("ADMIN"), eq("TOB_ORDER_CANCEL"),
                eq("sales.tob"), eq(1L), anyMap());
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
