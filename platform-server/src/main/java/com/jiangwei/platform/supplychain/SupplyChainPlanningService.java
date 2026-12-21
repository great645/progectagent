package com.jiangwei.platform.supplychain;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.FinanceReturnService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 供应链计划/退货/生产 BOM P1：
 * - 补货计划按可用库存 + 在途 PO + 真实销量动态刷新，支持一键转 PO
 * - 退货单 CREATED→QUARANTINE→INSPECTED→RESTOCKED/DESTROYED→CLOSED 最小闭环
 * - 工单创建与 BOM 报工：按 BOM 扣减原料批次台账（FEFO）、生成 PENDING 成品库存
 */
@Service
@RequiredArgsConstructor
public class SupplyChainPlanningService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final SupplyChainProcurementService procurementService;
    private final FinanceReturnService returnFinance;

    // ==================== 补货计划 ====================

    @Transactional
    public List<Map<String, Object>> refreshReplenishment() {
        LocalDate maxSalesDate = null;
        List<Map<String, Object>> maxRows = jdbcTemplate.queryForList("""
                SELECT MAX(order_date) AS max_date FROM sales.sales_order WHERE status = 'COMPLETED'
                """);
        if (!maxRows.isEmpty()) {
            maxSalesDate = rowDate(maxRows.get(0).get("max_date"));
        }
        if (maxSalesDate == null) maxSalesDate = LocalDate.now();
        LocalDate windowStart = maxSalesDate.minusDays(89);
        LocalDate windowEnd = maxSalesDate;

        Map<Long, BigDecimal> salesByProduct = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT product_id, COALESCE(SUM(quantity), 0) AS sales_qty
                FROM sales.sales_order
                WHERE status = 'COMPLETED' AND order_date > ? AND order_date <= ?
                GROUP BY product_id
                """, java.sql.Date.valueOf(windowStart), java.sql.Date.valueOf(windowEnd))) {
            salesByProduct.put(asLong(row.get("product_id")), decimal(row.get("sales_qty")));
        }

        Map<Long, Map<Long, BigDecimal>> availableByProductWarehouse = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT i.drug_id, i.warehouse_id,
                       SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)) AS available
                FROM public.sc_inventory i
                WHERE i.expiry_date > CURRENT_DATE
                  AND COALESCE(i.quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                  AND COALESCE(i.status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                  AND NOT EXISTS (
                      SELECT 1 FROM sc.recall_task r
                      WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
                  )
                GROUP BY i.drug_id, i.warehouse_id
                """)) {
            long productId = asLong(row.get("drug_id"));
            long warehouseId = asLong(row.get("warehouse_id"));
            availableByProductWarehouse
                    .computeIfAbsent(productId, k -> new LinkedHashMap<>())
                    .put(warehouseId, decimal(row.get("available")));
        }

        Map<Long, BigDecimal> inTransitByProduct = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList("""
                SELECT l.drug_id,
                       COALESCE(SUM(GREATEST(l.quantity - l.received_qty, 0)), 0) AS in_transit
                FROM sc.purchase_order_line l
                JOIN public.sc_purchase_order po ON po.id = l.po_id
                WHERE l.line_type = 'FINISHED' AND l.drug_id IS NOT NULL
                  AND po.approval_status = 'APPROVED'
                  AND po.status IN ('OPEN', 'PARTIAL')
                  AND l.status NOT IN ('RECEIVED', 'CANCELLED', 'CLOSED')
                GROUP BY l.drug_id
                """)) {
            inTransitByProduct.put(asLong(row.get("drug_id")), decimal(row.get("in_transit")));
        }

        java.util.Set<Long> productIds = new java.util.LinkedHashSet<>();
        productIds.addAll(availableByProductWarehouse.keySet());
        productIds.addAll(salesByProduct.keySet());

        int rowsUpdated = 0;
        for (Long productId : productIds) {
            Map<Long, BigDecimal> whMap = availableByProductWarehouse.getOrDefault(productId, Map.of());
            BigDecimal available = BigDecimal.ZERO;
            long primaryWarehouse = 1L;
            BigDecimal maxAvailable = BigDecimal.valueOf(-1);
            for (Map.Entry<Long, BigDecimal> e : whMap.entrySet()) {
                available = available.add(e.getValue());
                if (e.getValue().compareTo(maxAvailable) > 0) {
                    maxAvailable = e.getValue();
                    primaryWarehouse = e.getKey();
                }
            }
            BigDecimal inTransit = inTransitByProduct.getOrDefault(productId, BigDecimal.ZERO);
            BigDecimal sales = salesByProduct.getOrDefault(productId, BigDecimal.ZERO);
            BigDecimal avgMonthly = sales.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP);
            int safetyDays = 30;
            int leadDays = 7;
            BigDecimal moq = BigDecimal.ZERO;
            BigDecimal target = avgMonthly.multiply(BigDecimal.valueOf(safetyDays + leadDays))
                    .divide(BigDecimal.valueOf(30), 2, RoundingMode.HALF_UP);
            BigDecimal suggested = target.subtract(available).subtract(inTransit);
            if (suggested.signum() < 0) suggested = BigDecimal.ZERO;
            suggested = suggested.setScale(0, RoundingMode.CEILING);
            if (suggested.signum() > 0 && suggested.compareTo(moq) < 0) suggested = moq;
            String basis = "可用库存 " + available.setScale(2, RoundingMode.HALF_UP)
                    + " + 在途 PO " + inTransit.setScale(2, RoundingMode.HALF_UP)
                    + " + 近90天销量 " + sales.setScale(2, RoundingMode.HALF_UP)
                    + "（月均 " + avgMonthly + "，窗口 " + windowStart + "~" + windowEnd + "），"
                    + "安全库存天数 " + safetyDays + " + 提前期 " + leadDays + " 天，MOQ " + moq
                    + "，目标库存 " + target;
            jdbcTemplate.update("""
                    DELETE FROM sc.replenishment_plan
                    WHERE product_id = ? AND status = 'SUGGESTED' AND warehouse_id IS DISTINCT FROM ?
                    """, productId, primaryWarehouse);
            jdbcTemplate.update("""
                    INSERT INTO sc.replenishment_plan
                    (product_id, warehouse_id, current_qty, avg_monthly_sales, suggested_qty, basis, status,
                     in_transit_qty, safety_stock_days, lead_time_days, moq, period_sales,
                     last_refreshed_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'SUGGESTED', ?, ?, ?, ?, ?, now(), now())
                    ON CONFLICT (product_id, warehouse_id) DO UPDATE SET
                        current_qty = EXCLUDED.current_qty,
                        avg_monthly_sales = EXCLUDED.avg_monthly_sales,
                        suggested_qty = EXCLUDED.suggested_qty,
                        basis = EXCLUDED.basis,
                        in_transit_qty = EXCLUDED.in_transit_qty,
                        safety_stock_days = EXCLUDED.safety_stock_days,
                        lead_time_days = EXCLUDED.lead_time_days,
                        moq = EXCLUDED.moq,
                        period_sales = EXCLUDED.period_sales,
                        last_refreshed_at = now(),
                        updated_at = now(),
                        status = CASE WHEN sc.replenishment_plan.status = 'CONVERTED'
                                      THEN 'CONVERTED' ELSE 'SUGGESTED' END
                    """, productId, primaryWarehouse,
                    available.setScale(0, RoundingMode.HALF_UP).intValue(), avgMonthly,
                    suggested.setScale(0, RoundingMode.HALF_UP).intValue(), basis,
                    inTransit, safetyDays, leadDays, moq, sales);
            rowsUpdated++;
        }
        auditLogService.logStrict("REPLENISHMENT_REFRESH", "sc.replenishment_plan", null,
                "按可用库存+在途PO+近90天销量动态刷新补货计划 " + rowsUpdated + " 条，销售窗口 "
                        + windowStart + "~" + windowEnd);
        return replenishmentList();
    }

    public List<Map<String, Object>> replenishmentList() {
        return jdbcTemplate.queryForList("""
                SELECT r.id, r.product_id, r.warehouse_id, r.current_qty, r.avg_monthly_sales,
                       r.suggested_qty, r.basis, r.status, r.in_transit_qty, r.safety_stock_days,
                       r.lead_time_days, r.moq, r.period_sales, r.last_refreshed_at, r.po_id,
                       p.name AS product_name, w.name AS warehouse_name
                FROM sc.replenishment_plan r
                LEFT JOIN sales.product p ON p.id = r.product_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                ORDER BY r.suggested_qty DESC, r.id
                """);
    }

    @Transactional
    public Map<String, Object> replenishmentToPurchaseOrder(long planId, Map<String, Object> body) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.replenishment_plan WHERE id = ? FOR UPDATE
                """, planId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "补货计划不存在: " + planId);
        }
        Map<String, Object> plan = rows.get(0);
        if (!"SUGGESTED".equalsIgnoreCase(str(plan.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 SUGGESTED 状态补货计划可转采购订单，当前: " + plan.get("status"));
        }
        int suggested = asInt(plan.get("suggested_qty"));
        if (suggested <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "建议补货数量必须大于 0");
        }
        long supplierId = bodyLong(body, "supplierId", "supplier_id") == null
                ? 1L : bodyLong(body, "supplierId", "supplier_id");
        long warehouseId = plan.get("warehouse_id") == null
                ? 1L : asLong(plan.get("warehouse_id"));
        int leadDays = plan.get("lead_time_days") == null ? 7 : asInt(plan.get("lead_time_days"));
        BigDecimal unitCost = bodyDecimal(body, "unitCost", "unit_cost");
        if (unitCost == null) {
            List<BigDecimal> costs = jdbcTemplate.queryForList(
                    "SELECT COALESCE(cost, 0) FROM sales.product WHERE id = ?",
                    BigDecimal.class, asLong(plan.get("product_id")));
            unitCost = costs.isEmpty() ? BigDecimal.ZERO : costs.get(0);
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("lineType", "FINISHED");
        item.put("drugId", asLong(plan.get("product_id")));
        item.put("quantity", suggested);
        item.put("unitCost", unitCost);
        item.put("expectedDate", LocalDate.now().plusDays(leadDays).toString());
        Map<String, Object> poBody = new LinkedHashMap<>();
        poBody.put("supplierId", supplierId);
        poBody.put("warehouseId", warehouseId);
        poBody.put("items", List.of(item));
        Map<String, Object> poResult = procurementService.createPurchaseOrder(poBody);
        @SuppressWarnings("unchecked")
        Map<String, Object> poOrder = (Map<String, Object>) poResult.get("order");
        long poId = asLong(poOrder.get("id"));
        jdbcTemplate.update("""
                UPDATE sc.replenishment_plan
                SET status = 'CONVERTED', po_id = ?, updated_at = now()
                WHERE id = ? AND status = 'SUGGESTED'
                """, poId, planId);
        auditLogService.logStrict("REPLENISHMENT_TO_PO", "sc.replenishment_plan", planId,
                "补货计划转采购订单 PO id=" + poId + "，数量 " + suggested + "，产品 "
                        + plan.get("product_id"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planId", planId);
        result.put("status", "CONVERTED");
        result.put("purchaseOrder", poResult);
        return result;
    }

    // ==================== 退货闭环 ====================

    public List<Map<String, Object>> returns() {
        return jdbcTemplate.queryForList("""
                SELECT r.*, p.name AS product_name, w.name AS warehouse_name, d.delivery_no
                FROM sc.return_order r
                LEFT JOIN sales.product p ON p.id = r.product_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                LEFT JOIN sc.outbound_delivery d ON d.id = r.original_delivery_id
                ORDER BY r.id DESC
                """);
    }

    public Map<String, Object> returnDetail(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.*, p.name AS product_name, w.name AS warehouse_name, d.delivery_no
                FROM sc.return_order r
                LEFT JOIN sales.product p ON p.id = r.product_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                LEFT JOIN sc.outbound_delivery d ON d.id = r.original_delivery_id
                WHERE r.id = ?
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退货单不存在: " + id);
        }
        return rows.get(0);
    }

    @Transactional
    public Map<String, Object> createReturn(Map<String, Object> body) {
        Long originalDeliveryId = bodyLong(body, "originalDeliveryId", "original_delivery_id", "deliveryId");
        String batchNo = bodyString(body, "batchNo", "batch_no");
        Long productId = bodyLong(body, "productId", "product_id");
        Long warehouseId = bodyLong(body, "warehouseId", "warehouse_id");
        String terminal = bodyString(body, "terminal", "customerName");
        String reason = bodyString(body, "reason");
        if (reason == null || reason.length() > 200) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请填写退货原因，最多 200 字");
        }
        Long lineId = bodyLong(body, "outboundBatchId");
        String key = bodyString(body, "requestKey");
        if (key != null && !key.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提交标识无效，请重新打开退货单");
        }
        String returnType = bodyString(body, "returnType", "return_type");
        if (returnType == null) returnType = "SALES_RETURN";
        String reasonCode = bodyString(body, "reasonCode", "reason_code");
        Long qtyObj = bodyLong(body, "quantity", "qty");
        if (qtyObj == null || qtyObj <= 0 || qtyObj > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "退货数量必须大于 0");
        }
        int quantity = qtyObj.intValue();
        String actor = currentActor();

        if (originalDeliveryId != null) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT d.id AS delivery_id, d.delivery_no, i.warehouse_id, d.status AS delivery_status,
                           so.product_id, so.customer_name, b.batch_no, b.quantity AS shipped_qty,
                           b.id AS outbound_batch_id
                    FROM sc.outbound_delivery d
                    JOIN sc.outbound_delivery_batch b ON b.delivery_id = d.id
                    JOIN sales.sales_order so ON so.id = d.sales_order_id
                    JOIN public.sc_inventory i ON i.id = b.inventory_id AND i.drug_id = so.product_id
                                             AND i.batch_no = b.batch_no
                    WHERE d.id = ? AND (?::text IS NULL OR b.batch_no = ?)
                      AND (?::bigint IS NULL OR b.id = ?)
                    ORDER BY b.id FOR UPDATE OF d, b
                    """, originalDeliveryId, batchNo, batchNo, lineId, lineId);
            if (rows.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到相符的原出库明细，请重新核对批号");
            }
            if (rows.size() != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "请指定唯一的原出库明细");
            }
            Map<String, Object> row = rows.get(0);
            if (!"DELIVERED".equalsIgnoreCase(str(row.get("delivery_status")))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "只能退回已实际交付的批次");
            }
            if ((productId != null && productId != asLong(row.get("product_id")))
                    || (warehouseId != null && warehouseId != asLong(row.get("warehouse_id")))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "退回商品或仓库与原出库记录不一致");
            }
            batchNo = str(row.get("batch_no"));
            lineId = asLong(row.get("outbound_batch_id"));
            productId = asLong(row.get("product_id"));
            warehouseId = asLong(row.get("warehouse_id"));
            terminal = str(row.get("customer_name"));
            if (key != null) {
                List<Map<String, Object>> old = jdbcTemplate.queryForList("""
                        SELECT id, outbound_batch_id, quantity, reason, created_by FROM sc.return_order
                        WHERE original_delivery_id = ? AND request_key = ?::uuid
                        """, originalDeliveryId, key);
                if (!old.isEmpty()) {
                    Map<String, Object> prev = old.get(0);
                    if (lineId != asLong(prev.get("outbound_batch_id")) || quantity != asInt(prev.get("quantity"))
                            || !reason.equals(prev.get("reason")) || !actor.equals(prev.get("created_by"))) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "本次提交与已登记的退货不一致，请刷新核对");
                    }
                    Map<String, Object> result = new LinkedHashMap<>(returnDetail(asLong(prev.get("id"))));
                    result.put("idempotent", true);
                    return result;
                }
            }
            int shipped = asInt(row.get("shipped_qty"));
            Integer returned = jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(quantity), 0) FROM sc.return_order
                    WHERE original_delivery_id = ? AND status <> 'REJECTED'
                      AND (outbound_batch_id = ? OR (outbound_batch_id IS NULL AND (batch_no IS NULL OR batch_no = ?)))
                    """, Integer.class, originalDeliveryId, lineId, batchNo);
            if ((returned == null ? 0L : returned.longValue()) + quantity > shipped) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "退货数量超过原出库数量：已退 " + returned + "，出库 " + shipped);
            }
        } else {
            if (lineId != null || key != null || productId == null || batchNo == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "非关联出库单退货必须提供 productId 与 batchNo");
            }
            Integer exists = jdbcTemplate.queryForObject("""
                    SELECT (SELECT COUNT(*) FROM public.sc_inventory WHERE drug_id = ? AND batch_no = ?)
                         + (SELECT COUNT(*) FROM sc.production_report WHERE batch_no = ?)
                         + (SELECT COUNT(*) FROM sc.batch WHERE batch_no = ?)
                    """, Integer.class, productId, batchNo, batchNo, batchNo);
            if (exists == null || exists == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退货批次不存在: " + batchNo);
            }
        }
        if (originalDeliveryId == null) {
            List<Long> whs = jdbcTemplate.queryForList("""
                    SELECT DISTINCT warehouse_id FROM public.sc_inventory
                    WHERE drug_id = ? AND batch_no = ? AND (?::bigint IS NULL OR warehouse_id = ?)
                    """, Long.class, productId, batchNo, warehouseId, warehouseId);
            if (whs.size() != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "无法唯一确认原批次仓库，请补齐出库证据");
            }
            warehouseId = whs.get(0);
        }

        Long id = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('sc.return_order','id'))", Long.class);
        String returnNo = "RET-" + LocalDate.now().getYear() + "-" + String.format("%03d", id);
        jdbcTemplate.update("""
                INSERT INTO sc.return_order
                (id, return_no, original_delivery_id, terminal, product_id, batch_no, quantity,
                 reason, status, return_type, warehouse_id, reason_code, created_by,
                 finance_status, updated_at, outbound_batch_id, request_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CREATED', ?, ?, ?, ?, 'PENDING', now(), ?, ?::uuid)
                """, id, returnNo, originalDeliveryId, terminal, productId, batchNo, quantity,
                reason, returnType, warehouseId, reasonCode, actor, lineId, key);
        auditLogService.logStrict("RETURN_CREATE", "sc.return_order", id,
                "创建退货单 " + returnNo + "，批次 " + batchNo + "，数量 " + quantity + "，原因: " + reason);
        return returnDetail(id);
    }

    @Transactional
    public Map<String, Object> quarantineReturn(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退货单不存在: " + id);
        }
        if (!"CREATED".equalsIgnoreCase(str(rows.get(0).get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 CREATED 状态退货单可隔离，当前: " + rows.get(0).get("status"));
        }
        jdbcTemplate.update("""
                UPDATE sc.return_order SET status = 'QUARANTINE', updated_at = now()
                WHERE id = ? AND status = 'CREATED'
                """, id);
        auditLogService.logStrict("RETURN_QUARANTINE", "sc.return_order", id,
                "退货单 " + rows.get(0).get("return_no") + " 隔离待检");
        return returnDetail(id);
    }

    @Transactional
    public Map<String, Object> inspectReturn(long id, Map<String, Object> body) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退货单不存在: " + id);
        }
        if (!"QUARANTINE".equalsIgnoreCase(str(rows.get(0).get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 QUARANTINE 状态退货单可质检，当前: " + rows.get(0).get("status"));
        }
        String raw = bodyString(body, "result");
        if (raw == null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请明确选择质检结果");
        String note = bodyString(body, "note");
        if (note == null || note.length() > 300) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请填写检验依据，最多 300 字");
        }
        String result = raw.toUpperCase();
        if (!Set.of("PASS", "FAIL", "REJECTED").contains(result)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "退货质检结果仅支持 PASS/FAIL");
        }
        boolean pass = "PASS".equals(result);
        String actor = currentActor();
        jdbcTemplate.update("""
                UPDATE sc.return_order
                SET inspection_result = ?, inspected_by = ?, inspected_at = now(), note = ?,
                    status = ?, updated_at = now()
                WHERE id = ? AND status = 'QUARANTINE'
                """, result, actor, note, pass ? "INSPECTED" : "REJECTED", id);
        auditLogService.logStrict("RETURN_INSPECT", "sc.return_order", id,
                "退货单 " + rows.get(0).get("return_no") + " 质检结果 " + result);
        return returnDetail(id);
    }

    @Transactional
    public Map<String, Object> disposeReturn(long id, Map<String, Object> body) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退货单不存在: " + id);
        }
        Map<String, Object> ret = rows.get(0);
        if (!"INSPECTED".equalsIgnoreCase(str(ret.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅 INSPECTED 状态退货单可处置，当前: " + ret.get("status"));
        }
        String disposition = bodyString(body, "disposition");
        if (disposition == null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请明确选择处置方式");
        disposition = disposition.toUpperCase();
        if (!Set.of("RESTOCK", "DESTROY").contains(disposition)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "处置方式仅支持 RESTOCK/DESTROY");
        }
        if ("RESTOCK".equals(disposition)) {
            long productId = asLong(ret.get("product_id"));
            String batchNo = str(ret.get("batch_no"));
            int qty = asInt(ret.get("quantity"));
            List<Map<String, Object>> invRows = jdbcTemplate.queryForList("""
                    SELECT * FROM public.sc_inventory
                    WHERE drug_id = ? AND batch_no = ?
                      AND warehouse_id = ?
                      AND (?::bigint IS NULL OR id = (SELECT b.inventory_id FROM sc.outbound_delivery_batch b WHERE b.id = ?))
                      AND NOT EXISTS (SELECT 1 FROM sc.quality_inspection q WHERE q.batch_no = ?
                          AND q.result IN ('HOLD','FAIL','REJECTED'))
                    ORDER BY id FOR UPDATE
                    """, productId, batchNo, ret.get("warehouse_id"), ret.get("outbound_batch_id"),
                    ret.get("outbound_batch_id"), batchNo);
            if (invRows.size() != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "原库存无法唯一定位或存在质量限制，暂停回库，请仓管复核批次 " + batchNo);
            }
            Map<String, Object> inv = invRows.get(0);
            LocalDate expiry = rowDate(inv.get("expiry_date"));
            if (expiry == null || !expiry.isAfter(LocalDate.now())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "批次已过期，禁止回库: " + batchNo);
            }
            String quality = String.valueOf(str(inv.get("quality_status"))).toUpperCase();
            String status = String.valueOf(str(inv.get("status"))).toUpperCase();
            if (!Set.of("AVAILABLE", "NEAR_EXPIRY").contains(quality)
                    || !Set.of("AVAILABLE", "NEAR_EXPIRY").contains(status)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "批次当前质量/效期状态不允许回库: " + quality + "/" + status);
            }
            Integer recalls = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM sc.recall_task
                    WHERE batch_no = ? AND COALESCE(status, 'OPEN') <> 'CLOSED'
                    """, Integer.class, batchNo);
            if (recalls != null && recalls > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "批次处于召回中，禁止回库: " + batchNo);
            }
            int updated = jdbcTemplate.update("""
                    UPDATE public.sc_inventory
                    SET quantity = quantity + ?
                    WHERE id = ? AND quantity >= 0
                    """, qty, asLong(inv.get("id")));
            if (updated != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "回库失败，库存已变化");
            }
        }
        String actor = currentActor();
        String newStatus = "RESTOCK".equals(disposition) ? "RESTOCKED" : "DESTROYED";
        jdbcTemplate.update("""
                UPDATE sc.return_order
                SET disposition = ?, disposed_by = ?, disposed_at = now(),
                    status = ?, updated_at = now()
                WHERE id = ? AND status = 'INSPECTED'
                """, disposition, actor, newStatus, id);
        auditLogService.logStrict("RETURN_DISPOSE", "sc.return_order", id,
                "退货单 " + ret.get("return_no") + " 处置 " + disposition + " -> " + newStatus);
        return returnDetail(id);
    }

    /** 兼容历史路径，与财务中心共用唯一贷项和审计。 */
    @Transactional
    public Map<String, Object> processReturnFinance(long id, Map<String, Object> body) {
        returnFinance.reverseReturn(id, body);
        return returnDetail(id);
    }

    // ==================== 生产工单 / BOM 报工 ====================

    @Transactional
    public Map<String, Object> createProductionOrder(Map<String, Object> body) {
        Long productId = bodyLong(body, "productId", "product_id");
        if (productId == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "产品不能为空");
        }
        List<Map<String, Object>> products = jdbcTemplate.queryForList("""
                SELECT id, name, status FROM sales.product WHERE id = ?
                """, productId);
        if (products.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "产品不存在: " + productId);
        }
        if (!"ACTIVE".equalsIgnoreCase(str(products.get(0).get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "产品已停用");
        }
        Long plannedObj = bodyLong(body, "plannedQty", "planned_qty", "quantity");
        if (plannedObj == null || plannedObj <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "计划产量必须大于 0");
        }
        String orderNo = bodyString(body, "orderNo", "order_no");
        Long id;
        if (orderNo == null) {
            id = jdbcTemplate.queryForObject(
                    "SELECT nextval(pg_get_serial_sequence('sc.production_order','id'))", Long.class);
            orderNo = "MO-" + LocalDate.now().getYear() + "-" + String.format("%03d", id);
        } else {
            Integer dup = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sc.production_order WHERE order_no = ?", Integer.class, orderNo);
            if (dup != null && dup > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工单号已存在: " + orderNo);
            }
            id = null;
        }
        String workshop = bodyString(body, "workshop");
        LocalDate plannedDate = parseDate(body.get("plannedDate") != null ? body.get("plannedDate") : body.get("planned_date"));
        if (plannedDate == null) plannedDate = LocalDate.now();
        if (id != null) {
            jdbcTemplate.update("""
                    INSERT INTO sc.production_order
                    (id, order_no, product_id, planned_qty, reported_qty, workshop, status, planned_date)
                    VALUES (?, ?, ?, ?, 0, ?, 'PLANNED', ?)
                    """, id, orderNo, productId, plannedObj.intValue(), workshop,
                    java.sql.Date.valueOf(plannedDate));
        } else {
            jdbcTemplate.update("""
                    INSERT INTO sc.production_order
                    (order_no, product_id, planned_qty, reported_qty, workshop, status, planned_date)
                    VALUES (?, ?, ?, 0, ?, 'PLANNED', ?)
                    """, orderNo, productId, plannedObj.intValue(), workshop,
                    java.sql.Date.valueOf(plannedDate));
        }
        auditLogService.logStrict("PRODUCTION_ORDER_CREATE", "sc.production_order", orderNo,
                "创建生产工单 " + orderNo + "，产品 " + productId + "，计划 " + plannedObj);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderNo", orderNo);
        result.put("productId", productId);
        result.put("plannedQty", plannedObj);
        result.put("status", "PLANNED");
        return result;
    }

    /**
     * BOM 报工：校验工单/批号/超报，按 BOM 单耗+损耗扣减原料批次台账（FEFO 条件扣减），
     * 生成 PENDING 成品库存，写多原料关联与审计。
     */
    @Transactional
    public Map<String, Object> reportWithBom(Map<String, Object> body) {
        String orderNo = bodyString(body, "orderNo", "order_no");
        String batchNo = bodyString(body, "batchNo", "batch_no");
        if (orderNo == null || batchNo == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "工单号与批次号不能为空");
        }
        Long qtyObj = bodyLong(body, "reportQty", "report_qty", "quantity");
        if (qtyObj == null || qtyObj <= 0 || qtyObj > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "报工数量必须大于 0");
        }
        int reportQty = qtyObj.intValue();
        List<Map<String, Object>> orders = jdbcTemplate.queryForList("""
                SELECT * FROM sc.production_order WHERE order_no = ? FOR UPDATE
                """, orderNo);
        if (orders.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "生产工单不存在: " + orderNo);
        }
        Map<String, Object> order = orders.get(0);
        String orderStatus = String.valueOf(str(order.get("status"))).toUpperCase();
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
        long productId = asLong(order.get("product_id"));
        Integer dup = jdbcTemplate.queryForObject("""
                SELECT (SELECT COUNT(*) FROM sc.production_report WHERE batch_no = ?)
                     + (SELECT COUNT(*) FROM public.sc_inventory WHERE batch_no = ?)
                     + (SELECT COUNT(*) FROM sc.quality_inspection WHERE batch_no = ?)
                """, Integer.class, batchNo, batchNo, batchNo);
        if (dup != null && dup > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "批次号已存在: " + batchNo);
        }

        List<Map<String, Object>> bomLines = jdbcTemplate.queryForList("""
                SELECT b.material_id, b.qty_per_unit, b.loss_rate, m.code, m.name, m.unit
                FROM sc.bom b JOIN sc.material m ON m.id = b.material_id
                WHERE b.product_id = ? AND b.status = 'ACTIVE'
                ORDER BY b.material_id
                """, productId);
        if (bomLines.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "产品未配置 BOM，不能按 BOM 报工");
        }

        List<Map<String, Object>> consumed = new ArrayList<>();
        for (Map<String, Object> bom : bomLines) {
            long materialId = asLong(bom.get("material_id"));
            BigDecimal perUnit = decimal(bom.get("qty_per_unit"));
            BigDecimal lossRate = bom.get("loss_rate") == null ? BigDecimal.ZERO : decimal(bom.get("loss_rate"));
            BigDecimal required = BigDecimal.valueOf(reportQty).multiply(perUnit)
                    .multiply(BigDecimal.ONE.add(lossRate)).setScale(4, RoundingMode.HALF_UP);
            if (required.signum() <= 0) continue;
            List<Map<String, Object>> stocks = jdbcTemplate.queryForList("""
                    SELECT mi.*, mi.quantity - mi.locked_qty AS available
                    FROM sc.material_inventory mi
                    WHERE mi.material_id = ?
                      AND mi.quantity - mi.locked_qty > 0
                      AND mi.expiry_date IS NOT NULL AND mi.expiry_date > CURRENT_DATE
                      AND mi.quality_status = 'RELEASED' AND mi.status = 'AVAILABLE'
                      AND NOT EXISTS (
                          SELECT 1 FROM sc.recall_task r
                          WHERE r.batch_no = mi.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
                      )
                    ORDER BY mi.expiry_date ASC, mi.id ASC
                    FOR UPDATE
                    """, materialId);
            BigDecimal available = BigDecimal.ZERO;
            for (Map<String, Object> s : stocks) available = available.add(decimal(s.get("available")));
            if (available.compareTo(required) < 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "BOM 原料库存不足：" + bom.get("code") + " " + bom.get("name")
                                + " 需要 " + required + "，可用 " + available);
            }
            BigDecimal remain = required;
            for (Map<String, Object> s : stocks) {
                if (remain.signum() <= 0) break;
                BigDecimal avail = decimal(s.get("available"));
                if (avail.signum() <= 0) continue;
                BigDecimal take = remain.min(avail);
                int updated = jdbcTemplate.update("""
                        UPDATE sc.material_inventory
                        SET quantity = quantity - ?, updated_at = now()
                        WHERE id = ? AND quantity - ? >= COALESCE(locked_qty, 0)
                        """, take, asLong(s.get("id")), take);
                if (updated != 1) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "原料库存已变化，请重试报工: " + s.get("batch_no"));
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("materialId", materialId);
                one.put("materialBatchNo", s.get("batch_no"));
                one.put("quantity", take);
                one.put("unitCost", s.get("unit_cost"));
                one.put("supplierId", s.get("supplier_id"));
                one.put("expiryDate", s.get("expiry_date"));
                consumed.add(one);
                remain = remain.subtract(take);
            }
            if (remain.signum() > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "原料批次扣减不足: " + bom.get("code"));
            }
        }

        String operator = bodyString(body, "operator");
        if (operator == null) operator = currentActor();
        LocalDate reportDate = parseDate(body.get("reportDate") != null ? body.get("reportDate") : body.get("report_date"));
        if (reportDate == null) reportDate = LocalDate.now();
        String firstMaterialBatch = consumed.isEmpty() ? null : str(consumed.get(0).get("materialBatchNo"));
        Long reportId = jdbcTemplate.queryForObject("""
                INSERT INTO sc.production_report
                (order_no, product_id, batch_no, report_qty, material_batch_no, operator, report_date, quality_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING')
                RETURNING id
                """, Long.class, orderNo, productId, batchNo, reportQty, firstMaterialBatch,
                operator, java.sql.Date.valueOf(reportDate));

        // 聚合到批次维度后写多原料关联
        Map<String, BigDecimal> byBatch = new LinkedHashMap<>();
        Map<String, Object> firstByBatch = new LinkedHashMap<>();
        for (Map<String, Object> c : consumed) {
            String mb = str(c.get("materialBatchNo"));
            byBatch.merge(mb, decimal(c.get("quantity")), BigDecimal::add);
            firstByBatch.putIfAbsent(mb, c);
        }
        for (Map.Entry<String, BigDecimal> e : byBatch.entrySet()) {
            jdbcTemplate.update("""
                    INSERT INTO sc.production_report_material (report_id, material_batch_no, quantity)
                    VALUES (?, ?, ?)
                    ON CONFLICT (report_id, material_batch_no) DO UPDATE SET
                        quantity = COALESCE(sc.production_report_material.quantity, 0) + EXCLUDED.quantity
                    """, reportId, e.getKey(), e.getValue());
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

        long warehouseId = bodyLong(body, "warehouseId", "warehouse_id") == null
                ? 1L : bodyLong(body, "warehouseId", "warehouse_id");
        LocalDate expiryDate = parseDate(body.get("expiryDate") != null ? body.get("expiryDate") : body.get("expiry_date"));
        if (expiryDate == null) expiryDate = LocalDate.now().plusYears(3);
        if (!expiryDate.isAfter(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "成品有效期必须晚于当前日期");
        }
        BigDecimal unitCost = bodyDecimal(body, "unitCost", "unit_cost");
        if (unitCost == null) {
            List<BigDecimal> costs = jdbcTemplate.queryForList(
                    "SELECT COALESCE(cost, 0) FROM sales.product WHERE id = ?", BigDecimal.class, productId);
            unitCost = costs.isEmpty() ? BigDecimal.ZERO : costs.get(0);
        }
        String productUnit = null;
        List<String> units = jdbcTemplate.queryForList(
                "SELECT unit FROM sales.product WHERE id = ?", String.class, productId);
        if (!units.isEmpty()) productUnit = units.get(0);
        String zone = productZone(productId);
        String expiryStatus = expiryDate.isAfter(LocalDate.now().plusDays(90)) ? "AVAILABLE" : "NEAR_EXPIRY";
        Long supplierId = consumed.isEmpty() || consumed.get(0).get("supplierId") == null
                ? null : asLong(consumed.get(0).get("supplierId"));
        Long batchId = upsertBatch(batchNo, "FINISHED", productId, null,
                LocalDate.now(), expiryDate, "PENDING", "PRODUCTION_REPORT", reportId);
        Long inventoryId = jdbcTemplate.queryForObject("""
                INSERT INTO public.sc_inventory
                (warehouse_id, drug_id, batch_no, quantity, unit_cost, production_date, expiry_date,
                 status, zone_type, quality_status, locked_qty, supplier_id, unit, batch_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?, ?)
                RETURNING id
                """, Long.class, warehouseId, productId, batchNo, reportQty, unitCost,
                java.sql.Date.valueOf(LocalDate.now()), java.sql.Date.valueOf(expiryDate),
                expiryStatus, zone, supplierId, productUnit, batchId);

        auditLogService.logStrict("PRODUCTION_REPORT_BOM", "sc.production_report", reportId,
                "BOM 报工 " + batchNo + "（工单 " + orderNo + "，数量 " + reportQty
                        + "，原料扣减批次 " + consumed.size() + " 条）");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", reportId);
        result.put("orderNo", orderNo);
        result.put("batchNo", batchNo);
        result.put("productId", productId);
        result.put("reportQty", reportQty);
        result.put("qualityStatus", "PENDING");
        result.put("consumedMaterials", consumed);
        result.put("inventoryId", inventoryId);
        result.put("reportedQty", reportedQty + reportQty);
        return result;
    }

    // ==================== 辅助 ====================

    private String productZone(long productId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT storage_condition FROM sales.product WHERE id = ?", productId);
        if (!rows.isEmpty()) {
            String cond = str(rows.get(0).get("storage_condition"));
            if (cond != null && (cond.contains("冷") || cond.toUpperCase().contains("COLD"))) {
                return "COLD";
            }
        }
        String existing = jdbcTemplate.queryForObject("""
                SELECT CASE WHEN EXISTS (
                    SELECT 1 FROM public.sc_inventory WHERE drug_id = ? AND zone_type = 'COLD'
                ) THEN 'COLD' ELSE 'NORMAL' END
                """, String.class, productId);
        return existing == null ? "NORMAL" : existing;
    }

    private Long upsertBatch(String batchNo, String batchType, Long productId, Long materialId,
                             LocalDate productionDate, LocalDate expiryDate,
                             String qualityStatus, String sourceType, Long sourceId) {
        jdbcTemplate.update("""
                INSERT INTO sc.batch
                (batch_no, batch_type, product_id, material_id, production_date, expiry_date,
                 quality_status, source_type, source_id, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (batch_no, batch_type) DO UPDATE SET
                    production_date = COALESCE(EXCLUDED.production_date, sc.batch.production_date),
                    expiry_date = COALESCE(EXCLUDED.expiry_date, sc.batch.expiry_date),
                    quality_status = EXCLUDED.quality_status,
                    source_type = EXCLUDED.source_type,
                    source_id = EXCLUDED.source_id,
                    updated_at = now()
                """, batchNo, batchType, productId, materialId,
                productionDate == null ? null : java.sql.Date.valueOf(productionDate),
                expiryDate == null ? null : java.sql.Date.valueOf(expiryDate),
                qualityStatus, sourceType, sourceId);
        return jdbcTemplate.queryForObject("""
                SELECT id FROM sc.batch WHERE batch_no = ? AND batch_type = ?
                """, Long.class, batchNo, batchType);
    }

    private String currentActor() {
        try {
            if (cn.dev33.satoken.stp.StpUtil.isLogin()) {
                Object u = cn.dev33.satoken.stp.StpUtil.getSession().get("username");
                return u == null ? String.valueOf(cn.dev33.satoken.stp.StpUtil.getLoginId()) : String.valueOf(u);
            }
        } catch (Exception ignored) {
            // 无登录上下文/测试按 system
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
        try {
            return new BigDecimal(String.valueOf(value)).longValue();
        } catch (Exception e) {
            return 0L;
        }
    }

    private int asInt(Object value) {
        if (value == null) return 0;
        if (value instanceof Number n) return n.intValue();
        try {
            return new BigDecimal(String.valueOf(value)).intValue();
        } catch (Exception e) {
            return 0;
        }
    }

    private BigDecimal decimal(Object value) {
        if (value == null) return BigDecimal.ZERO;
        if (value instanceof BigDecimal b) return b;
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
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
                    return new BigDecimal(String.valueOf(value).trim()).longValueExact();
                } catch (Exception e) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "字段 " + key + " 必须为数字");
                }
            }
        }
        return null;
    }

    private BigDecimal bodyDecimal(Map<String, Object> body, String... keys) {
        if (body == null) return null;
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                try {
                    return new BigDecimal(String.valueOf(value).trim());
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
        if (value instanceof java.sql.Date d) return d.toLocalDate();
        if (value instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate();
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
