package com.jiangwei.platform.supplychain;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 供应链核心：批次效期、FEFO 出库、质量放行、原料校验、追溯、预警、召回、供应商绩效。
 *
 * P0 约定：
 * - status 只表示效期维度（AVAILABLE/NEAR_EXPIRY/EXPIRED），quality_status 只表示质量维度
 *   （AVAILABLE/NEAR_EXPIRY/HOLD/QUARANTINE/PENDING/REJECTED/RECALLED）。
 * - FEFO 可用量统一为 quantity - locked_qty，并要求未过期、质量可用、无有效召回、
 *   批次存在 PASS 检验记录且不存在 HOLD/FAIL/REJECTED。
 * - 写操作审计由 AuditLogService 记录；审计失败不阻断业务（与现有审计服务口径一致）。
 */
@Service
@RequiredArgsConstructor
public class SupplyChainService {

    private static final int FINISHED_SAFETY_STOCK = 6000;
    private static final Set<String> FORBIDDEN_ORDER_STATUSES =
            Set.of("REFUNDED", "CANCELLED", "CANCELED", "RETURNED", "REVERSED", "CLOSED");
    private static final Set<String> ALLOWED_ORDER_STATUSES =
            Set.of("PAID", "CONFIRMED", "APPROVED", "PROCESSING", "COMPLETED");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public List<Map<String, Object>> dispatchableOrders() {
        return jdbcTemplate.queryForList("""
                SELECT o.id, o.order_no, o.customer_name, p.name AS product_name, o.quantity, o.order_date
                FROM sales.sales_order o
                JOIN sales.product p ON p.id = o.product_id
                WHERE o.status IN ('CONFIRMED','APPROVED','PAID','PROCESSING')
                  AND NOT EXISTS (SELECT 1 FROM sc.outbound_delivery d WHERE d.sales_order_id = o.id
                                  AND d.status <> 'CANCELLED')
                ORDER BY o.order_date, o.id
                """);
    }

