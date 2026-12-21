package com.jiangwei.platform.supplychain;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 供应链 P1 单元测试：采购 PO/GRN/资质阻断、参数化供应商评价、补货动态刷新/转 PO、
 * 退货闭环、召回状态机、BOM 报工校验。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SupplyChain P1 测试")
class SupplyChainP1ServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private SupplyChainProcurementService procurementServiceMock;

    @Mock
    private com.jiangwei.platform.finance.FinanceReturnService finance;
    private SupplyChainProcurementService procurement;
    private SupplyChainPlanningService planning;

    @BeforeEach
    void setUp() {
        procurement = new SupplyChainProcurementService(jdbcTemplate, auditLogService);
        planning = new SupplyChainPlanningService(jdbcTemplate, auditLogService, procurementServiceMock, finance);
    }

    private Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private ResponseStatusException expectStatus(int status, Runnable action) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, ex.getStatusCode().value());
        return ex;
    }

    private Date future(int days) {
        return Date.valueOf(LocalDate.now().plusDays(days));
    }

    private void stubSupplier(long supplierId, String status) {
        when(jdbcTemplate.queryForList(contains("SELECT id, code, name, status FROM public.md_supplier WHERE id = ?"),
                eq(supplierId))).thenReturn(new ArrayList<>(List.of(
                map("id", supplierId, "code", "S-" + supplierId, "name", "供应商" + supplierId, "status", status))));
    }

    // ==================== PO / GRN / 资质 ====================

    @Test
    @DisplayName("PO：供应商资质过期阻断（409），不留成功审计")
    void createPurchaseOrder_blocksExpiredQualification() {
        stubSupplier(3L, "ACTIVE");
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date"),
                eq(3L))).thenReturn(new ArrayList<>(List.of(
                map("license_type", "GSP", "license_no", "GSP-S-003", "expiry_date", Date.valueOf("2026-10-01")))));
        Map<String, Object> body = map("supplierId", 3L,
                "items", List.of(map("lineType", "MATERIAL", "materialId", 3L, "quantity", 100, "unitCost", 10)));

        ResponseStatusException ex = expectStatus(409, () -> procurement.createPurchaseOrder(body));
        assertTrue(ex.getReason().contains("资质"));
        verify(jdbcTemplate, never()).update(contains("INSERT INTO public.sc_purchase_order"), any(Object[].class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("PO：供应商缺少首营资质阻断（409）")
    void createPurchaseOrder_blocksMissingQualification() {
        stubSupplier(3L, "ACTIVE");
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date"),
                eq(3L))).thenReturn(new ArrayList<>());
        Map<String, Object> body = map("supplierId", 3L,
                "items", List.of(map("lineType", "MATERIAL", "materialId", 3L, "quantity", 10)));
        ResponseStatusException ex = expectStatus(409, () -> procurement.createPurchaseOrder(body));
        assertTrue(ex.getReason().contains("缺少"));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("PO：特批必须有原因；有原因时允许并留痕审计")
    void createPurchaseOrder_specialApprovalRequiresReasonAndAudits() {
        stubSupplier(3L, "ACTIVE");
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date"),
                eq(3L))).thenReturn(new ArrayList<>(List.of(
                map("license_type", "GSP", "license_no", "GSP-S-003", "expiry_date", Date.valueOf("2026-10-01")))));
        Map<String, Object> body = map("supplierId", 3L, "specialApproval", true,
                "items", List.of(map("lineType", "MATERIAL", "materialId", 3L, "quantity", 100, "unitCost", 10)));
        expectStatus(422, () -> procurement.createPurchaseOrder(body));

        body.put("specialReason", "临床急需特批");
        when(jdbcTemplate.queryForList(contains("SELECT id, code, name, unit, status FROM sc.material WHERE id = ?"),
                eq(3L))).thenReturn(new ArrayList<>(List.of(
                map("id", 3L, "code", "RM-003", "name", "羟丙甲纤维素", "unit", "kg", "status", "ACTIVE"))));
        when(jdbcTemplate.queryForObject(contains("SELECT nextval(pg_get_serial_sequence('public.sc_purchase_order','id'))"),
                eq(Long.class))).thenReturn(99L);
        when(jdbcTemplate.update(contains("INSERT INTO public.sc_purchase_order"), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.update(contains("INSERT INTO sc.purchase_order_line"), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("FROM public.sc_purchase_order po"), eq(99L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 99L, "po_no", "PO-2026-099",
                        "approval_status", "PENDING", "special_approval", true))));
        when(jdbcTemplate.queryForList(contains("FROM sc.purchase_order_line l"), eq(99L)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForList(contains("FROM sc.inbound_receipt WHERE purchase_order_id = ?"), eq(99L)))
                .thenReturn(new ArrayList<>());

        Map<String, Object> result = procurement.createPurchaseOrder(body);
        assertEquals(true, ((Map<?, ?>) result.get("order")).get("special_approval"));
        verify(jdbcTemplate, atLeastOnce()).update(contains("INSERT INTO public.sc_purchase_order"), any(Object[].class));
        verify(auditLogService).logStrict(eq("PO_CREATE"), eq("sc.purchase_order"), eq(99L), contains("特批"));
    }

    @Test
    @DisplayName("PO 审批：资质过期阻断，返回 409")
    void approvePurchaseOrder_blocksExpiredQualification() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM public.sc_purchase_order WHERE id = ? FOR UPDATE"), eq(11L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 11L, "po_no", "PO-2026-011",
                        "supplier_id", 3L, "status", "OPEN", "approval_status", "PENDING",
                        "special_approval", false))));
        stubSupplier(3L, "ACTIVE");
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date"),
                eq(3L))).thenReturn(new ArrayList<>(List.of(
                map("license_type", "GSP", "license_no", "GSP-S-003", "expiry_date", Date.valueOf("2026-10-01")))));
        expectStatus(409, () -> procurement.approvePurchaseOrder(11L, null));
        verify(jdbcTemplate, never()).update(contains("UPDATE public.sc_purchase_order"), any(Object[].class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("GRN 放行：供应商资质过期在放行时阻断（409）")
    void releaseInboundReceipt_blocksExpiredQualification() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.inbound_receipt WHERE id = ? FOR UPDATE"), eq(5L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 5L, "receipt_no", "GRN-2026-005",
                        "supplier_id", 3L, "warehouse_id", 1L, "purchase_order_id", null,
                        "status", "RECEIVED", "quality_status", "PENDING"))));
        stubSupplier(3L, "ACTIVE");
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date"),
                eq(3L))).thenReturn(new ArrayList<>(List.of(
                map("license_type", "GSP", "license_no", "GSP-S-003", "expiry_date", Date.valueOf("2026-10-01")))));
        expectStatus(409, () -> procurement.releaseInboundReceipt(5L));
        verify(jdbcTemplate, never()).update(contains("INSERT INTO sc.material_inventory"), any(Object[].class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("GRN 放行：写入原料库存台账、回写 PO 行/头状态并审计")
    void releaseInboundReceipt_writesMaterialInventoryAndUpdatesPo() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.inbound_receipt WHERE id = ? FOR UPDATE"), eq(5L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 5L, "receipt_no", "GRN-2026-005",
                        "supplier_id", 1L, "warehouse_id", 1L, "purchase_order_id", 11L,
                        "status", "RECEIVED", "quality_status", "PENDING"))));
        when(jdbcTemplate.queryForList(contains("SELECT * FROM public.sc_purchase_order WHERE id = ? FOR UPDATE"), eq(11L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 11L, "po_no", "PO-2026-011",
                        "supplier_id", 1L, "approval_status", "APPROVED", "status", "OPEN",
                        "special_approval", false))));
        stubSupplier(1L, "ACTIVE");
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date"),
                eq(1L))).thenReturn(new ArrayList<>(List.of(
                map("license_type", "GSP", "license_no", "GSP-S-001", "expiry_date", future(365)))));
        when(jdbcTemplate.queryForList(contains("FROM sc.inbound_receipt_line WHERE receipt_id = ? ORDER BY id FOR UPDATE"),
                eq(5L))).thenReturn(new ArrayList<>(List.of(map(
                "id", 9L, "material_id", 1L, "drug_id", null, "po_line_id", 20L,
                "batch_no", "M-RM-001-2026-NEW", "quantity", new BigDecimal("100.0000"),
                "expiry_date", future(365), "production_date", Date.valueOf("2026-11-01"),
                "unit_cost", new BigDecimal("12.50"), "unit", "kg", "batch_id", 1L))));
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.purchase_order_line WHERE id = ? FOR UPDATE"), eq(20L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 20L, "quantity", new BigDecimal("200.0000"),
                        "received_qty", new BigDecimal("0.0000")))));
        when(jdbcTemplate.queryForMap(contains("SELECT COALESCE(SUM(received_qty), 0) AS received"), eq(11L)))
                .thenReturn(map("received", new BigDecimal("100.0000"), "ordered", new BigDecimal("200.0000"),
                        "all_received", false));
        when(jdbcTemplate.queryForList(contains("FROM sc.inbound_receipt r"), eq(5L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 5L, "receipt_no", "GRN-2026-005",
                        "status", "RELEASED", "quality_status", "RELEASED"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.inbound_receipt_line l"), eq(5L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 9L, "batch_no", "M-RM-001-2026-NEW",
                        "quality_status", "RELEASED"))));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        Map<String, Object> result = procurement.releaseInboundReceipt(5L);

        assertEquals("RELEASED", ((Map<?, ?>) result.get("receipt")).get("status"));
        verify(jdbcTemplate).update(contains("INSERT INTO sc.material_inventory"), any(Object[].class));
        verify(jdbcTemplate).update(contains("UPDATE sc.purchase_order_line"), any(Object[].class));
        verify(jdbcTemplate).update(contains("UPDATE public.sc_purchase_order"), any(Object[].class));
        verify(auditLogService).logStrict(eq("GRN_RELEASE"), eq("sc.inbound_receipt"), eq(5L), contains("放行"));
    }

    @Test
    @DisplayName("供应商评价：按传入周期刷新并写审计")
    void refreshSupplierEvals_usesRequestedPeriod() {
        when(jdbcTemplate.queryForList(contains("FROM public.md_supplier WHERE status = 'ACTIVE' ORDER BY id")))
                .thenReturn(new ArrayList<>(List.of(map("id", 1L, "code", "S-001", "name", "供应商1"))));
        when(jdbcTemplate.queryForList(contains("AS on_time_po"),
                any(java.sql.Date.class), any(java.sql.Date.class)))
                .thenReturn(new ArrayList<>(List.of(map("supplier_id", 1L, "total_po", 2L,
                        "delivered_po", 2L, "on_time_po", 1L))));
        when(jdbcTemplate.queryForList(contains("AS released_receipt"),
                any(java.sql.Date.class), any(java.sql.Date.class)))
                .thenReturn(new ArrayList<>(List.of(map("supplier_id", 1L, "total_receipt", 2L,
                        "released_receipt", 2L))));
        when(jdbcTemplate.queryForList(contains("FROM sc.purchase_order_line l"),
                any(java.sql.Date.class), any(java.sql.Date.class)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.update(contains("INSERT INTO sc.supplier_eval"), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("FROM sc.supplier_eval e JOIN public.md_supplier s"), eq("2026-11")))
                .thenReturn(new ArrayList<>(List.of(map("supplier_id", 1L, "period_month", "2026-11",
                        "score", new BigDecimal("87.50"), "grade", "B"))));

        List<Map<String, Object>> rows = procurement.refreshSupplierEvals("2026-11");

        assertEquals(1, rows.size());
        assertEquals("2026-11", rows.get(0).get("period_month"));
        verify(jdbcTemplate).update(contains("INSERT INTO sc.supplier_eval"), any(Object[].class));
        verify(auditLogService).logStrict(eq("SUPPLIER_EVAL_REFRESH"), eq("sc.supplier_eval"), eq("2026-11"),
                contains("2026-11"));
        expectStatus(422, () -> procurement.refreshSupplierEvals("2026/11"));
    }

    // ==================== 补货 ====================

    @Test
    @DisplayName("补货：按可用库存+在途PO+真实销量动态刷新（不再静态快照）")
    void refreshReplenishment_computesDynamicSuggestion() {
        when(jdbcTemplate.queryForList(contains("SELECT MAX(order_date) AS max_date")))
                .thenReturn(new ArrayList<>(List.of(map("max_date", Date.valueOf("2026-06-05")))));
        when(jdbcTemplate.queryForList(contains("COALESCE(SUM(quantity), 0) AS sales_qty"),
                any(java.sql.Date.class), any(java.sql.Date.class)))
                .thenReturn(new ArrayList<>(List.of(map("product_id", 1L, "sales_qty", new BigDecimal("300")))));
        when(jdbcTemplate.queryForList(contains("SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)) AS available")))
                .thenReturn(new ArrayList<>(List.of(map("drug_id", 1L, "warehouse_id", 1L, "available", new BigDecimal("100")))));
        when(jdbcTemplate.queryForList(contains("AS in_transit")))
                .thenReturn(new ArrayList<>(List.of(map("drug_id", 1L, "in_transit", new BigDecimal("50")))));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("FROM sc.replenishment_plan r")))
                .thenReturn(new ArrayList<>(List.of(map("id", 1L, "product_id", 1L, "suggested_qty", 237L,
                        "basis", "动态规则", "status", "SUGGESTED"))));

        List<Map<String, Object>> plans = planning.refreshReplenishment();

        assertFalse(plans.isEmpty());
        verify(jdbcTemplate).update(contains("INSERT INTO sc.replenishment_plan"), any(Object[].class));
        verify(auditLogService).logStrict(eq("REPLENISHMENT_REFRESH"), eq("sc.replenishment_plan"), any(),
                contains("近90天销量"));
    }

    @Test
    @DisplayName("补货转 PO：仅 SUGGESTED 可转，成功后状态 CONVERTED 并记录 PO")
    void replenishmentToPurchaseOrder_convertsSuggestion() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.replenishment_plan WHERE id = ? FOR UPDATE"), eq(7L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 7L, "product_id", 1L, "warehouse_id", 1L,
                        "suggested_qty", 300, "status", "SUGGESTED", "lead_time_days", 7))));
        when(jdbcTemplate.queryForList(contains("SELECT COALESCE(cost, 0) FROM sales.product WHERE id = ?"),
                eq(BigDecimal.class), eq(1L))).thenReturn(List.of(new BigDecimal("15.50")));
        when(procurementServiceMock.createPurchaseOrder(any()))
                .thenReturn(map("order", map("id", 55L, "po_no", "PO-2026-055")));
        when(jdbcTemplate.update(contains("UPDATE sc.replenishment_plan"), any(Object[].class))).thenReturn(1);

        Map<String, Object> result = planning.replenishmentToPurchaseOrder(7L, new LinkedHashMap<>());

        assertEquals("CONVERTED", result.get("status"));
        assertEquals(55L, ((Map<?, ?>) ((Map<?, ?>) result.get("purchaseOrder")).get("order")).get("id"));
        verify(jdbcTemplate).update(contains("UPDATE sc.replenishment_plan"), any(Object[].class));
        verify(auditLogService).logStrict(eq("REPLENISHMENT_TO_PO"), eq("sc.replenishment_plan"), eq(7L), contains("55"));
    }

    // ==================== 退货闭环 ====================

    @Test
    @DisplayName("退货创建：关联出库单派生产品/批次/客户，数量校验并审计")
    void createReturn_fromDeliveryAndQuantityCheck() {
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery d"), eq(1L), eq("B20260101"), eq("B20260101"), eq(null), eq(null)))
                .thenReturn(new ArrayList<>(List.of(map(
                "delivery_id", 1L, "delivery_no", "OUT-DEMO-1470", "warehouse_id", 1L,
                "delivery_status", "DELIVERED", "product_id", 1L, "customer_name", "上海某科技公司",
                "batch_no", "B20260101", "shipped_qty", 2, "outbound_batch_id", 1L))));
        when(jdbcTemplate.queryForObject(contains("COALESCE(SUM(quantity), 0) FROM sc.return_order"),
                eq(Integer.class), eq(1L), eq(1L), eq("B20260101"))).thenReturn(0);
        when(jdbcTemplate.queryForObject(contains("SELECT nextval(pg_get_serial_sequence('sc.return_order','id'))"),
                eq(Long.class))).thenReturn(100L);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("FROM sc.return_order r"), eq(100L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 100L, "return_no", "RET-2026-100",
                        "status", "CREATED", "finance_status", "PENDING"))));

        Map<String, Object> body = map("originalDeliveryId", 1L, "batchNo", "B20260101",
                "quantity", 1, "reason", "包装破损");
        Map<String, Object> result = planning.createReturn(body);

        assertEquals("CREATED", result.get("status"));
        verify(jdbcTemplate).update(contains("INSERT INTO sc.return_order"), any(Object[].class));
        verify(auditLogService).logStrict(eq("RETURN_CREATE"), eq("sc.return_order"), eq(100L), contains("RET-2026-100"));

        // 超过原出库数量 -> 409
        body.put("quantity", 5);
        when(jdbcTemplate.queryForObject(contains("COALESCE(SUM(quantity), 0) FROM sc.return_order"),
                eq(Integer.class), eq(1L), eq(1L), eq("B20260101"))).thenReturn(0);
        expectStatus(409, () -> planning.createReturn(body));
    }

    @Test
    @DisplayName("退货处置：检验 PASS 后回库增加原库存，并审计")
    void disposeReturn_restockIncreasesInventory() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE"), eq(5L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 5L, "return_no", "RET-2026-005",
                        "status", "INSPECTED", "product_id", 1L, "batch_no", "B20260101",
                        "quantity", 1, "warehouse_id", 1L))));
        when(jdbcTemplate.queryForList(contains("SELECT * FROM public.sc_inventory"), eq(1L), eq("B20260101"), eq(1L), eq(null), eq(null), eq("B20260101")))
                .thenReturn(new ArrayList<>(List.of(map("id", 1L, "quantity", 11998,
                        "expiry_date", future(365), "quality_status", "AVAILABLE", "status", "AVAILABLE"))));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM sc.recall_task"),
                eq(Integer.class), eq("B20260101"))).thenReturn(0);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("FROM sc.return_order r"), eq(5L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 5L, "status", "RESTOCKED",
                        "disposition", "RESTOCK"))));

        Map<String, Object> result = planning.disposeReturn(5L, map("disposition", "RESTOCK"));

        assertEquals("RESTOCKED", result.get("status"));
        verify(jdbcTemplate).update(contains("UPDATE public.sc_inventory"), any(Object[].class));
        verify(auditLogService).logStrict(eq("RETURN_DISPOSE"), eq("sc.return_order"), eq(5L), contains("RESTOCK"));
    }

    @Test
    @DisplayName("退货状态机：未隔离/质检不可越级处置")
    void returnStateMachine_blocksInvalidTransitions() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE"), eq(6L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 6L, "return_no", "RET-2026-006",
                        "status", "CREATED", "quantity", 1))));
        expectStatus(409, () -> planning.inspectReturn(6L, map("result", "PASS")));
        expectStatus(409, () -> planning.disposeReturn(6L, map("disposition", "DESTROY")));
        verify(jdbcTemplate, never()).update(contains("UPDATE sc.return_order"), any(Object[].class));
    }

    @Test
    @DisplayName("退货财务：处置完成后记录红冲/追回并关闭")
    void processReturnFinance_closesAfterDisposition() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE"), eq(7L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 7L, "return_no", "RET-2026-007",
                        "status", "RESTOCKED", "finance_status", "PENDING"))));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("FROM sc.return_order r"), eq(7L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 7L, "status", "CLOSED",
                        "finance_status", "REVERSED", "refund_amount", new BigDecimal("100.00")))));

        Map<String, Object> result = planning.processReturnFinance(7L,
                map("financeStatus", "REVERSED", "refundAmount", 100, "financeReference", "CN-001"));

        assertEquals("CLOSED", result.get("status"));
        assertEquals("REVERSED", result.get("finance_status"));
        verify(finance).reverseReturn(eq(7L), any());
        verify(jdbcTemplate, never()).update(contains("UPDATE sc.return_order"), any(Object[].class));
    }

    // ==================== 召回状态机 ====================

    @Test
    @DisplayName("召回：OPEN→NOTIFIED→RECALLING→CLOSED 状态流转与审计")
    void recallLifecycle_notifyStartClose() {
        when(jdbcTemplate.queryForList(contains("FROM sc.recall_task WHERE id = ? FOR UPDATE"), eq(1L)))
                .thenReturn(
                        new ArrayList<>(List.of(map("id", 1L, "recall_no", "RECALL-2026-001",
                                "status", "OPEN", "batch_no", "B20260115"))),
                        new ArrayList<>(List.of(map("id", 1L, "recall_no", "RECALL-2026-001",
                                "status", "NOTIFIED", "batch_no", "B20260115"))),
                        new ArrayList<>(List.of(map("id", 1L, "recall_no", "RECALL-2026-001",
                                "status", "RECALLING", "batch_no", "B20260115"))));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("SELECT r.*, p.name AS product_name"), eq(1L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 1L, "status", "NOTIFIED"))));
        when(jdbcTemplate.queryForList(contains("FROM public.sc_inventory i"), eq("B20260115")))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery_batch b"), eq("B20260115")))
                .thenReturn(new ArrayList<>());

        SupplyChainService service = new SupplyChainService(jdbcTemplate, auditLogService);
        service.notifyRecall(1L);
        service.startRecall(1L);
        service.closeRecall(1L, "完成回收", new BigDecimal("10"));

        verify(auditLogService).logStrict(eq("RECALL_NOTIFY"), eq("sc.recall_task"), eq(1L), contains("通知召回"));
        verify(auditLogService).logStrict(eq("RECALL_START"), eq("sc.recall_task"), eq(1L), contains("启动召回"));
        verify(auditLogService).logStrict(eq("RECALL_CLOSE"), eq("sc.recall_task"), eq(1L), contains("完成回收"));
    }

    @Test
    @DisplayName("召回：未通知不能直接启动/关闭（409）")
    void recallLifecycle_blocksInvalidTransition() {
        when(jdbcTemplate.queryForList(contains("FROM sc.recall_task WHERE id = ? FOR UPDATE"), eq(2L)))
                .thenReturn(new ArrayList<>(List.of(map("id", 2L, "recall_no", "RECALL-2026-002",
                        "status", "OPEN", "batch_no", "B20260115"))));
        SupplyChainService service = new SupplyChainService(jdbcTemplate, auditLogService);
        expectStatus(409, () -> service.startRecall(2L));
        expectStatus(409, () -> service.closeRecall(2L, "越级关闭"));
        verifyNoInteractions(auditLogService);
    }

    // ==================== BOM 报工 ====================

    @Test
    @DisplayName("BOM 报工：未配置 BOM 阻断（409）")
    void reportWithBom_blocksMissingBom() {
        when(jdbcTemplate.queryForList(contains("SELECT * FROM sc.production_order WHERE order_no = ? FOR UPDATE"),
                eq("MO-NO-BOM"))).thenReturn(new ArrayList<>(List.of(map(
                "id", 1L, "order_no", "MO-NO-BOM", "product_id", 20L,
                "planned_qty", 100, "reported_qty", 0, "status", "PLANNED"))));
        when(jdbcTemplate.queryForObject(contains("SELECT (SELECT COUNT(*) FROM sc.production_report WHERE batch_no = ?)"),
                eq(Integer.class), eq("B-NO-BOM"), eq("B-NO-BOM"), eq("B-NO-BOM"))).thenReturn(0);
        when(jdbcTemplate.queryForList(contains("FROM sc.bom b JOIN sc.material m"), eq(20L)))
                .thenReturn(new ArrayList<>());

        ResponseStatusException ex = expectStatus(409, () -> planning.reportWithBom(
                map("orderNo", "MO-NO-BOM", "batchNo", "B-NO-BOM", "reportQty", 10)));
        assertTrue(ex.getReason().contains("BOM"));
        verifyNoInteractions(auditLogService);
    }
}
