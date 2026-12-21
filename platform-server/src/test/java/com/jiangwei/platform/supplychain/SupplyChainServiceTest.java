package com.jiangwei.platform.supplychain;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SupplyChainService P0 单元测试（不启动 Spring 上下文，使用 Mockito 模拟 JdbcTemplate）。
 * 覆盖：近效期可用/FEFO 安全扣减、幂等与并发冲突、追溯链（含检验/原料/供应商）、
 * 隔离原料阻断、HOLD 检验写库存。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SupplyChainService P0 测试")
class SupplyChainServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private SupplyChainService service;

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

    @Test
    void refusesStockBeforeOrderConfirmation() {
        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(9L)))
                .thenReturn(List.of(Map.of("id", 9L, "status", "PENDING")));
        org.junit.jupiter.api.Assertions.assertThrows(ResponseStatusException.class, () -> service.allocateFefo(9L));
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("FEFO：同一订单已有有效出库单时幂等返回，不重复扣库存")
    void allocateFefo_idempotentExistingDelivery() {
        Map<String, Object> order = map(
                "id", 1471L, "order_no", "ORD-B01-002", "product_id", 12L,
                "quantity", 10, "status", "COMPLETED", "customer_name", "南京运动装备店");
        Map<String, Object> existing = map(
                "id", 2L, "delivery_no", "OUT-FEFO-1471", "sales_order_id", 1471L,
                "delivery_date", Date.valueOf("2026-12-10"), "status", "DELIVERED", "warehouse_id", 4L);

        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(1471L)))
                .thenReturn(new ArrayList<>(List.of(order)));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery"), eq(1471L)))
                .thenReturn(new ArrayList<>(List.of(existing)));

        Map<String, Object> result = service.allocateFefo(1471L);

        assertEquals(true, result.get("alreadyAllocated"));
        assertEquals("OUT-FEFO-1471", result.get("deliveryNo"));
        assertEquals(List.of("OUT-FEFO-1471"), result.get("deliveryNos"));
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
        verify(jdbcTemplate, never()).update(contains("UPDATE public.sc_inventory"), any(Object[].class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("FEFO：退款/取消订单禁止出库（409）")
    void allocateFefo_refundedOrderConflict() {
        Map<String, Object> order = map(
                "id", 1479L, "order_no", "ORD-B01-010", "product_id", 15L,
                "quantity", 3, "status", "REFUNDED", "customer_name", "苏州某精品店");
        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(1479L)))
                .thenReturn(new ArrayList<>(List.of(order)));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery"), eq(1479L)))
                .thenReturn(new ArrayList<>());

        ResponseStatusException ex = expectStatus(409, () -> service.allocateFefo(1479L));
        assertTrue(ex.getReason().contains("REFUNDED"));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("FEFO：订单不存在返回 404")
    void allocateFefo_orderNotFound() {
        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(999999L)))
                .thenReturn(new ArrayList<>());
        expectStatus(404, () -> service.allocateFefo(999999L));
    }

    @Test
    @DisplayName("FEFO：近效期批次可用（质量/效期分离）且使用安全条件扣减")
    void allocateFefo_nearExpiryBatchIsUsableAndDeductsSafely() {
        Map<String, Object> order = map(
                "id", 1474L, "order_no", "ORD-B01-005", "product_id", 8L,
                "quantity", 5, "status", "CONFIRMED", "customer_name", "上海测试医院");
        // 近效期、质量可用、锁定 2（可用 8），订单 5 可分配
        Map<String, Object> batch = map(
                "id", 3L, "warehouse_id", 1L, "batch_no", "B-NEAR-001", "quantity", 10,
                "locked_qty", 2, "unit_cost", new BigDecimal("23.00"),
                "expiry_date", Date.valueOf("2026-12-31"), "zone_type", "COLD",
                "quality_status", "AVAILABLE", "status", "NEAR_EXPIRY", "drug_id", 8L);

        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(1474L)))
                .thenReturn(new ArrayList<>(List.of(order)));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery"), eq(1474L)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForObject(contains("SELECT CASE WHEN EXISTS"), eq(String.class), eq(8L)))
                .thenReturn("COLD");
        when(jdbcTemplate.queryForList(contains("ORDER BY i.expiry_date ASC, i.id ASC"), eq(8L), eq("COLD")))
                .thenReturn(new ArrayList<>(List.of(batch)));
        when(jdbcTemplate.queryForObject(contains("SELECT EXISTS (SELECT 1 FROM sc.outbound_delivery WHERE delivery_no"),
                eq(Boolean.class), anyString())).thenReturn(false);
        when(jdbcTemplate.queryForObject(contains("INSERT INTO sc.outbound_delivery"),
                eq(Long.class), any(), any(), any(), any())).thenReturn(100L);
        when(jdbcTemplate.update(contains("UPDATE public.sc_inventory"),
                any(), any(), any(), any())).thenReturn(1);

        Map<String, Object> result = service.allocateFefo(1474L);

        assertEquals(false, result.get("alreadyAllocated"));
        assertEquals("OUT-FEFO-1474", result.get("deliveryNo"));
        assertEquals(5, result.get("totalAllocated"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> allocated = (List<Map<String, Object>>) result.get("allocated");
        assertEquals(1, allocated.size());
        assertEquals(5, allocated.get(0).get("allocatedQty"));
        assertEquals(3L, allocated.get(0).get("id"));

        // 候选 SQL 必须同时纳入 NEAR_EXPIRY、有效期、锁定数量、召回、检验 PASS/HOLD 与温区条件
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).queryForList(sqlCaptor.capture(), eq(8L), eq("COLD"));
        String candidateSql = sqlCaptor.getValue();
        assertTrue(candidateSql.contains("'AVAILABLE', 'NEAR_EXPIRY'"));
        assertTrue(candidateSql.contains("i.expiry_date > CURRENT_DATE"));
        assertTrue(candidateSql.contains("COALESCE(i.locked_qty, 0)"));
        assertTrue(candidateSql.contains("FOR UPDATE"));
        assertTrue(candidateSql.contains("sc.quality_inspection"));
        assertTrue(candidateSql.contains("result = 'PASS'"));
        assertTrue(candidateSql.contains("'HOLD', 'FAIL', 'REJECTED'"));
        assertTrue(candidateSql.contains("sc.recall_task"));
        assertTrue(candidateSql.contains("zone_type"));

        verify(auditLogService).logStrict(eq("FEFO_ALLOCATE"), eq("sc.outbound_delivery"), eq(100L),
                contains("FEFO 出库"));
    }

    @Test
    @DisplayName("FEFO：库存不足返回 409 而非 200 error")
    void allocateFefo_insufficientStockConflict() {
        Map<String, Object> order = map(
                "id", 1475L, "order_no", "ORD-B01-006", "product_id", 5L,
                "quantity", 4, "status", "CONFIRMED", "customer_name", "杭州某电商");
        Map<String, Object> batch = map(
                "id", 13L, "warehouse_id", 4L, "batch_no", "B20260220", "quantity", 2,
                "locked_qty", 0, "unit_cost", new BigDecimal("6.00"),
                "expiry_date", Date.valueOf("2027-02-19"), "zone_type", "NORMAL",
                "quality_status", "AVAILABLE", "status", "AVAILABLE", "drug_id", 5L);
        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(1475L)))
                .thenReturn(new ArrayList<>(List.of(order)));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery"), eq(1475L)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForObject(contains("SELECT CASE WHEN EXISTS"), eq(String.class), eq(5L)))
                .thenReturn("NORMAL");
        when(jdbcTemplate.queryForList(contains("ORDER BY i.expiry_date ASC, i.id ASC"), eq(5L), eq("NORMAL")))
                .thenReturn(new ArrayList<>(List.of(batch)));

        ResponseStatusException ex = expectStatus(409, () -> service.allocateFefo(1475L));
        assertTrue(ex.getReason().contains("可用库存不足"));
        verify(jdbcTemplate, never()).update(contains("UPDATE public.sc_inventory"), any(), any(), any(), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("FEFO：并发扣减影响 0 行时返回 409，不生成审计成功记录")
    void allocateFefo_conditionalUpdateConflict() {
        Map<String, Object> order = map(
                "id", 1476L, "order_no", "ORD-B01-007", "product_id", 5L,
                "quantity", 1, "status", "CONFIRMED", "customer_name", "深圳某连锁超市");
        Map<String, Object> batch = map(
                "id", 13L, "warehouse_id", 4L, "batch_no", "B20260220", "quantity", 2,
                "locked_qty", 0, "unit_cost", new BigDecimal("6.00"),
                "expiry_date", Date.valueOf("2027-02-19"), "zone_type", "NORMAL",
                "quality_status", "AVAILABLE", "status", "AVAILABLE", "drug_id", 5L);
        when(jdbcTemplate.queryForList(contains("FROM sales.sales_order WHERE id = ? FOR UPDATE"), eq(1476L)))
                .thenReturn(new ArrayList<>(List.of(order)));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery"), eq(1476L)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForObject(contains("SELECT CASE WHEN EXISTS"), eq(String.class), eq(5L)))
                .thenReturn("NORMAL");
        when(jdbcTemplate.queryForList(contains("ORDER BY i.expiry_date ASC, i.id ASC"), eq(5L), eq("NORMAL")))
                .thenReturn(new ArrayList<>(List.of(batch)));
        when(jdbcTemplate.queryForObject(contains("SELECT EXISTS (SELECT 1 FROM sc.outbound_delivery WHERE delivery_no"),
                eq(Boolean.class), anyString())).thenReturn(false);
        when(jdbcTemplate.queryForObject(contains("INSERT INTO sc.outbound_delivery"),
                eq(Long.class), any(), any(), any(), any())).thenReturn(101L);
        // 模拟并发下库存已被其他事务占用：安全条件 UPDATE 影响 0 行
        when(jdbcTemplate.update(contains("UPDATE public.sc_inventory"),
                any(), any(), any(), any())).thenReturn(0);

        ResponseStatusException ex = expectStatus(409, () -> service.allocateFefo(1476L));
        assertTrue(ex.getReason().contains("库存已变化"));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("追溯：返回检验、实际出库批次、原料批次/供应商/GRN 链且 found 纳入检验")
    void trace_returnsInspectionAndMaterialSupplierChain() {
        String batchNo = "B20260325";
        when(jdbcTemplate.queryForList(contains("FROM sc.quality_trace t"), eq(batchNo)))
                .thenReturn(new ArrayList<>(List.of(map(
                        "id", 14L, "batch_no", batchNo, "material_batch_no", "M-RM-004-2026",
                        "production_batch_no", "MO-2026-005", "outbound_delivery_id", 2L,
                        "terminal", "南京运动装备店", "delivery_no", "OUT-FEFO-1471"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.production_report r LEFT JOIN sales.product p"), eq(batchNo)))
                .thenReturn(new ArrayList<>(List.of(map(
                        "id", 13L, "order_no", "MO-2026-005", "product_id", 12L, "batch_no", batchNo,
                        "report_qty", 3800, "material_batch_no", "M-RM-004-2026",
                        "quality_status", "RELEASED"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.quality_inspection WHERE batch_no = ?"), eq(batchNo)))
                .thenReturn(new ArrayList<>(List.of(map(
                        "id", 57L, "inspection_no", "QC-V39-B20260325", "batch_no", batchNo,
                        "product_id", 12L, "result", "PASS"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery_batch b"), eq(batchNo)))
                .thenReturn(new ArrayList<>(List.of(map(
                        "batch_no", batchNo, "quantity", 10, "delivery_no", "OUT-FEFO-1471",
                        "sales_order_no", "ORD-B01-002", "customer_name", "南京运动装备店"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.production_report_material m"), eq(batchNo)))
                .thenReturn(new ArrayList<>(List.of(map("report_id", 13L, "material_batch_no", "M-RM-004-2026"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.inbound_receipt_line l"), any(Object[].class)))
                .thenReturn(new ArrayList<>(List.of(map(
                        "material_batch_no", "M-RM-004-2026", "material_id", 4L,
                        "material_code", "RM-004", "material_name", "铝塑复合膜",
                        "receipt_no", "GRN-2026-004", "supplier_id", 4L,
                        "supplier_code", "S-004", "supplier_name", "九州通冷链物流有限公司",
                        "quality_status", "RELEASED"))));

        Map<String, Object> result = service.trace(batchNo);

        assertEquals(true, result.get("found"));
        assertNotNull(result.get("inspections"));
        assertFalse(((List<?>) result.get("inspections")).isEmpty());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> chain = (List<Map<String, Object>>) result.get("materialChain");
        assertFalse(chain.isEmpty());
        assertEquals("GRN-2026-004", chain.get(0).get("receipt_no"));
        assertEquals("九州通冷链物流有限公司", chain.get(0).get("supplier_name"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> outbounds = (List<Map<String, Object>>) result.get("outbounds");
        assertEquals("南京运动装备店", outbounds.get(0).get("customer_name"));
    }

    @Test
    @DisplayName("追溯：仅有检验记录（无出库/报工）时 found 仍为 true")
    void trace_foundIncludesInspectionOnlyBatch() {
        String batchNo = "B20260201";
        when(jdbcTemplate.queryForList(contains("FROM sc.quality_trace t"), eq(batchNo)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForList(contains("FROM sc.production_report r LEFT JOIN sales.product p"), eq(batchNo)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForList(contains("FROM sc.quality_inspection WHERE batch_no = ?"), eq(batchNo)))
                .thenReturn(new ArrayList<>(List.of(map(
                        "id", 3L, "inspection_no", "QC-2026-003", "batch_no", batchNo,
                        "product_id", 8L, "result", "HOLD"))));
        when(jdbcTemplate.queryForList(contains("FROM sc.outbound_delivery_batch b"), eq(batchNo)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForList(contains("FROM sc.production_report_material m"), eq(batchNo)))
                .thenReturn(new ArrayList<>());

        Map<String, Object> result = service.trace(batchNo);

        assertEquals(true, result.get("found"));
    }

    @Test
    @DisplayName("原料校验：隔离原料 M-RM-003-2026 阻断报工（409）")
    void createProductionReport_blocksQuarantinedMaterial() {
        Map<String, Object> body = map(
                "orderNo", "MO-2026-004", "batchNo", "B20260399", "reportQty", 10,
                "materialBatchNo", "M-RM-003-2026");
        when(jdbcTemplate.queryForList(contains("FROM sc.production_order WHERE order_no = ? FOR UPDATE"), eq("MO-2026-004")))
                .thenReturn(new ArrayList<>(List.of(map(
                        "id", 4L, "order_no", "MO-2026-004", "product_id", 3L,
                        "planned_qty", 10000, "reported_qty", 0, "status", "PLANNED"))));
        when(jdbcTemplate.queryForObject(contains("SELECT (SELECT COUNT(*) FROM sc.production_report WHERE batch_no = ?)"),
                eq(Integer.class), eq("B20260399"), eq("B20260399"), eq("B20260399")))
                .thenReturn(0);
        when(jdbcTemplate.queryForList(contains("FROM sc.inbound_receipt_line l"), eq("M-RM-003-2026")))
                .thenReturn(new ArrayList<>(List.of(map(
                        "id", 1L, "batch_no", "M-RM-003-2026", "material_id", 3L, "quantity", 1300,
                        "expiry_date", Date.valueOf(LocalDate.now().plusYears(2)), "line_quality_status", "QUARANTINE",
                        "receipt_no", "GRN-2026-003", "receipt_status", "RECEIVED",
                        "receipt_quality_status", "QUARANTINE", "supplier_id", 3L,
                        "material_code", "RM-003", "material_name", "羟丙甲纤维素", "material_status", "ACTIVE"))));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM sc.recall_task"), eq(Integer.class),
                eq("M-RM-003-2026"))).thenReturn(0);

        ResponseStatusException ex = expectStatus(409,
                () -> service.createProductionReport(body));
        assertTrue(ex.getReason().contains("未放行") || ex.getReason().contains("隔离"));
        verify(jdbcTemplate, never()).queryForObject(contains("INSERT INTO sc.production_report"),
                eq(Long.class), any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("检验 HOLD：报工与库存同步置 HOLD 并审计")
    void createQualityInspection_holdFreezesInventory() {
        Map<String, Object> body = map("batchNo", "B20260399", "result", "HOLD", "note", "稳定性复核");
        when(jdbcTemplate.queryForList(contains("FROM sc.production_report WHERE batch_no = ?"), eq("B20260399")))
                .thenReturn(new ArrayList<>(List.of(map("id", 99L, "product_id", 3L))));
        when(jdbcTemplate.queryForList(contains("SELECT id, drug_id, quantity FROM public.sc_inventory"),
                eq("B20260399"))).thenReturn(new ArrayList<>(List.of(map("id", 99L, "drug_id", 3L, "quantity", 10))));
        when(jdbcTemplate.queryForObject(contains("SELECT nextval(pg_get_serial_sequence('sc.quality_inspection','id'))"),
                eq(Long.class))).thenReturn(77L);
        when(jdbcTemplate.update(contains("UPDATE sc.production_report SET quality_status = ?"), anyString(), eq("B20260399")))
                .thenReturn(1);
        when(jdbcTemplate.update(contains("UPDATE public.sc_inventory SET quality_status = ? WHERE batch_no = ?"),
                anyString(), eq("B20260399"))).thenReturn(1);

        Map<String, Object> result = service.createQualityInspection(body);

        assertEquals("HOLD", result.get("result"));
        assertEquals("HOLD", result.get("reportQualityStatus"));
        assertEquals("HOLD", result.get("inventoryQualityStatus"));
        verify(jdbcTemplate).update(contains("UPDATE sc.production_report SET quality_status = ?"),
                eq("HOLD"), eq("B20260399"));
        verify(jdbcTemplate).update(contains("UPDATE public.sc_inventory SET quality_status = ? WHERE batch_no = ?"),
                eq("HOLD"), eq("B20260399"));
        verify(auditLogService).logStrict(eq("QUALITY_INSPECTION_CREATE"), eq("sc.quality_inspection"), eq(77L),
                contains("HOLD"));
    }

    @Test
    @DisplayName("预警确认：不存在返回 404，非 OPEN 返回 409")
    void acknowledgeAlert_validatesExistenceAndStatus() {
        when(jdbcTemplate.queryForList(contains("SELECT id, alert_no, status FROM sc.inventory_alert WHERE id = ? FOR UPDATE"),
                eq(404L))).thenReturn(new ArrayList<>());
        expectStatus(404, () -> service.acknowledgeAlert(404L, "测试"));

        when(jdbcTemplate.queryForList(contains("SELECT id, alert_no, status FROM sc.inventory_alert WHERE id = ? FOR UPDATE"),
                eq(5L))).thenReturn(new ArrayList<>(List.of(map("id", 5L, "alert_no", "ALT-1", "status", "CLOSED"))));
        expectStatus(409, () -> service.acknowledgeAlert(5L, "测试"));
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("预警确认：OPEN 预警记录处理人/时间/原因并审计")
    void acknowledgeAlert_recordsHandlerAndAudits() {
        when(jdbcTemplate.queryForList(contains("SELECT id, alert_no, status FROM sc.inventory_alert WHERE id = ? FOR UPDATE"),
                eq(5L))).thenReturn(new ArrayList<>(List.of(map("id", 5L, "alert_no", "ALT-1", "status", "OPEN"))));
        when(jdbcTemplate.update(contains("UPDATE sc.inventory_alert"), anyString(), anyString(), eq(5L)))
                .thenReturn(1);

        Map<String, Object> result = service.acknowledgeAlert(5L, "已安排补货");

        assertEquals("CLOSED", result.get("status"));
        assertEquals("已安排补货", result.get("handleReason"));
        verify(jdbcTemplate).update(contains("handled_by = ?, handled_at = now()"),
                anyString(), eq("已安排补货"), eq(5L));
        verify(auditLogService).logStrict(eq("ALERT_ACK"), eq("sc.inventory_alert"), eq(5L), contains("已安排补货"));
    }
}