    public Map<String, Object> overview() {
        List<Map<String, Object>> alerts = inventoryAlerts();
        List<Map<String, Object>> mats = materials();
        List<Map<String, Object>> receipts = inboundReceipts();
        List<Map<String, Object>> productionOrders = productionOrders();
        List<Map<String, Object>> productionReports = productionReports();
        List<Map<String, Object>> recalls = recalls();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("inventoryValue", jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(quantity * unit_cost), 0) FROM public.sc_inventory
                """, BigDecimal.class));
        result.put("nearExpiryCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.sc_inventory
                WHERE expiry_date > CURRENT_DATE AND expiry_date <= CURRENT_DATE + 180 AND quantity > 0
                """, Long.class));
        result.put("lowStockCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT p.id
                    FROM sales.product p
                    LEFT JOIN public.sc_inventory i
                      ON i.drug_id = p.id
                     AND i.expiry_date > CURRENT_DATE
                     AND COALESCE(i.quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                     AND COALESCE(i.status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                     AND NOT EXISTS (
                         SELECT 1 FROM sc.recall_task r
                         WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
                     )
                    WHERE p.status = 'ACTIVE'
                    GROUP BY p.id
                    HAVING COALESCE(SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)), 0) < ?
                ) x
                """, Long.class, FINISHED_SAFETY_STOCK));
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
        result.put("recalls", recalls);
        result.put("supplierEvals", supplierEvals());
        result.put("materials", mats);
        result.put("inboundReceipts", receipts);
        result.put("productionOrders", productionOrders);
        result.put("productionReports", productionReports);
        result.put("qualityInspections", qualityInspections());
        result.put("inventoryAlerts", alerts);
        result.put("counts", Map.of(
                "materials", mats.size(),
                "receipts", receipts.size(),
                "productionOrders", productionOrders.size(),
                "reports", productionReports.size(),
                "openAlerts", alerts.stream().filter(x -> "OPEN".equals(x.get("status"))).count(),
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

    /**
     * 原料批次库存/效期/质量视图（复用 inbound_receipt_line 作为原料批次账）。
     */
    public List<Map<String, Object>> materialBatches() {
        return jdbcTemplate.queryForList("""
                SELECT l.id, l.batch_no, l.material_id, m.code AS material_code, m.name AS material_name,
                       l.quantity, l.unit_cost, l.production_date, l.expiry_date,
                       l.quality_status AS line_quality_status,
                       r.id AS receipt_id, r.receipt_no, r.receipt_date, r.status AS receipt_status,
                       r.quality_status AS receipt_quality_status, r.warehouse_id,
                       w.name AS warehouse_name, s.name AS supplier_name,
                       CASE WHEN l.expiry_date IS NOT NULL AND l.expiry_date <= CURRENT_DATE THEN 'EXPIRED'
                            ELSE l.quality_status END AS effective_status,
                       CASE WHEN l.quality_status = 'RELEASED'
                                  AND COALESCE(r.quality_status, 'PENDING') = 'RELEASED'
                                  AND l.expiry_date > CURRENT_DATE
                                  AND COALESCE(r.status, 'RECEIVED') NOT IN ('CANCELLED', 'REJECTED')
                            THEN TRUE ELSE FALSE END AS usable
                FROM sc.inbound_receipt_line l
                JOIN sc.inbound_receipt r ON r.id = l.receipt_id
                JOIN sc.material m ON m.id = l.material_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                LEFT JOIN public.md_supplier s ON s.id = r.supplier_id
                ORDER BY m.code, l.expiry_date ASC, l.id
                """);
    }

    public List<Map<String, Object>> inboundReceipts() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.receipt_no, r.receipt_date, r.status, r.quality_status, r.purchase_order_id,
                       (SELECT po.po_no FROM public.sc_purchase_order po WHERE po.id = r.purchase_order_id) AS po_no,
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

    /**
     * 预警列表：先按当前库存/检验/召回/资质规则同步（业务键 upsert），再返回。
     */
    @Transactional
    public List<Map<String, Object>> inventoryAlerts() {
        syncAlerts();
        return queryAlerts();
    }

    /** 显式刷新预警（写权限），返回最新列表；审计由调用方或本方法记录。 */
    @Transactional
    public List<Map<String, Object>> refreshAlerts() {
        syncAlerts();
        auditLogService.logStrict("ALERT_REFRESH", "sc.inventory_alert", null, "按库存/质量/召回/资质规则刷新预警");
        return queryAlerts();
    }

    private List<Map<String, Object>> queryAlerts() {
        return jdbcTemplate.queryForList("""
                SELECT a.id, a.alert_no, a.alert_type, a.batch_no, a.product_id, a.material_id,
                       a.severity, a.status, a.message, a.created_at,
                       a.handled_by, a.handled_at, a.handle_reason, a.updated_at,
                       p.name AS product_name, m.name AS material_name
                FROM sc.inventory_alert a
                LEFT JOIN sales.product p ON p.id = a.product_id
                LEFT JOIN sc.material m ON m.id = a.material_id
                ORDER BY CASE a.severity WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END, a.id
                """);
    }

    /**
     * 规则同步：
     * - 过期/近效期（成品在库）
     * - 质量异常（检验 HOLD/FAIL/REJECTED、库存质量非可用）
     * - 有效召回
     * - 成品低库存（可用量 quantity-locked，排除过期/质量异常/召回）
     * - 原料低库存（在库已放行未过期量 vs 安全库存）
     * - 原料隔离/未放行
     * - 供应商资质过期
     * 业务键 UPSERT；条件消除的 OPEN/ACKNOWLEDGED 预警自动关闭（SYSTEM_RULE）。
     */
    private void syncAlerts() {
        Set<String> activeKeys = new LinkedHashSet<>();

        // 1) 过期成品批次
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT i.batch_no, MIN(i.drug_id) AS product_id, MIN(i.expiry_date) AS expiry_date
                FROM public.sc_inventory i
                WHERE i.expiry_date <= CURRENT_DATE AND i.quantity > 0
                GROUP BY i.batch_no
                """)) {
            String batchNo = str(row.get("batch_no"));
            if (batchNo == null) continue;
            String key = alertKey("ALT-EXP-", batchNo);
            activeKeys.add(key);
            upsertAlert(key, "EXPIRED", batchNo, asLong(row.get("product_id")), null, "HIGH",
                    "批次 " + batchNo + " 已过期（有效期 " + row.get("expiry_date") + "），禁止销售出库");
        }

        // 2) 近效期成品批次（90 天内）
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT i.batch_no, MIN(i.drug_id) AS product_id, MIN(i.expiry_date) AS expiry_date
                FROM public.sc_inventory i
                WHERE i.expiry_date > CURRENT_DATE
                  AND i.expiry_date <= CURRENT_DATE + 90
                  AND i.quantity > 0
                GROUP BY i.batch_no
                """)) {
            String batchNo = str(row.get("batch_no"));
            if (batchNo == null) continue;
            LocalDate expiry = rowDate(row.get("expiry_date"));
            long days = expiry == null ? 999 : java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), expiry);
            String severity = days <= 30 ? "HIGH" : "MEDIUM";
            String key = alertKey("ALT-NEAR-", batchNo);
            activeKeys.add(key);
            upsertAlert(key, "NEAR_EXPIRY", batchNo, asLong(row.get("product_id")), null, severity,
                    "批次 " + batchNo + " 距到期不足 90 天（有效期 " + row.get("expiry_date") + "），需优先出库/处置");
        }

        // 3) 成品质量异常（库存质量状态或检验 HOLD/FAIL/REJECTED）
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT DISTINCT i.batch_no, i.drug_id AS product_id, i.quality_status,
                       q.result AS inspection_result
                FROM public.sc_inventory i
                LEFT JOIN sc.quality_inspection q
                       ON q.batch_no = i.batch_no AND q.result IN ('HOLD', 'FAIL', 'REJECTED')
                WHERE i.quantity > 0
                  AND (
                      COALESCE(i.quality_status, 'AVAILABLE') NOT IN ('AVAILABLE', 'NEAR_EXPIRY')
                      OR q.result IS NOT NULL
                  )
                """)) {
            String batchNo = str(row.get("batch_no"));
            if (batchNo == null) continue;
            String state = str(row.get("quality_status"));
            if (row.get("inspection_result") != null) {
                state = "检验" + row.get("inspection_result");
            }
            String key = alertKey("ALT-HOLD-", batchNo);
            activeKeys.add(key);
            upsertAlert(key, "QUALITY_HOLD", batchNo, asLong(row.get("product_id")), null, "HIGH",
                    "批次 " + batchNo + " 质量状态异常（" + state + "），禁止销售出库");
        }

        // 4) 有效召回
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT r.recall_no, r.batch_no, r.product_id, r.status, r.reason
                FROM sc.recall_task r
                WHERE COALESCE(r.status, 'OPEN') <> 'CLOSED' AND r.batch_no IS NOT NULL
                """)) {
            String batchNo = str(row.get("batch_no"));
            if (batchNo == null) continue;
            String key = alertKey("ALT-RECALL-", batchNo);
            activeKeys.add(key);
            upsertAlert(key, "RECALL", batchNo, asLong(row.get("product_id")), null, "HIGH",
                    "批次 " + batchNo + " 处于质量召回（" + row.get("recall_no") + "），库存冻结并禁止出库");
        }

        // 5) 成品低库存（可用库存）
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT p.id AS product_id, p.name AS product_name,
                       COALESCE(SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)), 0) AS available
                FROM sales.product p
                LEFT JOIN public.sc_inventory i
                  ON i.drug_id = p.id
                 AND i.expiry_date > CURRENT_DATE
                 AND COALESCE(i.quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                 AND COALESCE(i.status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                 AND NOT EXISTS (
                     SELECT 1 FROM sc.recall_task r
                     WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
                 )
                WHERE p.status = 'ACTIVE'
                GROUP BY p.id, p.name
                HAVING COALESCE(SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)), 0) < ?
                """, FINISHED_SAFETY_STOCK)) {
            long productId = asLong(row.get("product_id"));
            int available = asInt(row.get("available"));
            String key = "ALT-LOW-P" + productId;
            activeKeys.add(key);
            upsertAlert(key, "LOW_STOCK", null, productId, null, "MEDIUM",
                    "成品 " + str(row.get("product_name")) + " 可用库存 " + available
                            + " 低于安全库存 " + FINISHED_SAFETY_STOCK);
        }

        // 6) 原料低库存（在库已放行未过期量）
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT m.id AS material_id, m.code, m.name, m.safety_stock,
                       COALESCE(SUM(CASE WHEN r.id IS NOT NULL THEN l.quantity ELSE 0 END), 0) AS in_stock
                FROM sc.material m
                LEFT JOIN sc.inbound_receipt_line l
                  ON l.material_id = m.id
                 AND l.expiry_date > CURRENT_DATE
                 AND l.quality_status = 'RELEASED'
                 AND NOT EXISTS (
                     SELECT 1 FROM sc.recall_task rr
                     WHERE rr.batch_no = l.batch_no AND COALESCE(rr.status, 'OPEN') <> 'CLOSED'
                 )
                LEFT JOIN sc.inbound_receipt r
                  ON r.id = l.receipt_id
                 AND r.quality_status = 'RELEASED'
                 AND COALESCE(r.status, 'RECEIVED') NOT IN ('CANCELLED', 'REJECTED')
                WHERE m.status = 'ACTIVE' AND COALESCE(m.safety_stock, 0) > 0
                GROUP BY m.id, m.code, m.name, m.safety_stock
                HAVING COALESCE(SUM(CASE WHEN r.id IS NOT NULL THEN l.quantity ELSE 0 END), 0) < m.safety_stock
                """)) {
            long materialId = asLong(row.get("material_id"));
            int inStock = asInt(row.get("in_stock"));
            String key = "ALT-LOW-M" + materialId;
            activeKeys.add(key);
            upsertAlert(key, "LOW_STOCK", null, null, materialId, "MEDIUM",
                    "原料 " + str(row.get("code")) + " " + str(row.get("name")) + " 在库可放行量 "
                            + inStock + " 低于安全库存 " + asInt(row.get("safety_stock")));
        }

        // 7) 原料隔离/未放行
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT DISTINCT l.batch_no, l.material_id, l.quality_status AS line_quality_status,
                       r.quality_status AS receipt_quality_status
                FROM sc.inbound_receipt_line l
                JOIN sc.inbound_receipt r ON r.id = l.receipt_id
                WHERE (
                        COALESCE(l.quality_status, 'PENDING') <> 'RELEASED'
                        OR COALESCE(r.quality_status, 'PENDING') <> 'RELEASED'
                      )
                  AND COALESCE(r.status, 'RECEIVED') NOT IN ('CANCELLED', 'REJECTED')
                  AND l.quantity > 0
                """)) {
            String batchNo = str(row.get("batch_no"));
            if (batchNo == null) continue;
            String key = alertKey("ALT-HOLD-M-", batchNo);
            activeKeys.add(key);
            upsertAlert(key, "QUALITY_HOLD", batchNo, null, asLong(row.get("material_id")), "HIGH",
                    "原料批次 " + batchNo + " 未放行/隔离，禁止投产使用");
        }

        // 8) 供应商资质过期
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT q.supplier_id, s.name AS supplier_name
                FROM sc.supplier_qualification q
                JOIN public.md_supplier s ON s.id = q.supplier_id
                WHERE q.expiry_date < CURRENT_DATE
                GROUP BY q.supplier_id, s.name
                """)) {
            long supplierId = asLong(row.get("supplier_id"));
            String key = "ALT-QUAL-" + supplierId;
            activeKeys.add(key);
            upsertAlert(key, "EXPIRED_QUALIFICATION", null, null, null, "HIGH",
                    "供应商 " + str(row.get("supplier_name")) + " 首营资质已过期，采购/收货需阻断");
        }

        // 条件已消除的规则预警自动关闭（人工关闭/已确认的不动）
        List<Map<String, Object>> open = jdbcTemplate.queryForList("""
                SELECT id, alert_no FROM sc.inventory_alert
                WHERE status IN ('OPEN', 'ACKNOWLEDGED') AND alert_no LIKE 'ALT-%'
                """);
        for (Map<String, Object> row : open) {
            String alertNo = str(row.get("alert_no"));
            if (!activeKeys.contains(alertNo)) {
                jdbcTemplate.update("""
                        UPDATE sc.inventory_alert
                        SET status = 'CLOSED',
                            handled_by = 'SYSTEM_RULE',
                            handled_at = now(),
                            handle_reason = '规则条件已消除，系统自动关闭',
                            updated_at = now()
                        WHERE id = ? AND status IN ('OPEN', 'ACKNOWLEDGED')
                        """, asLong(row.get("id")));
            }
        }
    }

    private void upsertAlert(String alertNo, String type, String batchNo, Long productId,
                             Long materialId, String severity, String message) {
        jdbcTemplate.update("""
                INSERT INTO sc.inventory_alert AS a
                (alert_no, alert_type, batch_no, product_id, material_id, severity, status, message, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'OPEN', ?, now())
                ON CONFLICT (alert_no) DO UPDATE SET
                    alert_type = EXCLUDED.alert_type,
                    batch_no = EXCLUDED.batch_no,
                    product_id = EXCLUDED.product_id,
                    material_id = EXCLUDED.material_id,
                    severity = EXCLUDED.severity,
                    message = EXCLUDED.message,
                    updated_at = now(),
                    status = CASE WHEN a.status = 'CLOSED' AND a.handled_by = 'SYSTEM_RULE'
                                  THEN 'OPEN' ELSE a.status END,
                    handled_by = CASE WHEN a.status = 'CLOSED' AND a.handled_by = 'SYSTEM_RULE'
                                      THEN NULL ELSE a.handled_by END,
                    handled_at = CASE WHEN a.status = 'CLOSED' AND a.handled_by = 'SYSTEM_RULE'
                                      THEN NULL ELSE a.handled_at END,
                    handle_reason = CASE WHEN a.status = 'CLOSED' AND a.handled_by = 'SYSTEM_RULE'
                                         THEN NULL ELSE a.handle_reason END
                """, alertNo, type, batchNo, productId, materialId, severity, message);
    }

    private String alertKey(String prefix, String value) {
        int max = Math.max(1, 50 - prefix.length());
        String v = value == null ? "" : value;
        return prefix + v.substring(0, Math.min(v.length(), max));
    }

    /**
     * 批次正反向追溯：成品→生产报工→检验→原料批次/供应商/GRN→出库/客户/终端。
     */
    public Map<String, Object> trace(String batchNo) {
        List<Map<String, Object>> traceRows = jdbcTemplate.queryForList("""
                SELECT t.*, d.delivery_no, d.delivery_date, d.status AS delivery_status,
                       so.order_no AS sales_order_no, so.customer_name,
                       w.name AS warehouse_name
                FROM sc.quality_trace t
                LEFT JOIN sc.outbound_delivery d ON d.id = t.outbound_delivery_id
                LEFT JOIN sales.sales_order so ON so.id = d.sales_order_id
                LEFT JOIN public.md_warehouse w ON w.id = d.warehouse_id
                WHERE t.batch_no = ?
                ORDER BY t.id
                """, batchNo);
        List<Map<String, Object>> productions = jdbcTemplate.queryForList("""
                SELECT r.*, p.name AS product_name FROM sc.production_report r
                LEFT JOIN sales.product p ON p.id = r.product_id
                WHERE r.batch_no = ?
                ORDER BY r.id
                """, batchNo);
        List<Map<String, Object>> inspections = jdbcTemplate.queryForList("""
                SELECT * FROM sc.quality_inspection WHERE batch_no = ? ORDER BY id
                """, batchNo);
        List<Map<String, Object>> outbounds = jdbcTemplate.queryForList("""
                SELECT b.id AS outbound_batch_id, b.batch_no, b.quantity, b.unit_cost, b.expiry_date,
                       d.id AS delivery_id, d.delivery_no, d.delivery_date, d.status AS delivery_status,
                       so.order_no AS sales_order_no, so.customer_name,
                       w.name AS warehouse_name
                FROM sc.outbound_delivery_batch b
                JOIN sc.outbound_delivery d ON d.id = b.delivery_id
                LEFT JOIN sales.sales_order so ON so.id = d.sales_order_id
                LEFT JOIN public.md_warehouse w ON w.id = d.warehouse_id
                WHERE b.batch_no = ?
                ORDER BY d.delivery_date DESC, b.id
                """, batchNo);
        List<Map<String, Object>> productionMaterials = jdbcTemplate.queryForList("""
                SELECT m.report_id, m.material_batch_no, m.quantity
                FROM sc.production_report_material m
                JOIN sc.production_report r ON r.id = m.report_id
                WHERE r.batch_no = ?
                ORDER BY m.id
                """, batchNo);

        Set<String> materialBatchNos = new LinkedHashSet<>();
        for (Map<String, Object> row : productions) {
            String mb = str(row.get("material_batch_no"));
            if (mb != null) materialBatchNos.add(mb);
        }
        for (Map<String, Object> row : traceRows) {
            String mb = str(row.get("material_batch_no"));
            if (mb != null) materialBatchNos.add(mb);
        }
        for (Map<String, Object> row : productionMaterials) {
            String mb = str(row.get("material_batch_no"));
            if (mb != null) materialBatchNos.add(mb);
        }

        List<Map<String, Object>> materialChain = new ArrayList<>();
        if (!materialBatchNos.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(materialBatchNos.size(), "?"));
            materialChain = jdbcTemplate.queryForList("""
                    SELECT l.batch_no AS material_batch_no, l.material_id,
                           m.code AS material_code, m.name AS material_name, m.category AS material_category,
                           l.quantity, l.expiry_date, l.production_date,
                           l.quality_status AS line_quality_status, l.unit_cost,
                           r.receipt_no, r.receipt_date, r.status AS receipt_status,
                           r.quality_status AS receipt_quality_status,
                           s.id AS supplier_id, s.code AS supplier_code, s.name AS supplier_name
                    FROM sc.inbound_receipt_line l
                    JOIN sc.inbound_receipt r ON r.id = l.receipt_id
                    JOIN sc.material m ON m.id = l.material_id
                    LEFT JOIN public.md_supplier s ON s.id = r.supplier_id
                    WHERE l.batch_no IN (""" + placeholders + """
                    )
                    ORDER BY l.batch_no, l.id
                    """, materialBatchNos.toArray());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchNo", batchNo);
        result.put("trace", traceRows);
        result.put("productionReports", productions);
        result.put("productionMaterials", productionMaterials);
        result.put("inspections", inspections);
        result.put("outbounds", outbounds);
        result.put("materialChain", materialChain);
        result.put("found", !traceRows.isEmpty() || !productions.isEmpty() || !inspections.isEmpty()
                || !outbounds.isEmpty() || !materialChain.isEmpty());
        return result;
    }

    public Map<String, Object> acknowledgeAlert(long id) {
        return acknowledgeAlert(id, null);
    }

    /**
     * 确认关闭预警：校验存在且为 OPEN，记录处理人/时间/原因并审计。
     */
    @Transactional
    public Map<String, Object> acknowledgeAlert(long id, String reason) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, alert_no, status FROM sc.inventory_alert WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "预警不存在: " + id);
        }
        String status = String.valueOf(rows.get(0).get("status")).toUpperCase();
        if (!"OPEN".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 OPEN 状态预警可确认关闭，当前状态: " + status);
        }
        String actor = currentActor();
        String why = (reason == null || reason.isBlank()) ? "确认处理" : reason.trim();
        int updated = jdbcTemplate.update("""
                UPDATE sc.inventory_alert
                SET status = 'CLOSED', handled_by = ?, handled_at = now(),
                    handle_reason = ?, updated_at = now()
                WHERE id = ? AND status = 'OPEN'
                """, actor, why, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "预警状态已变化，请刷新后重试");
        }
        auditLogService.logStrict("ALERT_ACK", "sc.inventory_alert", id,
                "关闭预警 " + rows.get(0).get("alert_no") + "，原因: " + why);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("alertNo", rows.get(0).get("alert_no"));
        out.put("status", "CLOSED");
        out.put("handledBy", actor);
        out.put("handleReason", why);
        return out;
    }

    public List<Map<String, Object>> inventory(boolean expiringOnly) {
        String sql = """
                SELECT i.id, i.warehouse_id, i.drug_id, i.batch_no, i.quantity,
                       GREATEST(i.quantity - COALESCE(i.locked_qty, 0), 0) AS available_qty,
                       i.unit_cost, i.production_date, i.expiry_date, i.status, i.zone_type,
                       i.quality_status, i.locked_qty, i.supplier_id,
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
                       po.purchase_type, po.material_id, po.warehouse_id,
                       po.approval_status, po.approved_by, po.approved_at,
                       po.special_approval, po.special_reason, po.qualification_snapshot,
                       p.name AS product_name, s.name AS supplier_name, m.name AS material_name,
                       (SELECT COUNT(*) FROM sc.purchase_order_line l WHERE l.po_id = po.id) AS line_count
                FROM public.sc_purchase_order po
                LEFT JOIN sales.product p ON p.id = po.drug_id
                LEFT JOIN sc.material m ON m.id = po.material_id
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
                       r.suggested_qty, r.basis, r.status, r.in_transit_qty, r.safety_stock_days,
                       r.lead_time_days, r.moq, r.period_sales, r.last_refreshed_at, r.po_id,
                       p.name AS product_name, w.name AS warehouse_name
                FROM sc.replenishment_plan r
                LEFT JOIN sales.product p ON p.id = r.product_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                ORDER BY r.suggested_qty DESC
                """);
    }

    public List<Map<String, Object>> recalls() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.recall_no, r.product_id, r.batch_no, r.reason, r.status,
                       r.affected_customers, r.recall_type, r.trigger_source, r.created_by,
                       r.notified_at, r.notified_by, r.recalling_at, r.recalling_by,
                       r.recovered_qty, r.recovered_at, r.closed_at, r.closed_by,
                       r.close_note, r.created_at, r.updated_at,
                       p.name AS product_name,
                       (SELECT COUNT(DISTINCT so.customer_id)
                        FROM sc.outbound_delivery_batch b
                        JOIN sc.outbound_delivery d ON d.id = b.delivery_id
                        JOIN sales.sales_order so ON so.id = d.sales_order_id
                        WHERE b.batch_no = r.batch_no AND so.product_id = r.product_id AND d.status <> 'CANCELLED')
                           AS actual_affected_customers
                FROM sc.recall_task r LEFT JOIN sales.product p ON p.id = r.product_id
                ORDER BY r.created_at DESC
                """);
    }

    public Map<String, Object> recallDetail(long id) {
        List<Map<String, Object>> tasks = jdbcTemplate.queryForList("""
                SELECT r.*, p.name AS product_name
                FROM sc.recall_task r LEFT JOIN sales.product p ON p.id = r.product_id
                WHERE r.id = ?
                """, id);
        if (tasks.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "召回任务不存在: " + id);
        }
        Map<String, Object> task = tasks.get(0);
        String batchNo = str(task.get("batch_no"));
        Object product = task.get("product_id");
        List<Map<String, Object>> batches = batchNo == null ? List.of() : jdbcTemplate.queryForList("""
                SELECT i.id, i.warehouse_id, w.name AS warehouse_name, i.batch_no, i.quantity,
                       i.locked_qty, i.expiry_date, i.quality_status, i.status
                FROM public.sc_inventory i
                LEFT JOIN public.md_warehouse w ON w.id = i.warehouse_id
                WHERE i.batch_no = ? AND i.drug_id = ?
                ORDER BY i.id
                """, batchNo, product);
        List<Map<String, Object>> customers = batchNo == null ? List.of() : jdbcTemplate.queryForList("""
                SELECT d.id AS delivery_id, d.delivery_no, d.delivery_date, d.status AS delivery_status,
                       so.id AS sales_order_id, so.order_no, so.customer_id, so.customer_name,
                       SUM(b.quantity) AS shipped_qty
                FROM sc.outbound_delivery_batch b
                JOIN sc.outbound_delivery d ON d.id = b.delivery_id
                LEFT JOIN sales.sales_order so ON so.id = d.sales_order_id
                WHERE b.batch_no = ? AND so.product_id = ? AND d.status <> 'CANCELLED'
                GROUP BY d.id, d.delivery_no, d.delivery_date, d.status, so.id, so.order_no, so.customer_id, so.customer_name
                ORDER BY d.delivery_date DESC, d.id
                """, batchNo, product);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task", task);
        result.put("batches", batches);
        result.put("customers", customers);
        result.put("affectedBatchCount", batches.size());
        result.put("affectedCustomerCount", customers.stream().map(row -> row.get("customer_id"))
                .filter(java.util.Objects::nonNull).distinct().count());
        result.put("unidentifiedDeliveries", customers.stream().filter(row -> row.get("customer_id")==null).count());
        return result;
    }

    /**
     * 创建质量召回：校验批次存在/不重复有效召回，冻结库存（quality_status=RECALLED），
     * 记录实际受影响客户数（按出库批次与销售订单客户派生）并审计。
     */
    @Transactional
    public Map<String, Object> createRecall(Map<String, Object> body) {
        String batchNo = bodyString(body, "batchNo", "batch_no");
        String reason = bodyString(body, "reason");
        if (batchNo == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "批次号不能为空");
        }
        if (reason == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "召回原因不能为空");
        }
        String recallType = bodyString(body, "recallType", "recall_type");
        if (recallType == null) recallType = "QUALITY";
        String triggerSource = bodyString(body, "triggerSource", "trigger_source");
        if (triggerSource == null) triggerSource = "MANUAL";
        String actor = currentActor();

        List<Map<String, Object>> invRows = jdbcTemplate.queryForList("""
                SELECT id, drug_id, quantity, quality_status FROM public.sc_inventory
                WHERE batch_no = ? ORDER BY id FOR UPDATE
                """, batchNo);
        Long productId = bodyLong(body, "productId", "product_id");
        // Batch-level locks must not freeze another product with the same batch number.
        var products = new java.util.HashSet<Long>();
        for (var row : invRows) products.add(asLong(row.get("drug_id")));
        products.addAll(jdbcTemplate.queryForList("""
                SELECT product_id FROM sc.production_report WHERE batch_no = ?
                UNION SELECT product_id FROM sc.quality_inspection WHERE batch_no = ?
                """, Long.class, batchNo, batchNo));
        if (products.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "批次不存在");
        if (products.size()!=1 || products.contains(null) || (productId!=null && !products.contains(productId)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "批号对应的产品不唯一或不匹配，请质量负责人核对库存和生产记录");
        productId = products.iterator().next();

        List<Map<String, Object>> active = jdbcTemplate.queryForList("""
                SELECT id, recall_no FROM sc.recall_task
                WHERE batch_no = ? AND COALESCE(status, 'OPEN') <> 'CLOSED'
                FOR UPDATE
                """, batchNo);
        if (!active.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "该批次已存在有效召回任务: " + active.get(0).get("recall_no"));
        }

        Integer affected = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT so.customer_id)
                FROM sc.outbound_delivery_batch b
                JOIN sc.outbound_delivery d ON d.id = b.delivery_id
                JOIN sales.sales_order so ON so.id = d.sales_order_id
                WHERE b.batch_no = ? AND so.product_id = ? AND d.status <> 'CANCELLED'
                """, Integer.class, batchNo, productId);
        int affectedCustomers = affected == null ? 0 : affected;

        Long id = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('sc.recall_task','id'))", Long.class);
        String recallNo = "RECALL-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%04d", id);
        try {
            jdbcTemplate.update("""
                    INSERT INTO sc.recall_task
                    (id, recall_no, product_id, batch_no, reason, status, affected_customers,
                     recall_type, trigger_source, created_by, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'OPEN', ?, ?, ?, ?, now())
                    """, id, recallNo, productId, batchNo, reason, affectedCustomers,
                    recallType, triggerSource, actor);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该批次已存在有效召回任务");
        }

        int frozen = jdbcTemplate.update("""
                UPDATE public.sc_inventory SET quality_status = 'RECALLED' WHERE batch_no = ? AND drug_id = ?
                """, batchNo, productId);
        syncAlerts();
        auditLogService.logStrict("RECALL_CREATE", "sc.recall_task", id,
                "创建质量召回 " + recallNo + "，批次 " + batchNo + "，冻结库存行 " + frozen
                        + "，受影响客户 " + affectedCustomers + "，原因: " + reason);
        return recallDetail(id);
    }

    @Transactional
    public Map<String, Object> closeRecall(long id, String note) {
        return closeRecall(id, note, null);
    }

    @Transactional
    public Map<String, Object> closeRecall(long id, String note, BigDecimal recoveredQty) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, recall_no, status, batch_no FROM sc.recall_task WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "召回任务不存在: " + id);
        }
        String status = String.valueOf(rows.get(0).get("status")).toUpperCase();
        if ("CLOSED".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "召回任务已关闭");
        }
        if (!Set.of("NOTIFIED", "RECALLING").contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "召回须先通知并启动回收后才能关闭，当前状态: " + status);
        }
        String actor = currentActor();
        String closeNote = (note == null || note.isBlank()) ? "召回任务关闭" : note.trim();
        int updated = jdbcTemplate.update("""
                UPDATE sc.recall_task
                SET status = 'CLOSED', closed_at = now(), closed_by = ?, close_note = ?,
                    recovered_qty = COALESCE(?, recovered_qty),
                    recovered_at = CASE WHEN ? IS NOT NULL THEN now() ELSE recovered_at END,
                    updated_at = now()
                WHERE id = ? AND COALESCE(status, 'OPEN') <> 'CLOSED'
                """, actor, closeNote, recoveredQty, recoveredQty, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "召回任务状态已变化，请刷新后重试");
        }
        syncAlerts();
        auditLogService.logStrict("RECALL_CLOSE", "sc.recall_task", id,
                "关闭召回 " + rows.get(0).get("recall_no") + "，说明: " + closeNote);
        return recallDetail(id);
    }

    /**
     * 召回通知：OPEN -> NOTIFIED（记录通知人与时间，写审计）。
     */
    @Transactional
    public Map<String, Object> notifyRecall(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, recall_no, status, batch_no FROM sc.recall_task WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "召回任务不存在: " + id);
        }
        String status = String.valueOf(rows.get(0).get("status")).toUpperCase();
        if (!"OPEN".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 OPEN 状态召回可通知，当前: " + status);
        }
        String actor = currentActor();
        int updated = jdbcTemplate.update("""
                UPDATE sc.recall_task
                SET status = 'NOTIFIED', notified_by = ?, notified_at = now(), updated_at = now()
                WHERE id = ? AND status = 'OPEN'
                """, actor, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "召回状态已变化，请刷新后重试");
        }
        syncAlerts();
        auditLogService.logStrict("RECALL_NOTIFY", "sc.recall_task", id,
                "通知召回 " + rows.get(0).get("recall_no") + "，批次 " + rows.get(0).get("batch_no")
                        + "，受影响客户需通知");
        return recallDetail(id);
    }

    /**
     * 启动召回：NOTIFIED -> RECALLING。
     */
    @Transactional
    public Map<String, Object> startRecall(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, recall_no, status, batch_no FROM sc.recall_task WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "召回任务不存在: " + id);
        }
        String status = String.valueOf(rows.get(0).get("status")).toUpperCase();
        if (!"NOTIFIED".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 NOTIFIED 状态召回可启动回收，当前: " + status);
        }
        String actor = currentActor();
        int updated = jdbcTemplate.update("""
                UPDATE sc.recall_task
                SET status = 'RECALLING', recalling_by = ?, recalling_at = now(), updated_at = now()
                WHERE id = ? AND status = 'NOTIFIED'
                """, actor, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "召回状态已变化，请刷新后重试");
        }
        syncAlerts();
        auditLogService.logStrict("RECALL_START", "sc.recall_task", id,
                "启动召回回收 " + rows.get(0).get("recall_no") + "，批次 " + rows.get(0).get("batch_no"));
        return recallDetail(id);
    }

    public List<Map<String, Object>> supplierEvals() {
        return supplierEvals(null);
    }

    /**
     * 供应商评价按周期查询；period 为空时取表内最新周期（不再硬编码 2026-11）。
     */
    public List<Map<String, Object>> supplierEvals(String period) {
        String p = period;
        if (p == null || p.isBlank()) {
            p = jdbcTemplate.queryForObject("SELECT MAX(period_month) FROM sc.supplier_eval", String.class);
        }
        if (p == null || p.isBlank()) {
            p = java.time.YearMonth.now().toString();
        }
        return jdbcTemplate.queryForList("""
                SELECT e.id, e.supplier_id, e.period_month, e.otd_rate, e.otif_rate,
                       e.quality_pass_rate, e.price_variance, e.score, e.grade, s.name AS supplier_name
                FROM sc.supplier_eval e JOIN public.md_supplier s ON s.id = e.supplier_id
                WHERE e.period_month = ?
                ORDER BY e.score DESC, e.supplier_id
                """, p);
    }

    /**
     * 按 FEFO 给销售订单分配批次并生成出库单；同一订单已有有效出库单时幂等返回。
     * 并发安全：
     * - 先锁销售订单行，再锁候选库存行（FOR UPDATE），同一订单串行化；
     * - 扣减使用 quantity - ? >= locked_qty 条件 UPDATE 并校验影响行数；
     * - outbound_delivery 有效订单唯一索引兜底。
     * 多仓分配：同一订单合并为一张出库单，warehouse_id 记录首个仓库，各批次行通过
     * inventory_id 保留实际仓库与批次责任；这样满足 outbound_delivery(sales_order_id)
     * 有效唯一约束，同时支持跨仓拆批次履约。
     */
    @Transactional
    public Map<String, Object> allocateFefo(long orderId) {
        List<Map<String, Object>> orderRows = jdbcTemplate.queryForList("""
                SELECT id, order_no, product_id, quantity, status, customer_name, order_date
                FROM sales.sales_order WHERE id = ? FOR UPDATE
                """, orderId);
        if (orderRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "销售订单不存在: " + orderId);
        }
        Map<String, Object> order = orderRows.get(0);

        // 幂等：已有有效出库单直接返回，不再扣库存（兼容 1471/1472/1473 等已出库演示订单）
        List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                SELECT id, delivery_no, sales_order_id, delivery_date, status, warehouse_id
                FROM sc.outbound_delivery
                WHERE sales_order_id = ? AND status <> 'CANCELLED'
                ORDER BY id FOR UPDATE
                """, orderId);
        if (!existing.isEmpty()) {
            return existingAllocationResult(order, existing);
        }

        String orderStatus = order.get("status") == null ? ""
                : String.valueOf(order.get("status")).trim().toUpperCase();
        if (FORBIDDEN_ORDER_STATUSES.contains(orderStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "销售订单状态 " + orderStatus + " 不允许出库");
        }
        if (!ALLOWED_ORDER_STATUSES.contains(orderStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "销售订单状态 " + orderStatus + " 不在可出库状态范围内");
        }
        if (order.get("product_id") == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "销售订单缺少产品");
        }
        long productId = asLong(order.get("product_id"));
        int need = asInt(order.get("quantity"));
        if (need <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "销售订单数量必须大于 0");
        }
        String orderNo = str(order.get("order_no"));
        String customerName = str(order.get("customer_name"));
        if (customerName == null) customerName = "";
        String actor = currentActor();
        String requiredZone = requiredZone(productId);

        // 候选批次：质量与效期分离、锁定数量、温区、召回、检验 PASS/HOLD 校验；按最早效期排序并锁定
        List<Map<String, Object>> batches = jdbcTemplate.queryForList("""
                SELECT i.id, i.warehouse_id, i.batch_no, i.quantity, i.locked_qty, i.unit_cost,
                       i.expiry_date, i.zone_type, i.quality_status, i.status, i.drug_id
                FROM public.sc_inventory i
                WHERE i.drug_id = ?
                  AND i.quantity > COALESCE(i.locked_qty, 0)
                  AND i.expiry_date > CURRENT_DATE
                  AND COALESCE(i.quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                  AND COALESCE(i.status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                  AND COALESCE(i.zone_type, 'NORMAL') = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM sc.recall_task r
                      WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
                  )
                  AND EXISTS (
                      SELECT 1 FROM sc.quality_inspection q
                      WHERE q.batch_no = i.batch_no
                        AND q.result = 'PASS'
                        AND (q.product_id IS NULL OR q.product_id = i.drug_id)
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM sc.quality_inspection q
                      WHERE q.batch_no = i.batch_no AND q.result IN ('HOLD', 'FAIL', 'REJECTED')
                  )
                ORDER BY i.expiry_date ASC, i.id ASC
                FOR UPDATE
                """, productId, requiredZone);

        int available = 0;
        for (Map<String, Object> b : batches) {
            available += Math.max(0, asInt(b.get("quantity")) - asInt(b.get("locked_qty")));
        }
        if (available < need) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "可用库存不足：订单 " + orderNo + " 需要 " + need + "，可用 " + available);
        }

        // 按 FEFO 顺序分配；跨仓时同一订单合并为一张出库单，批次行保留各仓 inventory_id
        int remain = need;
        long primaryWarehouseId = -1;
        List<Map<String, Object>> allocations = new ArrayList<>();
        for (Map<String, Object> b : batches) {
            if (remain <= 0) break;
            int rowAvailable = Math.max(0, asInt(b.get("quantity")) - asInt(b.get("locked_qty")));
            if (rowAvailable <= 0) continue;
            int qty = Math.min(remain, rowAvailable);
            if (primaryWarehouseId < 0) {
                primaryWarehouseId = asLong(b.get("warehouse_id"));
            }
            Map<String, Object> alloc = new LinkedHashMap<>(b);
            alloc.put("allocatedQty", qty);
            allocations.add(alloc);
            remain -= qty;
        }
        if (remain > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "可用库存分配失败，请重试");
        }

        String baseNo = "OUT-FEFO-" + orderId;
        String deliveryNo = uniqueDeliveryNo(baseNo);
        Long deliveryId = jdbcTemplate.queryForObject("""
                INSERT INTO sc.outbound_delivery
                (delivery_no, sales_order_id, warehouse_id, delivery_date, status, created_by)
                VALUES (?, ?, ?, CURRENT_DATE, 'DELIVERED', ?)
                RETURNING id
                """, Long.class, deliveryNo, orderId, primaryWarehouseId, actor);

        int totalAllocated = 0;
        List<String> batchSummaries = new ArrayList<>();
        for (Map<String, Object> alloc : allocations) {
            long inventoryId = asLong(alloc.get("id"));
            int qty = asInt(alloc.get("allocatedQty"));
            int updated = jdbcTemplate.update("""
                    UPDATE public.sc_inventory
                    SET quantity = quantity - ?
                    WHERE id = ?
                      AND quantity - ? >= COALESCE(locked_qty, 0)
                      AND quantity >= ?
                      AND expiry_date > CURRENT_DATE
                      AND COALESCE(quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                      AND COALESCE(status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                    """, qty, inventoryId, qty, qty);
            if (updated != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "库存已变化或不足，请重试 FEFO 分配");
            }
            jdbcTemplate.update("""
                    INSERT INTO sc.outbound_delivery_batch
                    (delivery_id, inventory_id, batch_no, quantity, unit_cost, expiry_date)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, deliveryId, inventoryId, alloc.get("batch_no"), qty,
                    alloc.get("unit_cost"), alloc.get("expiry_date"));

            // 按实际出库批次写追溯，终端从销售订单客户派生
            jdbcTemplate.update("""
                    INSERT INTO sc.quality_trace
                    (batch_no, material_batch_no, production_batch_no, outbound_delivery_id, terminal, trace_level)
                    SELECT ?,
                           (SELECT r.material_batch_no FROM sc.production_report r
                            WHERE r.batch_no = ? ORDER BY r.id LIMIT 1),
                           (SELECT r.order_no FROM sc.production_report r
                            WHERE r.batch_no = ? ORDER BY r.id LIMIT 1),
                           ?, ?, 'FINISHED'
                    WHERE NOT EXISTS (
                        SELECT 1 FROM sc.quality_trace t
                        WHERE t.batch_no = ? AND t.outbound_delivery_id = ?
                    )
                    """, alloc.get("batch_no"), alloc.get("batch_no"), alloc.get("batch_no"),
                    deliveryId, customerName, alloc.get("batch_no"), deliveryId);

            alloc.put("deliveryId", deliveryId);
            alloc.put("deliveryNo", deliveryNo);
            alloc.put("warehouseId", alloc.get("warehouse_id"));
            totalAllocated += qty;
            batchSummaries.add(alloc.get("batch_no") + "×" + qty);
        }

        auditLogService.logStrict("FEFO_ALLOCATE", "sc.outbound_delivery", deliveryId,
                "销售订单 " + orderNo + " FEFO 出库 " + deliveryNo + "，批次 "
                        + String.join(",", batchSummaries) + "，合计 " + totalAllocated + "，客户 " + customerName);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", deliveryId);
        result.put("deliveryNo", deliveryNo);
        result.put("deliveryNos", List.of(deliveryNo));
        result.put("orderId", orderId);
        result.put("orderNo", orderNo);
        result.put("deliveryDate", LocalDate.now());
        result.put("status", "DELIVERED");
        result.put("warehouseId", primaryWarehouseId);
        result.put("allocated", allocations);
        result.put("totalAllocated", totalAllocated);
        result.put("alreadyAllocated", false);
        return result;
    }

    private Map<String, Object> existingAllocationResult(Map<String, Object> order,
                                                         List<Map<String, Object>> existing) {
        Map<String, Object> first = existing.get(0);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", first.get("id"));
        out.put("deliveryNo", first.get("delivery_no"));
        out.put("deliveryNos", existing.stream().map(x -> x.get("delivery_no")).toList());
        out.put("orderId", order.get("id"));
        out.put("orderNo", order.get("order_no"));
        out.put("deliveryDate", first.get("delivery_date"));
        out.put("status", first.get("status"));
        out.put("deliveries", existing);
        out.put("alreadyAllocated", true);
        return out;
    }

    private String uniqueDeliveryNo(String base) {
        String candidate = base;
        int suffix = 2;
        while (Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM sc.outbound_delivery WHERE delivery_no = ?)",
                Boolean.class, candidate))) {
            candidate = base + "-R" + suffix++;
        }
        return candidate;
    }

    /**
     * 取消出库单：仅 DELIVERED/SHIPPED/PICKED 可取消，回补库存并清理追溯，
     * 取消后同一销售订单可重新 FEFO 分配。
     */
    @Transactional
    public Map<String, Object> cancelDelivery(long deliveryId) {
        // 与销售完单使用相同的锁顺序，避免开票和撤销同时成功。
        jdbcTemplate.queryForList("""
                SELECT o.id FROM sales.sales_order o JOIN sc.outbound_delivery d ON d.sales_order_id = o.id
                WHERE d.id = ? FOR UPDATE OF o
                """, deliveryId);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, delivery_no, sales_order_id, status, warehouse_id
                FROM sc.outbound_delivery WHERE id = ? FOR UPDATE
                """, deliveryId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "出库单不存在: " + deliveryId);
        }
        Map<String, Object> delivery = rows.get(0);
        String status = String.valueOf(delivery.get("status")).toUpperCase();
        if ("CANCELLED".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "出库单已取消");
        }
        if (!Set.of("DELIVERED", "SHIPPED", "PICKED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前状态不可取消: " + status);
        }
        if (Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM sc.outbound_delivery d
                    LEFT JOIN sales.sales_order o ON o.id = d.sales_order_id
                    WHERE d.id = ? AND (d.invoice_id IS NOT NULL OR o.status IN ('COMPLETED','REFUNDED')
                       OR EXISTS (SELECT 1 FROM sc.return_order r WHERE r.original_delivery_id = d.id)
                       OR EXISTS (SELECT 1 FROM public.fin_invoice i WHERE i.outbound_delivery_id = d.id)))
                """, Boolean.class, deliveryId))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "出库已关联完单、发票或退货，不能撤销回补库存，请按原单核对");
        }
        List<Map<String, Object>> batches = jdbcTemplate.queryForList("""
                SELECT id, inventory_id, batch_no, quantity FROM sc.outbound_delivery_batch
                WHERE delivery_id = ? ORDER BY id
                """, deliveryId);
        List<Map<String, Object>> restored = new ArrayList<>();
        for (Map<String, Object> b : batches) {
            long inventoryId = asLong(b.get("inventory_id"));
            int qty = asInt(b.get("quantity"));
            int updated = jdbcTemplate.update("""
                    UPDATE public.sc_inventory SET quantity = quantity + ? WHERE id = ?
                    """, qty, inventoryId);
            if (updated != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "回补库存失败，库存行不存在: " + inventoryId);
            }
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("inventoryId", inventoryId);
            one.put("batchNo", b.get("batch_no"));
            one.put("restoredQty", qty);
            restored.add(one);
        }
        int updated = jdbcTemplate.update("""
                UPDATE sc.outbound_delivery SET status = 'CANCELLED' WHERE id = ? AND status <> 'CANCELLED'
                """, deliveryId);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "出库单状态已变化，请刷新后重试");
        }
        jdbcTemplate.update("DELETE FROM sc.quality_trace WHERE outbound_delivery_id = ?", deliveryId);
        auditLogService.logStrict("FEFO_CANCEL", "sc.outbound_delivery", deliveryId,
                "取消出库单 " + delivery.get("delivery_no") + "，回补批次 " + restored.size() + " 行库存");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", deliveryId);
        result.put("deliveryNo", delivery.get("delivery_no"));
        result.put("status", "CANCELLED");
        result.put("restored", restored);
        return result;
    }

    /**
     * 生产报工（最小写流程）：
     * - 校验工单存在/未完成/未超报；校验批号唯一；
     * - 校验原料批次存在、已放行、未过期、未召回（隔离/过期阻断）；
     * - 写入 report(PENDING)、多原料关联，累加 production_order.reported_qty；
     * - 生成成品库存（quality_status=PENDING，待检验放行后才允许 FEFO）。
     */
    @Transactional
    public Map<String, Object> createProductionReport(Map<String, Object> body) {
        String orderNo = bodyString(body, "orderNo", "order_no");
        String batchNo = bodyString(body, "batchNo", "batch_no");
        if (orderNo == null || batchNo == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "工单号与批次号不能为空");
        }
        Long qtyObj = bodyLong(body, "reportQty", "report_qty", "quantity");
        if (qtyObj == null || qtyObj <= 0 || qtyObj > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "报工数量必须为大于 0 的整数");
        }
        int reportQty = qtyObj.intValue();

        List<Map<String, Object>> orders = jdbcTemplate.queryForList("""
                SELECT id, order_no, product_id, planned_qty, reported_qty, status
                FROM sc.production_order WHERE order_no = ? FOR UPDATE
                """, orderNo);
        if (orders.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "生产工单不存在: " + orderNo);
        }
        Map<String, Object> order = orders.get(0);
        String orderStatus = order.get("status") == null ? "" : String.valueOf(order.get("status")).toUpperCase();
        if (Set.of("CANCELLED", "CLOSED", "COMPLETED").contains(orderStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "生产工单状态 " + orderStatus + " 不允许新增报工");
        }
        int plannedQty = asInt(order.get("planned_qty"));
        int reportedQty = asInt(order.get("reported_qty"));
        if (plannedQty > 0 && reportedQty + reportQty > plannedQty) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "报工数量超出计划产量：已报 " + reportedQty + "，计划 " + plannedQty
                            + "，本次 " + reportQty);
        }
        if (order.get("product_id") == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "工单缺少产品");
        }
        long productId = asLong(order.get("product_id"));

        Integer duplicate = jdbcTemplate.queryForObject("""
                SELECT (SELECT COUNT(*) FROM sc.production_report WHERE batch_no = ?)
                     + (SELECT COUNT(*) FROM public.sc_inventory WHERE batch_no = ?)
                     + (SELECT COUNT(*) FROM sc.quality_inspection WHERE batch_no = ?)
                """, Integer.class, batchNo, batchNo, batchNo);
        if (duplicate != null && duplicate > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "批次号已存在: " + batchNo);
        }

        List<String> materialBatchNos = new ArrayList<>();
        Object listObj = body.get("materialBatchNos");
        if (listObj instanceof List<?> list) {
            for (Object o : list) {
                if (o != null && !String.valueOf(o).isBlank()) {
                    materialBatchNos.add(String.valueOf(o).trim());
                }
            }
        }
        String single = bodyString(body, "materialBatchNo", "material_batch_no");
        if (single != null) materialBatchNos.add(single);
        LinkedHashSet<String> distinctMaterials = new LinkedHashSet<>(materialBatchNos);
        if (distinctMaterials.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "原料批次不能为空");
        }
        List<Map<String, Object>> materialRows = validateMaterialBatches(new ArrayList<>(distinctMaterials));
        Long supplierId = materialRows.isEmpty() ? null : asLong(materialRows.get(0).get("supplier_id"));

        long warehouseId = bodyLong(body, "warehouseId", "warehouse_id") == null
                ? 1L : bodyLong(body, "warehouseId", "warehouse_id");
        Integer warehouseExists = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.md_warehouse WHERE id = ?", Integer.class, warehouseId);
        if (warehouseExists == null || warehouseExists == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "仓库不存在: " + warehouseId);
        }

        LocalDate reportDate = parseDate(body.get("reportDate"));
        if (reportDate == null) reportDate = LocalDate.now();
        LocalDate expiryDate = parseDate(body.get("expiryDate"));
        if (expiryDate == null) expiryDate = LocalDate.now().plusYears(3);
        if (!expiryDate.isAfter(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "成品有效期必须晚于当前日期");
        }
        Long unitCostObj = bodyLong(body, "unitCost", "unit_cost");
        BigDecimal unitCost = unitCostObj == null
                ? jdbcTemplate.queryForObject("SELECT COALESCE(cost, 0) FROM sales.product WHERE id = ?",
                        BigDecimal.class, productId)
                : BigDecimal.valueOf(unitCostObj);
        if (unitCost == null) unitCost = BigDecimal.ZERO;
        String zoneType = requiredZone(productId);
        String expiryStatus = expiryDate.isAfter(LocalDate.now().plusDays(90)) ? "AVAILABLE" : "NEAR_EXPIRY";
        String operator = bodyString(body, "operator");
        if (operator == null) operator = currentActor();
        String firstMaterial = distinctMaterials.iterator().next();

        Long reportId = jdbcTemplate.queryForObject("""
                INSERT INTO sc.production_report
                (order_no, product_id, batch_no, report_qty, material_batch_no, operator, report_date, quality_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING')
                RETURNING id
                """, Long.class, orderNo, productId, batchNo, reportQty, firstMaterial,
                operator, Date.valueOf(reportDate));

        for (String materialBatchNo : distinctMaterials) {
            jdbcTemplate.update("""
                    INSERT INTO sc.production_report_material (report_id, material_batch_no)
                    VALUES (?, ?)
                    ON CONFLICT (report_id, material_batch_no) DO NOTHING
                    """, reportId, materialBatchNo);
        }

        int orderUpdated = jdbcTemplate.update("""
                UPDATE sc.production_order
                SET reported_qty = reported_qty + ?,
                    status = CASE WHEN reported_qty + ? >= planned_qty THEN 'COMPLETED' ELSE 'PARTIAL' END,
                    completed_date = CASE WHEN reported_qty + ? >= planned_qty THEN CURRENT_DATE ELSE completed_date END
                WHERE order_no = ? AND reported_qty + ? <= planned_qty
                """, reportQty, reportQty, reportQty, orderNo, reportQty);
        if (orderUpdated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "生产工单已变化或超出计划产量，请重试");
        }

        Long inventoryId = jdbcTemplate.queryForObject("""
                INSERT INTO public.sc_inventory
                (warehouse_id, drug_id, batch_no, quantity, unit_cost, production_date, expiry_date,
                 status, zone_type, quality_status, locked_qty, supplier_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?)
                RETURNING id
                """, Long.class, warehouseId, productId, batchNo, reportQty, unitCost,
                Date.valueOf(LocalDate.now()), Date.valueOf(expiryDate), expiryStatus,
                zoneType, supplierId);

        syncAlerts();
        auditLogService.logStrict("PRODUCTION_REPORT_CREATE", "sc.production_report", reportId,
                "新增报工 " + batchNo + "（工单 " + orderNo + "，数量 " + reportQty
                        + "，原料 " + String.join(",", distinctMaterials) + "），成品库存待检");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", reportId);
        result.put("orderNo", orderNo);
        result.put("batchNo", batchNo);
        result.put("productId", productId);
        result.put("reportQty", reportQty);
        result.put("qualityStatus", "PENDING");
        result.put("materialBatchNos", distinctMaterials);
        result.put("reportedQty", reportedQty + reportQty);
        result.put("inventoryId", inventoryId);
        result.put("warehouseId", warehouseId);
        result.put("expiryDate", expiryDate);
        result.put("inventoryQualityStatus", "PENDING");
        return result;
    }

    /**
     * 检验放行/HOLD 最小写流程：
     * PASS -> 报工 RELEASED、库存 AVAILABLE（有效召回仍保持 RECALLED）；
     * HOLD -> 报工 HOLD、库存 HOLD；FAIL -> 报工 REJECTED、库存 REJECTED。
     */
    @Transactional
    public Map<String, Object> createQualityInspection(Map<String, Object> body) {
        String batchNo = bodyString(body, "batchNo", "batch_no");
        if (batchNo == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "批次号不能为空");
        }
        String rawResult = bodyString(body, "result");
        if (rawResult == null) rawResult = "PASS";
        String result = rawResult.toUpperCase();
        if ("REJECTED".equals(result)) result = "FAIL";
        if (!Set.of("PASS", "HOLD", "FAIL").contains(result)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "检验结果仅支持 PASS/HOLD/FAIL: " + rawResult);
        }
        String inspectionType = bodyString(body, "inspectionType", "inspection_type");
        if (inspectionType == null) inspectionType = "RELEASE";

        List<Map<String, Object>> reports = jdbcTemplate.queryForList("""
                SELECT id, product_id FROM sc.production_report WHERE batch_no = ? ORDER BY id
                """, batchNo);
        Long productId = bodyLong(body, "productId", "product_id");
        List<Map<String, Object>> invRows = jdbcTemplate.queryForList("""
                SELECT id, drug_id, quantity FROM public.sc_inventory WHERE batch_no = ? ORDER BY id FOR UPDATE
                """, batchNo);
        if (reports.isEmpty() && invRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "批次不存在: " + batchNo);
        }
        if (productId == null && !reports.isEmpty()) productId = asLong(reports.get(0).get("product_id"));
        if (productId == null && !invRows.isEmpty()) productId = asLong(invRows.get(0).get("drug_id"));

        String actor = bodyString(body, "inspectedBy", "inspected_by");
        if (actor == null) actor = currentActor();
        String note = bodyString(body, "note");
        if (note == null) note = "result=" + result;

        Long id = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('sc.quality_inspection','id'))", Long.class);
        String inspectionNo = "QC-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%04d", id);
        jdbcTemplate.update("""
                INSERT INTO sc.quality_inspection
                (id, inspection_no, batch_no, product_id, inspection_type, result,
                 inspected_by, inspected_at, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, now(), ?)
                """, id, inspectionNo, batchNo, productId, inspectionType, result, actor, note);

        String reportStatus = switch (result) {
            case "PASS" -> "RELEASED";
            case "HOLD" -> "HOLD";
            default -> "REJECTED";
        };
        jdbcTemplate.update("UPDATE sc.production_report SET quality_status = ? WHERE batch_no = ?",
                reportStatus, batchNo);

        String inventoryStatus;
        if ("PASS".equals(result)) {
            int activeRecall = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM sc.recall_task
                    WHERE batch_no = ? AND COALESCE(status, 'OPEN') <> 'CLOSED'
                    """, Integer.class, batchNo);
            if (activeRecall > 0) {
                jdbcTemplate.update("""
                        UPDATE public.sc_inventory SET quality_status = 'RECALLED' WHERE batch_no = ?
                        """, batchNo);
                inventoryStatus = "RECALLED";
            } else {
                jdbcTemplate.update("""
                        UPDATE public.sc_inventory SET quality_status = 'AVAILABLE' WHERE batch_no = ?
                        """, batchNo);
                inventoryStatus = "AVAILABLE";
            }
        } else {
            inventoryStatus = "HOLD".equals(result) ? "HOLD" : "REJECTED";
            jdbcTemplate.update("""
                    UPDATE public.sc_inventory SET quality_status = ? WHERE batch_no = ?
                    """, inventoryStatus, batchNo);
        }
        syncAlerts();
        auditLogService.logStrict("QUALITY_INSPECTION_CREATE", "sc.quality_inspection", id,
                "批次 " + batchNo + " 检验 " + inspectionNo + " 结果 " + result
                        + "，报工 " + reportStatus + "，库存 " + inventoryStatus);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("inspectionNo", inspectionNo);
        out.put("batchNo", batchNo);
        out.put("productId", productId);
        out.put("result", result);
        out.put("reportQualityStatus", reportStatus);
        out.put("inventoryQualityStatus", inventoryStatus);
        return out;
    }

    /**
     * 原料批次校验：必须存在、物料 ACTIVE、放行（行与收货单均 RELEASED）、未过期、未召回。
     */
    private List<Map<String, Object>> validateMaterialBatches(List<String> materialBatchNos) {
        List<Map<String, Object>> allRows = new ArrayList<>();
        for (String batchNo : materialBatchNos) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT l.id, l.batch_no, l.material_id, l.quantity, l.expiry_date,
                           l.quality_status AS line_quality_status,
                           r.receipt_no, r.status AS receipt_status, r.quality_status AS receipt_quality_status,
                           r.supplier_id, m.code AS material_code, m.name AS material_name,
                           m.status AS material_status
                    FROM sc.inbound_receipt_line l
                    JOIN sc.inbound_receipt r ON r.id = l.receipt_id
                    JOIN sc.material m ON m.id = l.material_id
                    WHERE l.batch_no = ?
                    ORDER BY l.id
                    """, batchNo);
            if (rows.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "原料批次不存在或未入库: " + batchNo);
            }
            Integer recallCount = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM sc.recall_task
                    WHERE batch_no = ? AND COALESCE(status, 'OPEN') <> 'CLOSED'
                    """, Integer.class, batchNo);
            if (recallCount != null && recallCount > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "原料批次处于召回状态，禁止投产: " + batchNo);
            }
            for (Map<String, Object> row : rows) {
                String materialStatus = String.valueOf(row.get("material_status")).toUpperCase();
                if (!"ACTIVE".equals(materialStatus)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "原料物料已停用: " + row.get("material_code"));
                }
                LocalDate expiry = rowDate(row.get("expiry_date"));
                if (expiry == null || !expiry.isAfter(LocalDate.now())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "原料批次已过期或缺少有效期: " + batchNo);
                }
                String lineQuality = String.valueOf(row.get("line_quality_status")).toUpperCase();
                String receiptQuality = String.valueOf(row.get("receipt_quality_status")).toUpperCase();
                String receiptStatus = row.get("receipt_status") == null ? "RECEIVED"
                        : String.valueOf(row.get("receipt_status")).toUpperCase();
                if (!"RELEASED".equals(lineQuality) || !"RELEASED".equals(receiptQuality)
                        || Set.of("CANCELLED", "REJECTED", "QUARANTINE").contains(receiptStatus)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "原料批次未放行/处于隔离状态，禁止投产: " + batchNo
                                    + "（行=" + lineQuality + "，收货单=" + receiptQuality + "）");
                }
            }
            allRows.addAll(rows);
        }
        return allRows;
    }

    private String requiredZone(long productId) {
        String zone = jdbcTemplate.queryForObject("""
                SELECT CASE WHEN EXISTS (
                    SELECT 1 FROM public.sc_inventory WHERE drug_id = ? AND zone_type = 'COLD'
                ) THEN 'COLD' ELSE 'NORMAL' END
                """, String.class, productId);
        return zone == null ? "NORMAL" : zone;
    }

    private String currentActor() {
        try {
            if (StpUtil.isLogin()) {
                Object u = StpUtil.getSession().get("username");
                return u == null ? String.valueOf(StpUtil.getLoginId()) : String.valueOf(u);
            }
        } catch (Exception ignored) {
            // 定时/测试/无登录上下文按 system 处理
        }
        return "system";
    }

    private String str(Object value) {
        if (value == null) return null;
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    private long asLong(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number n) return n.longValue();
        if (value instanceof Boolean b) return b ? 1L : 0L;
        try {
            return new BigDecimal(String.valueOf(value)).longValue();
        } catch (Exception e) {
            return 0L;
        }
    }

    private int asInt(Object value) {
        if (value == null) return 0;
        if (value instanceof Number n) return n.intValue();
        if (value instanceof Boolean b) return b ? 1 : 0;
        try {
            return new BigDecimal(String.valueOf(value)).intValue();
        } catch (Exception e) {
            return 0;
        }
    }

    private String bodyString(Map<String, Object> body, String... keys) {
        if (body == null) return null;
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null) {
                String s = String.valueOf(value).trim();
                if (!s.isEmpty()) return s;
            }
        }
        return null;
    }

    private Long bodyLong(Map<String, Object> body, String... keys) {
        if (body == null) return null;
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                try {
                    return new BigDecimal(String.valueOf(value).trim()).longValue();
                } catch (Exception e) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "字段 " + key + " 必须为数字");
                }
            }
        }
        return null;
    }

    private LocalDate parseDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate d) return d;
        if (value instanceof Date d) return d.toLocalDate();
        if (value instanceof Timestamp t) return t.toLocalDateTime().toLocalDate();
        if (value instanceof java.util.Date d) return new Date(d.getTime()).toLocalDate();
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) return null;
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "日期格式错误: " + s);
        }
    }

    private LocalDate rowDate(Object value) {
        try {
            return parseDate(value);
        } catch (Exception e) {
            return null;
        }
    }
}
