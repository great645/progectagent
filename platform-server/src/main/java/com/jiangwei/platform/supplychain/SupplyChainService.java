package com.jiangwei.platform.supplychain;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 供应链核心：批次效期、FEFO 出库、首营资质、补货、召回、供应商绩效。
 * P0 只做可演示的主链路，复杂预测/运输调度在 P1。
 */
@Service
@RequiredArgsConstructor
public class SupplyChainService {

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("inventoryValue", jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(quantity * unit_cost), 0) FROM public.sc_inventory
                """, BigDecimal.class));
        result.put("nearExpiryCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.sc_inventory
                WHERE expiry_date <= CURRENT_DATE + 180 AND quantity > 0
                """, Long.class));
        result.put("lowStockCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT drug_id FROM public.sc_inventory GROUP BY drug_id HAVING SUM(quantity) < 6000
                ) x
                """, Long.class));
        result.put("openPoCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.sc_purchase_order WHERE status IN ('OPEN','PARTIAL')
                """, Long.class));
        result.put("expiredQualificationCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sc.supplier_qualification WHERE expiry_date < CURRENT_DATE
                """, Long.class));
        result.put("supplierAvgScore", jdbcTemplate.queryForObject("""
                SELECT COALESCE(AVG(score), 0) FROM sc.supplier_eval WHERE period_month = '2026-11'
                """, BigDecimal.class));
        result.put("inventory", inventory(false));
        result.put("purchaseOrders", purchaseOrders());
        result.put("qualifications", qualifications());
        result.put("replenishment", replenishment());
        result.put("recalls", recalls());
        result.put("supplierEvals", supplierEvals());
        result.put("materials", materials());
        result.put("inboundReceipts", inboundReceipts());
        result.put("productionOrders", productionOrders());
        result.put("productionReports", productionReports());
        result.put("qualityInspections", qualityInspections());
        result.put("inventoryAlerts", inventoryAlerts());
        result.put("counts", Map.of(
                "materials", materials().size(),
                "receipts", inboundReceipts().size(),
                "productionOrders", productionOrders().size(),
                "reports", productionReports().size(),
                "openAlerts", inventoryAlerts().stream().filter(x -> "OPEN".equals(x.get("status"))).count(),
                "traceBatches", jdbcTemplate.queryForObject(
                        "SELECT COUNT(DISTINCT batch_no) FROM sc.quality_trace", Long.class)
        ));
        return result;
    }

    public List<Map<String, Object>> materials() {
        return jdbcTemplate.queryForList("""
                SELECT m.*, COALESCE(SUM(l.quantity), 0) AS inbound_qty,
                       COUNT(DISTINCT l.batch_no) AS batch_count
                FROM sc.material m
                LEFT JOIN sc.inbound_receipt_line l ON l.material_id = m.id
                GROUP BY m.id ORDER BY m.code
                """);
    }

    public List<Map<String, Object>> inboundReceipts() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.receipt_no, r.receipt_date, r.status, r.quality_status,
                       s.name AS supplier_name, w.name AS warehouse_name,
                       COUNT(l.id) AS line_count, COALESCE(SUM(l.quantity), 0) AS total_qty
                FROM sc.inbound_receipt r
                LEFT JOIN public.md_supplier s ON s.id = r.supplier_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                LEFT JOIN sc.inbound_receipt_line l ON l.receipt_id = r.id
                GROUP BY r.id, s.name, w.name
                ORDER BY r.receipt_date DESC
                """);
    }

    public List<Map<String, Object>> productionOrders() {
        return jdbcTemplate.queryForList("""
                SELECT o.id, o.order_no, o.product_id, o.planned_qty, o.reported_qty, o.workshop,
                       o.status, o.planned_date, o.completed_date, p.name AS product_name,
                       CASE WHEN o.planned_qty > 0 THEN ROUND(o.reported_qty * 100.0 / o.planned_qty, 2) ELSE 0 END AS progress
                FROM sc.production_order o LEFT JOIN sales.product p ON p.id = o.product_id
                ORDER BY o.planned_date DESC
                """);
    }

    public List<Map<String, Object>> productionReports() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.order_no, r.product_id, r.batch_no, r.report_qty, r.material_batch_no,
                       r.operator, r.report_date, r.quality_status, p.name AS product_name
                FROM sc.production_report r LEFT JOIN sales.product p ON p.id = r.product_id
                ORDER BY r.report_date DESC
                """);
    }

    public List<Map<String, Object>> qualityInspections() {
        return jdbcTemplate.queryForList("""
                SELECT q.id, q.inspection_no, q.batch_no, q.product_id, q.inspection_type, q.result,
                       q.inspected_by, q.inspected_at, q.note, p.name AS product_name
                FROM sc.quality_inspection q LEFT JOIN sales.product p ON p.id = q.product_id
                ORDER BY q.inspected_at DESC
                """);
    }

    public List<Map<String, Object>> inventoryAlerts() {
        return jdbcTemplate.queryForList("""
                SELECT a.id, a.alert_no, a.alert_type, a.batch_no, a.product_id, a.material_id,
                       a.severity, a.status, a.message, a.created_at,
                       p.name AS product_name, m.name AS material_name
                FROM sc.inventory_alert a
                LEFT JOIN sales.product p ON p.id = a.product_id
                LEFT JOIN sc.material m ON m.id = a.material_id
                ORDER BY CASE a.severity WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END, a.id
                """);
    }

    public Map<String, Object> trace(String batchNo) {
        List<Map<String, Object>> traceRows = jdbcTemplate.queryForList("""
                SELECT t.*, d.delivery_no, d.delivery_date, so.order_no AS sales_order_no
                FROM sc.quality_trace t
                LEFT JOIN sc.outbound_delivery d ON d.id = t.outbound_delivery_id
                LEFT JOIN sales.sales_order so ON so.id = d.sales_order_id
                WHERE t.batch_no = ?
                ORDER BY t.id
                """, batchNo);
        List<Map<String, Object>> productions = jdbcTemplate.queryForList("""
                SELECT r.*, p.name AS product_name FROM sc.production_report r
                LEFT JOIN sales.product p ON p.id = r.product_id
                WHERE r.batch_no = ?
                """, batchNo);
        List<Map<String, Object>> inspections = jdbcTemplate.queryForList("""
                SELECT * FROM sc.quality_inspection WHERE batch_no = ? ORDER BY id
                """, batchNo);
        List<Map<String, Object>> outbounds = jdbcTemplate.queryForList("""
                SELECT b.batch_no, b.quantity, b.unit_cost, b.expiry_date,
                       d.delivery_no, d.delivery_date, so.order_no AS sales_order_no
                FROM sc.outbound_delivery_batch b
                JOIN sc.outbound_delivery d ON d.id = b.delivery_id
                LEFT JOIN sales.sales_order so ON so.id = d.sales_order_id
                WHERE b.batch_no = ?
                """, batchNo);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchNo", batchNo);
        result.put("trace", traceRows);
        result.put("productionReports", productions);
        result.put("inspections", inspections);
        result.put("outbounds", outbounds);
        result.put("found", !traceRows.isEmpty() || !productions.isEmpty() || !outbounds.isEmpty());
        return result;
    }

    public Map<String, Object> acknowledgeAlert(long id) {
        jdbcTemplate.update("UPDATE sc.inventory_alert SET status = 'CLOSED' WHERE id = ?", id);
        return Map.of("id", id, "status", "CLOSED");
    }

    public List<Map<String, Object>> inventory(boolean expiringOnly) {
        String sql = """
                SELECT i.id, i.warehouse_id, i.drug_id, i.batch_no, i.quantity, i.unit_cost,
                       i.production_date, i.expiry_date, i.status, i.zone_type, i.quality_status,
                       i.locked_qty, i.supplier_id,
                       p.name AS product_name, p.sku_code,
                       w.name AS warehouse_name,
                       s.name AS supplier_name,
                       (i.quantity * i.unit_cost) AS stock_value,
                       CASE WHEN i.expiry_date <= CURRENT_DATE THEN 'EXPIRED'
                            WHEN i.expiry_date <= CURRENT_DATE + 90 THEN 'NEAR_EXPIRY'
                            WHEN i.expiry_date <= CURRENT_DATE + 180 THEN 'EXPIRING'
                            ELSE 'OK' END AS expiry_state
                FROM public.sc_inventory i
                LEFT JOIN sales.product p ON p.id = i.drug_id
                LEFT JOIN public.md_warehouse w ON w.id = i.warehouse_id
                LEFT JOIN public.md_supplier s ON s.id = i.supplier_id
                """;
        if (expiringOnly) {
            sql += " WHERE i.expiry_date <= CURRENT_DATE + 180 AND i.quantity > 0 ";
        }
        sql += " ORDER BY i.expiry_date ASC, i.id";
        return jdbcTemplate.queryForList(sql);
    }

    public List<Map<String, Object>> purchaseOrders() {
        return jdbcTemplate.queryForList("""
                SELECT po.id, po.po_no, po.supplier_id, po.drug_id, po.quantity, po.unit_cost,
                       po.order_date, po.expected_date, po.received_qty, po.status,
                       po.grn_status, po.invoice_match_status,
                       p.name AS product_name, s.name AS supplier_name
                FROM public.sc_purchase_order po
                LEFT JOIN sales.product p ON p.id = po.drug_id
                LEFT JOIN public.md_supplier s ON s.id = po.supplier_id
                ORDER BY po.order_date DESC
                """);
    }

    public List<Map<String, Object>> qualifications() {
        return jdbcTemplate.queryForList("""
                SELECT q.id, q.supplier_id, q.license_type, q.license_no, q.issue_date, q.expiry_date,
                       q.status, s.name AS supplier_name,
                       CASE WHEN q.expiry_date < CURRENT_DATE THEN 'EXPIRED'
                            WHEN q.expiry_date <= CURRENT_DATE + 60 THEN 'EXPIRING'
                            ELSE 'VALID' END AS derived_status
                FROM sc.supplier_qualification q
                JOIN public.md_supplier s ON s.id = q.supplier_id
                ORDER BY q.expiry_date ASC
                """);
    }

    public List<Map<String, Object>> replenishment() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.product_id, r.warehouse_id, r.current_qty, r.avg_monthly_sales,
                       r.suggested_qty, r.basis, r.status, p.name AS product_name, w.name AS warehouse_name
                FROM sc.replenishment_plan r
                LEFT JOIN sales.product p ON p.id = r.product_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                ORDER BY r.suggested_qty DESC
                """);
    }

    public List<Map<String, Object>> recalls() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.recall_no, r.product_id, r.batch_no, r.reason, r.status,
                       r.affected_customers, r.created_at, p.name AS product_name
                FROM sc.recall_task r LEFT JOIN sales.product p ON p.id = r.product_id
                ORDER BY r.created_at DESC
                """);
    }

    public List<Map<String, Object>> supplierEvals() {
        return jdbcTemplate.queryForList("""
                SELECT e.id, e.supplier_id, e.period_month, e.otd_rate, e.otif_rate,
                       e.quality_pass_rate, e.price_variance, e.score, e.grade, s.name AS supplier_name
                FROM sc.supplier_eval e JOIN public.md_supplier s ON s.id = e.supplier_id
                WHERE e.period_month = '2026-11'
                ORDER BY e.score DESC
                """);
    }

    /**
     * 按 FEFO 给销售订单分配批次并生成出库单；返回分配明细。
     * 若订单已出库则返回已有出库单，保证幂等。
     */
    @Transactional
    public Map<String, Object> allocateFefo(long orderId) {
        List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                SELECT id, delivery_no, sales_order_id, delivery_date, status
                FROM sc.outbound_delivery WHERE sales_order_id = ? ORDER BY id LIMIT 1
                """, orderId);
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", row.get("id"));
            out.put("deliveryNo", row.get("delivery_no"));
            out.put("orderId", row.get("sales_order_id"));
            out.put("deliveryDate", row.get("delivery_date"));
            out.put("status", row.get("status"));
            out.put("alreadyAllocated", true);
            return out;
        }

        Map<String, Object> order = jdbcTemplate.queryForMap("""
                SELECT id, order_no, product_id, quantity FROM sales.sales_order WHERE id = ?
                """, orderId);
        long productId = ((Number) order.get("product_id")).longValue();
        int need = ((Number) order.get("quantity")).intValue();

        List<Map<String, Object>> batches = jdbcTemplate.queryForList("""
                SELECT id, warehouse_id, batch_no, quantity, unit_cost, expiry_date
                FROM public.sc_inventory
                WHERE drug_id = ? AND quantity > 0
                  AND COALESCE(quality_status, 'AVAILABLE') = 'AVAILABLE'
                  AND expiry_date > CURRENT_DATE
                ORDER BY expiry_date ASC, id
                """, productId);

        int available = batches.stream().mapToInt(x -> ((Number) x.get("quantity")).intValue()).sum();
        if (available < need) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", "可用库存不足");
            err.put("need", need);
            err.put("available", available);
            return err;
        }

        // P0：选择单个仓库完成整单出库，避免一个出库单跨仓库导致责任不清
        List<Map<String, Object>> warehouse = jdbcTemplate.queryForList("""
                SELECT warehouse_id, SUM(quantity) AS available_qty
                FROM public.sc_inventory
                WHERE drug_id = ? AND quantity > 0
                  AND COALESCE(quality_status, 'AVAILABLE') = 'AVAILABLE'
                  AND expiry_date > CURRENT_DATE
                GROUP BY warehouse_id
                HAVING SUM(quantity) >= ?
                ORDER BY SUM(quantity) DESC
                LIMIT 1
                """, productId, need);
        if (warehouse.isEmpty()) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", "单一仓库可用库存不足，需拆单或补货");
            err.put("need", need);
            err.put("available", available);
            return err;
        }
        long warehouseId = ((Number) warehouse.get(0).get("warehouse_id")).longValue();
        batches = batches.stream()
                .filter(x -> ((Number) x.get("warehouse_id")).longValue() == warehouseId)
                .toList();

        String deliveryNo = "OUT-FEFO-" + orderId;
        jdbcTemplate.update("""
                INSERT INTO sc.outbound_delivery (delivery_no, sales_order_id, warehouse_id, delivery_date, status)
                VALUES (?, ?, ?, CURRENT_DATE, 'DELIVERED')
                """, deliveryNo, orderId, warehouseId);
        Long deliveryId = jdbcTemplate.queryForObject(
                "SELECT id FROM sc.outbound_delivery WHERE delivery_no = ?", Long.class, deliveryNo);

        List<Map<String, Object>> allocated = new ArrayList<>();
        int remain = need;
        for (Map<String, Object> b : batches) {
            if (remain <= 0) break;
            int qty = Math.min(remain, ((Number) b.get("quantity")).intValue());
            jdbcTemplate.update("""
                    INSERT INTO sc.outbound_delivery_batch
                    (delivery_id, inventory_id, batch_no, quantity, unit_cost, expiry_date)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, deliveryId, b.get("id"), b.get("batch_no"), qty, b.get("unit_cost"), b.get("expiry_date"));
            jdbcTemplate.update("""
                    UPDATE public.sc_inventory SET quantity = quantity - ? WHERE id = ?
                    """, qty, b.get("id"));
            Map<String, Object> one = new LinkedHashMap<>(b);
            one.put("allocatedQty", qty);
            allocated.add(one);
            remain -= qty;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deliveryNo", deliveryNo);
        result.put("orderNo", order.get("order_no"));
        result.put("allocated", allocated);
        result.put("alreadyAllocated", false);
        return result;
    }
}
