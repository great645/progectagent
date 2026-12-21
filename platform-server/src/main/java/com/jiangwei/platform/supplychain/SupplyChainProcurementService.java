package com.jiangwei.platform.supplychain;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.FinanceApService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 供应链采购/验收/供应商 P1：
 * - PO 支持 MATERIAL/FINISHED 行项目，审批与供应商资质阻断/特批留痕
 * - GRN 收货→放行/驳回，放行回写 PO 行已收数量与状态，并写原料批次台账/成品库存
 * - 供应商评价按 PO/GRN 实际数据与参数化周期刷新
 * 写操作由控制器限制为 SUPPLY_CHAIN/ADMIN，并全部写审计。
 */
@Service
@RequiredArgsConstructor
public class SupplyChainProcurementService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    /**
     * 财务联动可选钩子：GRN 放行后生成应付（fin.ap_payable）。
     * 使用字段注入以保持既有构造函数/供应链单元测试兼容；Bean 缺失时不影响供应链原有行为。
     */
    @Autowired(required = false)
    private FinanceApService financeApService;

    // ==================== 查询 ====================

    public Map<String, Object> options() {
        return Map.of(
                "suppliers", jdbcTemplate.queryForList("""
                        SELECT s.id, s.name, s.code,
                               COALESCE(bool_and(q.expiry_date IS NOT NULL AND q.expiry_date >= CURRENT_DATE), false) AS qualified
                        FROM public.md_supplier s LEFT JOIN sc.supplier_qualification q ON q.supplier_id = s.id
                        WHERE s.status = 'ACTIVE' GROUP BY s.id, s.name, s.code ORDER BY s.code
                        """),
                "warehouses", jdbcTemplate.queryForList("SELECT id, name FROM public.md_warehouse ORDER BY id"),
                "products", jdbcTemplate.queryForList("""
                        SELECT id, sku_code AS code, name, unit FROM sales.product
                        WHERE status = 'ACTIVE' ORDER BY sku_code
                        """),
                "materials", jdbcTemplate.queryForList("""
                        SELECT id, code, name, unit FROM sc.material WHERE status = 'ACTIVE' ORDER BY code
                        """));
    }

    public Map<String, Object> purchaseOrderDetail(long id) {
        List<Map<String, Object>> headers = jdbcTemplate.queryForList("""
                SELECT po.*, s.name AS supplier_name, w.name AS warehouse_name,
                       p.name AS product_name, m.code AS material_code, m.name AS material_name
                FROM public.sc_purchase_order po
                LEFT JOIN public.md_supplier s ON s.id = po.supplier_id
                LEFT JOIN public.md_warehouse w ON w.id = po.warehouse_id
                LEFT JOIN sales.product p ON p.id = po.drug_id
                LEFT JOIN sc.material m ON m.id = po.material_id
                WHERE po.id = ?
                """, id);
        if (headers.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "采购订单不存在: " + id);
        }
        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT l.*, m.code AS material_code, m.name AS material_name,
                       p.name AS product_name, p.sku_code,
                       (SELECT COALESCE(SUM(rl.quantity),0) FROM sc.inbound_receipt_line rl
                        JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
                        WHERE rl.po_line_id = l.id AND r.status IN ('RECEIVED','PENDING','DRAFT')) AS pending_qty
                FROM sc.purchase_order_line l
                LEFT JOIN sc.material m ON m.id = l.material_id
                LEFT JOIN sales.product p ON p.id = l.drug_id
                WHERE l.po_id = ?
                ORDER BY l.line_no
                """, id);
        List<Map<String, Object>> receipts = jdbcTemplate.queryForList("""
                SELECT id, receipt_no, receipt_date, status, quality_status
                FROM sc.inbound_receipt WHERE purchase_order_id = ? ORDER BY id
                """, id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order", headers.get(0));
        result.put("lines", lines);
        result.put("receipts", receipts);
        return result;
    }

    public Map<String, Object> inboundReceiptDetail(long id) {
        List<Map<String, Object>> headers = jdbcTemplate.queryForList("""
                SELECT r.*, s.name AS supplier_name, w.name AS warehouse_name, po.po_no
                FROM sc.inbound_receipt r
                LEFT JOIN public.md_supplier s ON s.id = r.supplier_id
                LEFT JOIN public.md_warehouse w ON w.id = r.warehouse_id
                LEFT JOIN public.sc_purchase_order po ON po.id = r.purchase_order_id
                WHERE r.id = ?
                """, id);
        if (headers.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "入库验收单不存在: " + id);
        }
        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT l.*, m.code AS material_code, m.name AS material_name,
                       p.name AS product_name
                FROM sc.inbound_receipt_line l
                LEFT JOIN sc.material m ON m.id = l.material_id
                LEFT JOIN sales.product p ON p.id = l.drug_id
                WHERE l.receipt_id = ?
                ORDER BY l.id
                """, id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("receipt", headers.get(0));
        result.put("lines", lines);
        return result;
    }

    // ==================== PO 创建/审批/关闭 ====================

    @Transactional
    public Map<String, Object> createPurchaseOrder(Map<String, Object> body) {
        Long supplierId = bodyLong(body, "supplierId", "supplier_id");
        if (supplierId == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "供应商不能为空");
        }
        Map<String, Object> supplier = requireSupplier(supplierId);
        boolean special = bodyBoolean(body, "specialApproval", "special_approval");
        String specialReason = bodyString(body, "specialReason", "special_reason");
        if (special && specialReason == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "特批必须填写原因");
        }
        String snapshot = validateSupplierQualification(supplierId, special, specialReason);
        String actor = currentActor();

        List<Map<String, Object>> rawItems = extractItems(body);
        if (rawItems.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "采购行不能为空");
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        boolean hasMaterial = false;
        boolean hasFinished = false;
        BigDecimal totalQty = BigDecimal.ZERO;
        Long firstDrugId = null;
        Long firstMaterialId = null;
        BigDecimal firstCost = BigDecimal.ZERO;
        LocalDate firstExpected = null;
        String unit = null;

        int lineNo = 1;
        for (Map<String, Object> item : rawItems) {
            String lineType = bodyString(item, "lineType", "line_type");
            Long materialId = bodyLong(item, "materialId", "material_id");
            Long drugId = bodyLong(item, "drugId", "drug_id", "productId", "product_id");
            if (lineType == null) lineType = materialId != null ? "MATERIAL" : "FINISHED";
            lineType = lineType.toUpperCase();
            BigDecimal qty = bodyDecimal(item, "quantity", "qty");
            if (qty == null || qty.signum() <= 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "第 " + lineNo + " 行数量必须大于 0");
            }
            BigDecimal unitCost = bodyDecimal(item, "unitCost", "unit_cost");
            if (unitCost == null) unitCost = BigDecimal.ZERO;
            if (unitCost.signum() < 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "第 " + lineNo + " 行单价不能为负");
            }
            LocalDate expected = parseDate(item.get("expectedDate") != null ? item.get("expectedDate") : item.get("expected_date"));
            String lineUnit;
            if ("MATERIAL".equals(lineType)) {
                if (materialId == null) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "第 " + lineNo + " 行原料 PO 必须指定 materialId");
                }
                List<Map<String, Object>> mats = jdbcTemplate.queryForList("""
                        SELECT id, code, name, unit, status FROM sc.material WHERE id = ?
                        """, materialId);
                if (mats.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "原料不存在: " + materialId);
                }
                if (!"ACTIVE".equalsIgnoreCase(str(mats.get(0).get("status")))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "原料已停用: " + mats.get(0).get("code"));
                }
                lineUnit = str(mats.get(0).get("unit"));
                drugId = null;
                hasMaterial = true;
                if (firstMaterialId == null) firstMaterialId = materialId;
            } else if ("FINISHED".equals(lineType)) {
                if (drugId == null) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "第 " + lineNo + " 行成品 PO 必须指定 drugId");
                }
                List<Map<String, Object>> products = jdbcTemplate.queryForList("""
                        SELECT id, name, unit, status FROM sales.product WHERE id = ?
                        """, drugId);
                if (products.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "产品不存在: " + drugId);
                }
                if (!"ACTIVE".equalsIgnoreCase(str(products.get(0).get("status")))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "产品已停用: " + products.get(0).get("name"));
                }
                lineUnit = str(products.get(0).get("unit"));
                materialId = null;
                hasFinished = true;
                if (firstDrugId == null) firstDrugId = drugId;
            } else {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "未知采购行类型: " + lineType);
            }
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("lineNo", lineNo);
            line.put("lineType", lineType);
            line.put("materialId", materialId);
            line.put("drugId", drugId);
            line.put("quantity", qty);
            line.put("unitCost", unitCost);
            line.put("unit", lineUnit);
            line.put("expectedDate", expected);
            lines.add(line);
            totalQty = totalQty.add(qty);
            if (lineNo == 1) {
                firstCost = unitCost;
                firstExpected = expected;
                unit = lineUnit;
            }
            lineNo++;
        }

        Long warehouseId = bodyLong(body, "warehouseId", "warehouse_id");
        if (warehouseId != null && !warehouseExists(warehouseId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "仓库不存在: " + warehouseId);
        }
        LocalDate orderDate = parseDate(body.get("orderDate") != null ? body.get("orderDate") : body.get("order_date"));
        if (orderDate == null) orderDate = LocalDate.now();
        if (firstExpected == null) {
            firstExpected = parseDate(body.get("expectedDate") != null ? body.get("expectedDate") : body.get("expected_date"));
        }
        if (firstExpected == null) firstExpected = orderDate.plusDays(7);
        if (totalQty.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "采购数量过大");
        }

        String purchaseType = hasMaterial && hasFinished ? "MIXED"
                : (hasMaterial ? "MATERIAL" : "FINISHED");
        Long poId = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('public.sc_purchase_order','id'))", Long.class);
        String poNo = "PO-" + orderDate.getYear() + "-" + String.format("%03d", poId);
        jdbcTemplate.update("""
                INSERT INTO public.sc_purchase_order
                (id, po_no, supplier_id, drug_id, material_id, warehouse_id, purchase_type,
                 quantity, unit_cost, order_date, expected_date, received_qty, status,
                 grn_status, invoice_match_status, qualification_snapshot, approval_status,
                 special_approval, special_reason, created_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 'OPEN', 'PENDING', 'UNMATCHED', ?,
                        'PENDING', ?, ?, ?, now())
                """, poId, poNo, supplierId, firstDrugId, firstMaterialId, warehouseId,
                purchaseType, totalQty.setScale(0, RoundingMode.HALF_UP).intValue(), firstCost,
                java.sql.Date.valueOf(orderDate), java.sql.Date.valueOf(firstExpected),
                snapshot, special, specialReason, actor);
        for (Map<String, Object> line : lines) {
            jdbcTemplate.update("""
                    INSERT INTO sc.purchase_order_line
                    (po_id, line_no, line_type, material_id, drug_id, quantity, unit_cost, unit, expected_date, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN')
                    """, poId, line.get("lineNo"), line.get("lineType"), line.get("materialId"),
                    line.get("drugId"), line.get("quantity"), line.get("unitCost"), line.get("unit"),
                    line.get("expectedDate") == null ? null : java.sql.Date.valueOf((LocalDate) line.get("expectedDate")));
        }
        auditLogService.logStrict("PO_CREATE", "sc.purchase_order", poId,
                "创建采购订单 " + poNo + "，供应商 " + supplier.get("name") + "，行数 " + lines.size()
                        + (special ? "，特批:" + specialReason : ""));
        return purchaseOrderDetail(poId);
    }

    @Transactional
    public Map<String, Object> approvePurchaseOrder(long id, Map<String, Object> body) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM public.sc_purchase_order WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "采购订单不存在: " + id);
        }
        Map<String, Object> po = rows.get(0);
        String approval = str(po.get("approval_status"));
        if ("APPROVED".equalsIgnoreCase(approval)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单已审批");
        }
        String status = str(po.get("status"));
        if (Set.of("CANCELLED", "CLOSED").contains(String.valueOf(status).toUpperCase())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单已关闭，不能审批");
        }
        long supplierId = asLong(po.get("supplier_id"));
        requireSupplier(supplierId);
        boolean special = Boolean.TRUE.equals(po.get("special_approval"))
                || "true".equalsIgnoreCase(String.valueOf(po.get("special_approval")));
        String reason = str(po.get("special_reason"));
        String snapshot = validateSupplierQualification(supplierId, special, reason);
        String actor = currentActor();
        int updated = jdbcTemplate.update("""
                UPDATE public.sc_purchase_order
                SET approval_status = 'APPROVED', approved_by = ?, approved_at = now(),
                    qualification_snapshot = ?, updated_at = now()
                WHERE id = ? AND approval_status <> 'APPROVED'
                """, actor, snapshot, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单状态已变化，请刷新后重试");
        }
        auditLogService.logStrict("PO_APPROVE", "sc.purchase_order", id,
                "审批采购订单 " + po.get("po_no") + "，资质快照 " + snapshot
                        + (special ? "，特批:" + reason : ""));
        return purchaseOrderDetail(id);
    }

    @Transactional
    public Map<String, Object> closePurchaseOrder(long id, String reason) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM public.sc_purchase_order WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "采购订单不存在: " + id);
        }
        Map<String, Object> po = rows.get(0);
        String status = String.valueOf(str(po.get("status"))).toUpperCase();
        if (Set.of("CANCELLED", "CLOSED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单已关闭");
        }
        String newStatus = asLong(po.get("received_qty")) > 0 ? "CLOSED" : "CANCELLED";
        int updated = jdbcTemplate.update("""
                UPDATE public.sc_purchase_order
                SET status = ?, closed_at = now(), updated_at = now()
                WHERE id = ? AND status NOT IN ('CANCELLED','CLOSED')
                """, newStatus, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单状态已变化");
        }
        String note = reason == null || reason.isBlank() ? "关闭采购订单" : reason.trim();
        auditLogService.logStrict("PO_CLOSE", "sc.purchase_order", id,
                "关闭采购订单 " + po.get("po_no") + " -> " + newStatus + "，原因: " + note);
        return purchaseOrderDetail(id);
    }

    // ==================== GRN 收货/放行/驳回 ====================

    @Transactional
    public Map<String, Object> createInboundReceipt(Map<String, Object> body) {
        Long poId = bodyLong(body, "purchaseOrderId", "purchase_order_id", "poId");
        String poNo = bodyString(body, "poNo", "po_no");
        if (poId == null && poNo != null) {
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM public.sc_purchase_order WHERE po_no = ?", Long.class, poNo);
            if (!ids.isEmpty()) poId = ids.get(0);
        }
        if (poId == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "采购订单不能为空");
        }
        List<Map<String, Object>> poRows = jdbcTemplate.queryForList("""
                SELECT * FROM public.sc_purchase_order WHERE id = ? FOR UPDATE
                """, poId);
        if (poRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "采购订单不存在: " + poId);
        }
        Map<String, Object> po = poRows.get(0);
        if (!"APPROVED".equalsIgnoreCase(str(po.get("approval_status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单未审批，不能收货");
        }
        String poStatus = String.valueOf(str(po.get("status"))).toUpperCase();
        if (Set.of("CANCELLED", "CLOSED").contains(poStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "采购订单已关闭，不能收货");
        }
        long supplierId = asLong(po.get("supplier_id"));
        Map<String, Object> supplier = requireSupplier(supplierId);
        boolean special = Boolean.TRUE.equals(po.get("special_approval"))
                || "true".equalsIgnoreCase(String.valueOf(po.get("special_approval")));
        validateSupplierQualification(supplierId, special, str(po.get("special_reason")));

        Long warehouseId = bodyLong(body, "warehouseId", "warehouse_id");
        if (warehouseId == null) warehouseId = po.get("warehouse_id") == null ? 1L : asLong(po.get("warehouse_id"));
        if (!warehouseExists(warehouseId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "仓库不存在: " + warehouseId);
        }
        LocalDate receiptDate = parseDate(body.get("receiptDate") != null ? body.get("receiptDate") : body.get("receipt_date"));
        if (receiptDate == null) receiptDate = LocalDate.now();
        Long finalWarehouseId = warehouseId;
        LocalDate finalReceiptDate = receiptDate;
        String actor = currentActor();

        List<Map<String, Object>> poLines = jdbcTemplate.queryForList("""
                SELECT * FROM sc.purchase_order_line WHERE po_id = ? ORDER BY line_no FOR UPDATE
                """, poId);
        Map<Long, Map<String, Object>> lineById = new LinkedHashMap<>();
        for (Map<String, Object> l : poLines) {
            lineById.put(asLong(l.get("id")), l);
        }
        List<Map<String, Object>> rawLines = extractLines(body);
        if (rawLines.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入库行不能为空");
        }

        List<Map<String, Object>> normalized = new ArrayList<>();
        for (Map<String, Object> raw : rawLines) {
            Long poLineId = bodyLong(raw, "poLineId", "po_line_id", "lineId");
            Map<String, Object> poLine = poLineId == null ? null : lineById.get(poLineId);
            if (poLine == null) {
                Long matId = bodyLong(raw, "materialId", "material_id");
                Long drugId = bodyLong(raw, "drugId", "drug_id", "productId", "product_id");
                List<Map<String, Object>> matched = new ArrayList<>();
                for (Map<String, Object> l : poLines) {
                    if (matId != null && matId.equals(asLong(l.get("material_id")))
                            || drugId != null && drugId.equals(asLong(l.get("drug_id")))) {
                        matched.add(l);
                    }
                }
                if (matched.size() == 1) {
                    poLine = matched.get(0);
                    poLineId = asLong(poLine.get("id"));
                } else if (poLines.size() == 1 && matId == null && drugId == null) {
                    poLine = poLines.get(0);
                    poLineId = asLong(poLine.get("id"));
                }
            }
            if (poLine == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入库行未匹配到采购行");
            }
            String lineStatus = String.valueOf(str(poLine.get("status"))).toUpperCase();
            if (Set.of("RECEIVED", "CANCELLED", "CLOSED").contains(lineStatus)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "采购行已完成或关闭，不能继续收货: " + poLineId);
            }
            String lineType = String.valueOf(str(poLine.get("line_type"))).toUpperCase();
            Long materialId = asLong(poLine.get("material_id"));
            Long drugId = asLong(poLine.get("drug_id"));
            if ("MATERIAL".equals(lineType) && materialId <= 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "采购行为原料但缺少 material_id");
            }
            if ("FINISHED".equals(lineType) && drugId <= 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "采购行为成品但缺少 drug_id");
            }
            String batchNo = bodyString(raw, "batchNo", "batch_no");
            if (batchNo == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入库批次号不能为空");
            }
            BigDecimal qty = bodyDecimal(raw, "quantity", "qty");
            if (qty == null || qty.signum() <= 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入库数量必须大于 0");
            }
            LocalDate expiryDate = parseDate(raw.get("expiryDate") != null ? raw.get("expiryDate") : raw.get("expiry_date"));
            LocalDate productionDate = parseDate(raw.get("productionDate") != null ? raw.get("productionDate") : raw.get("production_date"));
            if (expiryDate == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入库批次必须填写有效期");
            }
            if (!expiryDate.isAfter(finalReceiptDate)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "入库批次有效期必须晚于收货日期: " + expiryDate);
            }
            if (productionDate != null && !expiryDate.isAfter(productionDate)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "有效期必须晚于生产日期");
            }
            BigDecimal pending = jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(l.quantity), 0)
                    FROM sc.inbound_receipt_line l
                    JOIN sc.inbound_receipt r ON r.id = l.receipt_id
                    WHERE l.po_line_id = ? AND r.status IN ('RECEIVED', 'PENDING', 'DRAFT')
                    """, BigDecimal.class, poLineId);
            if (pending == null) pending = BigDecimal.ZERO;
            BigDecimal received = decimal(poLine.get("received_qty"));
            BigDecimal ordered = decimal(poLine.get("quantity"));
            if (received.add(pending).add(qty).compareTo(ordered) > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "入库数量超过采购行剩余数量：已收 " + received + "，待检 " + pending
                                + "，本次 " + qty + "，订购 " + ordered);
            }
            BigDecimal unitCost = bodyDecimal(raw, "unitCost", "unit_cost");
            if (unitCost == null) unitCost = decimal(poLine.get("unit_cost"));
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("poLineId", poLineId);
            line.put("lineType", lineType);
            line.put("materialId", "MATERIAL".equals(lineType) ? materialId : null);
            line.put("drugId", "FINISHED".equals(lineType) ? drugId : null);
            line.put("batchNo", batchNo);
            line.put("quantity", qty);
            line.put("unitCost", unitCost);
            line.put("productionDate", productionDate);
            line.put("expiryDate", expiryDate);
            line.put("unit", poLine.get("unit"));
            normalized.add(line);
        }

        Long receiptId = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('sc.inbound_receipt','id'))", Long.class);
        String receiptNo = "GRN-" + finalReceiptDate.getYear() + "-" + String.format("%03d", receiptId);
        jdbcTemplate.update("""
                INSERT INTO sc.inbound_receipt
                (id, receipt_no, supplier_id, purchase_order_id, warehouse_id, receipt_date,
                 status, quality_status, created_by, received_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'RECEIVED', 'PENDING', ?, ?, now())
                """, receiptId, receiptNo, supplierId, poId, finalWarehouseId,
                java.sql.Date.valueOf(finalReceiptDate), actor, actor);
        for (Map<String, Object> line : normalized) {
            String batchType = line.get("materialId") != null ? "MATERIAL" : "FINISHED";
            Long batchId = upsertBatch(str(line.get("batchNo")), batchType,
                    (Long) line.get("drugId"), (Long) line.get("materialId"),
                    (LocalDate) line.get("productionDate"), (LocalDate) line.get("expiryDate"),
                    "PENDING", "GRN", receiptId);
            jdbcTemplate.update("""
                    INSERT INTO sc.inbound_receipt_line
                    (receipt_id, material_id, drug_id, po_line_id, batch_no, quantity, unit_cost,
                     production_date, expiry_date, quality_status, unit, batch_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                    """, receiptId, line.get("materialId"), line.get("drugId"), line.get("poLineId"),
                    line.get("batchNo"), line.get("quantity"), line.get("unitCost"),
                    line.get("productionDate") == null ? null : java.sql.Date.valueOf((LocalDate) line.get("productionDate")),
                    java.sql.Date.valueOf((LocalDate) line.get("expiryDate")), line.get("unit"), batchId);
        }
        // 回写 PO 的 GRN 状态（待检/在途）
        jdbcTemplate.update("""
                UPDATE public.sc_purchase_order SET grn_status = 'PENDING', updated_at = now()
                WHERE id = ? AND grn_status = 'PENDING'
                """, poId);
        auditLogService.logStrict("GRN_CREATE", "sc.inbound_receipt", receiptId,
                "创建入库验收单 " + receiptNo + "，PO " + po.get("po_no") + "，供应商 "
                        + supplier.get("name") + "，行数 " + normalized.size());
        return inboundReceiptDetail(receiptId);
    }

    @Transactional
    public Map<String, Object> releaseInboundReceipt(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.inbound_receipt WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "入库验收单不存在: " + id);
        }
        Map<String, Object> receipt = rows.get(0);
        String status = str(receipt.get("status"));
        String quality = str(receipt.get("quality_status"));
        if ("RELEASED".equalsIgnoreCase(status) || "RELEASED".equalsIgnoreCase(quality)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "入库验收单已放行");
        }
        if ("REJECTED".equalsIgnoreCase(status) || "REJECTED".equalsIgnoreCase(quality)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "入库验收单已驳回");
        }
        if (!"RECEIVED".equalsIgnoreCase(status) || !"PENDING".equalsIgnoreCase(quality)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅待检入库单可放行，当前状态: " + status + "/" + quality);
        }
        long supplierId = asLong(receipt.get("supplier_id"));
        long warehouseId = asLong(receipt.get("warehouse_id"));
        Long poId = receipt.get("purchase_order_id") == null ? null : asLong(receipt.get("purchase_order_id"));
        Map<String, Object> po = null;
        boolean special = false;
        String specialReason = null;
        if (poId != null) {
            List<Map<String, Object>> poRows = jdbcTemplate.queryForList("""
                    SELECT * FROM public.sc_purchase_order WHERE id = ? FOR UPDATE
                    """, poId);
            if (poRows.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "关联采购订单不存在");
            }
            po = poRows.get(0);
            special = Boolean.TRUE.equals(po.get("special_approval"))
                    || "true".equalsIgnoreCase(String.valueOf(po.get("special_approval")));
            specialReason = str(po.get("special_reason"));
        }
        requireSupplier(supplierId);
        validateSupplierQualification(supplierId, special, specialReason);

        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT * FROM sc.inbound_receipt_line WHERE receipt_id = ? ORDER BY id FOR UPDATE
                """, id);
        if (lines.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "入库验收单没有明细行");
        }
        String actor = currentActor();
        List<Map<String, Object>> released = new ArrayList<>();
        List<String> batchNos = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            LocalDate expiry = rowDate(line.get("expiry_date"));
            if (expiry == null || !expiry.isAfter(LocalDate.now())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "批次已过期或缺少有效期，禁止放行: " + line.get("batch_no"));
            }
            BigDecimal qty = decimal(line.get("quantity"));
            if (qty.signum() <= 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入库数量必须大于 0");
            }
            Long poLineId = line.get("po_line_id") == null ? null : asLong(line.get("po_line_id"));
            if (poLineId != null) {
                List<Map<String, Object>> poLineRows = jdbcTemplate.queryForList("""
                        SELECT * FROM sc.purchase_order_line WHERE id = ? FOR UPDATE
                        """, poLineId);
                if (poLineRows.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "PO 行不存在: " + poLineId);
                }
                Map<String, Object> poLine = poLineRows.get(0);
                BigDecimal ordered = decimal(poLine.get("quantity"));
                BigDecimal received = decimal(poLine.get("received_qty"));
                if (received.add(qty).compareTo(ordered) > 0) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "放行数量超过采购行剩余数量: " + poLineId);
                }
                int poLineUpdated = jdbcTemplate.update("""
                        UPDATE sc.purchase_order_line
                        SET received_qty = received_qty + ?,
                            status = CASE WHEN received_qty + ? >= quantity THEN 'RECEIVED'
                                          WHEN received_qty + ? > 0 THEN 'PARTIAL' ELSE 'OPEN' END,
                            updated_at = now()
                        WHERE id = ? AND received_qty + ? <= quantity
                        """, qty, qty, qty, poLineId, qty);
                if (poLineUpdated != 1) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "采购行状态已变化，请重试");
                }
            }

            if (line.get("material_id") != null) {
                long materialId = asLong(line.get("material_id"));
                jdbcTemplate.update("""
                        INSERT INTO sc.material_inventory
                        (material_id, warehouse_id, batch_no, receipt_id, receipt_line_id, quantity,
                         locked_qty, unit_cost, production_date, expiry_date, quality_status, status,
                         supplier_id, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?, ?, 'RELEASED', 'AVAILABLE', ?, now())
                        ON CONFLICT (warehouse_id, material_id, batch_no) DO UPDATE SET
                            quantity = sc.material_inventory.quantity + EXCLUDED.quantity,
                            unit_cost = COALESCE(EXCLUDED.unit_cost, sc.material_inventory.unit_cost),
                            production_date = COALESCE(EXCLUDED.production_date, sc.material_inventory.production_date),
                            expiry_date = EXCLUDED.expiry_date,
                            quality_status = CASE WHEN sc.material_inventory.quality_status = 'QUARANTINE'
                                                  THEN 'QUARANTINE' ELSE 'RELEASED' END,
                            status = CASE WHEN sc.material_inventory.status = 'QUARANTINE'
                                          THEN 'QUARANTINE' ELSE 'AVAILABLE' END,
                            supplier_id = COALESCE(EXCLUDED.supplier_id, sc.material_inventory.supplier_id),
                            updated_at = now()
                        """, materialId, warehouseId, line.get("batch_no"), id, line.get("id"),
                        qty, line.get("unit_cost"),
                        line.get("production_date") == null ? null : line.get("production_date"),
                        line.get("expiry_date"), supplierId);
            } else if (line.get("drug_id") != null) {
                long drugId = asLong(line.get("drug_id"));
                String zone = productZone(drugId);
                String expiryStatus = expiry.isAfter(LocalDate.now().plusDays(90)) ? "AVAILABLE" : "NEAR_EXPIRY";
                String unit = str(line.get("unit"));
                if (unit == null) {
                    List<String> units = jdbcTemplate.queryForList(
                            "SELECT unit FROM sales.product WHERE id = ?", String.class, drugId);
                    unit = units.isEmpty() ? "盒" : units.get(0);
                }
                jdbcTemplate.update("""
                        INSERT INTO public.sc_inventory
                        (warehouse_id, drug_id, batch_no, quantity, unit_cost, production_date, expiry_date,
                         status, zone_type, quality_status, locked_qty, supplier_id, unit, batch_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?, ?)
                        ON CONFLICT (warehouse_id, drug_id, batch_no) DO UPDATE SET
                            quantity = public.sc_inventory.quantity + EXCLUDED.quantity,
                            unit_cost = EXCLUDED.unit_cost,
                            expiry_date = EXCLUDED.expiry_date,
                            quality_status = CASE WHEN public.sc_inventory.quality_status IN ('AVAILABLE', 'NEAR_EXPIRY')
                                                  THEN 'PENDING' ELSE public.sc_inventory.quality_status END,
                            unit = COALESCE(EXCLUDED.unit, public.sc_inventory.unit)
                        """, warehouseId, drugId, line.get("batch_no"), qty.setScale(0, RoundingMode.HALF_UP).intValue(),
                        line.get("unit_cost"),
                        line.get("production_date") == null ? null : line.get("production_date"),
                        line.get("expiry_date"), expiryStatus, zone, supplierId, unit,
                        line.get("batch_id"));
            } else {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "入库行缺少原料/成品标识");
            }
            jdbcTemplate.update("""
                    UPDATE sc.inbound_receipt_line
                    SET quality_status = 'RELEASED', accepted_qty = quantity
                    WHERE id = ?
                    """, line.get("id"));
            batchNos.add(str(line.get("batch_no")));
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("lineId", line.get("id"));
            one.put("batchNo", line.get("batch_no"));
            one.put("quantity", qty);
            one.put("materialId", line.get("material_id"));
            one.put("drugId", line.get("drug_id"));
            released.add(one);
        }

        int updated = jdbcTemplate.update("""
                UPDATE sc.inbound_receipt
                SET status = 'RELEASED', quality_status = 'RELEASED', released_by = ?,
                    released_at = now(), updated_at = now()
                WHERE id = ? AND status = 'RECEIVED' AND quality_status = 'PENDING'
                """, actor, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "入库验收单状态已变化，请刷新后重试");
        }
        if (!batchNos.isEmpty()) {
            for (String batchNo : batchNos) {
                jdbcTemplate.update("""
                        UPDATE sc.batch SET quality_status = 'RELEASED', updated_at = now()
                        WHERE batch_no = ?
                        """, batchNo);
            }
        }
        if (poId != null) {
            Map<String, Object> summary = jdbcTemplate.queryForMap("""
                    SELECT COALESCE(SUM(received_qty), 0) AS received,
                           COALESCE(SUM(quantity), 0) AS ordered,
                           COALESCE(BOOL_AND(received_qty >= quantity), FALSE) AS all_received
                    FROM sc.purchase_order_line WHERE po_id = ?
                    """, poId);
            BigDecimal sumReceived = decimal(summary.get("received"));
            boolean allReceived = Boolean.TRUE.equals(summary.get("all_received"));
            String poStatus = allReceived ? "RECEIVED" : (sumReceived.signum() > 0 ? "PARTIAL" : "OPEN");
            jdbcTemplate.update("""
                    UPDATE public.sc_purchase_order
                    SET received_qty = ?, status = ?, grn_status = ?, updated_at = now()
                    WHERE id = ?
                    """, sumReceived.setScale(0, RoundingMode.HALF_UP).intValue(), poStatus,
                    allReceived ? "RECEIVED" : (sumReceived.signum() > 0 ? "PARTIAL" : "PENDING"), poId);
        }
        auditLogService.logStrict("GRN_RELEASE", "sc.inbound_receipt", id,
                "入库验收单 " + receipt.get("receipt_no") + " 放行，行数 " + released.size()
                        + "，明细 " + released);
        if (financeApService != null) {
            financeApService.createPayablesForGrn(id);
        }
        return inboundReceiptDetail(id);
    }

    @Transactional
    public Map<String, Object> rejectInboundReceipt(long id, String reason) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.inbound_receipt WHERE id = ? FOR UPDATE
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "入库验收单不存在: " + id);
        }
        Map<String, Object> receipt = rows.get(0);
        String status = str(receipt.get("status"));
        String quality = str(receipt.get("quality_status"));
        if (!"RECEIVED".equalsIgnoreCase(status) || !"PENDING".equalsIgnoreCase(quality)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅待检入库单可驳回，当前状态: " + status + "/" + quality);
        }
        String why = reason == null || reason.isBlank() ? "验收驳回" : reason.trim();
        int updated = jdbcTemplate.update("""
                UPDATE sc.inbound_receipt
                SET status = 'REJECTED', quality_status = 'REJECTED', reject_reason = ?, updated_at = now()
                WHERE id = ? AND status = 'RECEIVED' AND quality_status = 'PENDING'
                """, why, id);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "入库验收单状态已变化");
        }
        jdbcTemplate.update("""
                UPDATE sc.inbound_receipt_line SET quality_status = 'REJECTED' WHERE receipt_id = ?
                """, id);
        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT batch_no FROM sc.inbound_receipt_line WHERE receipt_id = ?
                """, id);
        for (Map<String, Object> line : lines) {
            jdbcTemplate.update("""
                    UPDATE sc.batch SET quality_status = 'REJECTED', updated_at = now() WHERE batch_no = ?
                    """, line.get("batch_no"));
        }
        auditLogService.logStrict("GRN_REJECT", "sc.inbound_receipt", id,
                "驳回入库验收单 " + receipt.get("receipt_no") + "，原因: " + why);
        return inboundReceiptDetail(id);
    }

    // ==================== 供应商绩效（参数化周期 + 实际单据） ====================

    @Transactional
    public List<Map<String, Object>> refreshSupplierEvals(String period) {
        String p = (period == null || period.isBlank()) ? YearMonth.now().toString() : period.trim();
        YearMonth ym;
        try {
            ym = YearMonth.parse(p);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "周期格式应为 YYYY-MM: " + period);
        }
        LocalDate end = ym.atEndOfMonth();
        LocalDate start = ym.minusMonths(2).atDay(1);

        // 供应商列表
        List<Map<String, Object>> suppliers = jdbcTemplate.queryForList("""
                SELECT id, code, name FROM public.md_supplier WHERE status = 'ACTIVE' ORDER BY id
                """);
        // PO 交付指标：窗口内下单，已完成=received_qty>=quantity；准时=存在放行 GRN 且收货日<=预计交期
        List<Map<String, Object>> poMetrics = jdbcTemplate.queryForList("""
                SELECT po.supplier_id,
                       COUNT(*) AS total_po,
                       COUNT(*) FILTER (WHERE COALESCE(po.received_qty, 0) >= po.quantity) AS delivered_po,
                       COUNT(*) FILTER (
                           WHERE COALESCE(po.received_qty, 0) >= po.quantity
                             AND EXISTS (
                                 SELECT 1 FROM sc.inbound_receipt r
                                 WHERE r.purchase_order_id = po.id AND r.status = 'RELEASED'
                                   AND (po.expected_date IS NULL OR r.receipt_date <= po.expected_date)
                             )
                       ) AS on_time_po
                FROM public.sc_purchase_order po
                WHERE po.order_date BETWEEN ? AND ?
                GROUP BY po.supplier_id
                """, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end));
        Map<Long, Map<String, Object>> poBySupplier = new LinkedHashMap<>();
        for (Map<String, Object> m : poMetrics) poBySupplier.put(asLong(m.get("supplier_id")), m);

        // GRN 质量合格率
        List<Map<String, Object>> receiptMetrics = jdbcTemplate.queryForList("""
                SELECT r.supplier_id,
                       COUNT(*) AS total_receipt,
                       COUNT(*) FILTER (WHERE r.status = 'RELEASED') AS released_receipt
                FROM sc.inbound_receipt r
                WHERE r.receipt_date BETWEEN ? AND ?
                  AND r.status IN ('RELEASED', 'REJECTED')
                GROUP BY r.supplier_id
                """, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end));
        Map<Long, Map<String, Object>> receiptBySupplier = new LinkedHashMap<>();
        for (Map<String, Object> m : receiptMetrics) receiptBySupplier.put(asLong(m.get("supplier_id")), m);

        // 价格偏差：窗口内 PO 行单价相对同物料/成品全局均价的平均绝对偏差
        List<Map<String, Object>> lineCosts = jdbcTemplate.queryForList("""
                SELECT po.supplier_id, l.line_type, COALESCE(l.material_id, 0) AS material_id,
                       COALESCE(l.drug_id, 0) AS drug_id, l.unit_cost
                FROM sc.purchase_order_line l
                JOIN public.sc_purchase_order po ON po.id = l.po_id
                WHERE po.order_date BETWEEN ? AND ?
                """, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end));
        Map<String, BigDecimal[]> globalCost = new LinkedHashMap<>();
        Map<Long, Map<String, BigDecimal[]>> supplierCost = new LinkedHashMap<>();
        for (Map<String, Object> row : lineCosts) {
            String key = row.get("line_type") + ":" + row.get("material_id") + ":" + row.get("drug_id");
            BigDecimal cost = decimal(row.get("unit_cost"));
            accumulate(globalCost, key, cost);
            long sid = asLong(row.get("supplier_id"));
            accumulate(supplierCost.computeIfAbsent(sid, k -> new LinkedHashMap<>()), key, cost);
        }

        String actor = currentActor();
        for (Map<String, Object> supplier : suppliers) {
            long sid = asLong(supplier.get("id"));
            Map<String, Object> pm = poBySupplier.getOrDefault(sid, Map.of());
            long totalPo = asLong(pm.get("total_po"));
            long delivered = asLong(pm.get("delivered_po"));
            long onTime = asLong(pm.get("on_time_po"));
            BigDecimal otd = delivered == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(onTime * 100.0 / delivered).setScale(2, RoundingMode.HALF_UP);
            BigDecimal otif = totalPo == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(onTime * 100.0 / totalPo).setScale(2, RoundingMode.HALF_UP);
            Map<String, Object> rm = receiptBySupplier.getOrDefault(sid, Map.of());
            long totalReceipt = asLong(rm.get("total_receipt"));
            long released = asLong(rm.get("released_receipt"));
            BigDecimal qualityPass = totalReceipt == 0 ? BigDecimal.valueOf(100)
                    : BigDecimal.valueOf(released * 100.0 / totalReceipt).setScale(2, RoundingMode.HALF_UP);
            BigDecimal priceVar = priceVariance(supplierCost.get(sid), globalCost);
            BigDecimal score = otd.multiply(BigDecimal.valueOf(0.35))
                    .add(otif.multiply(BigDecimal.valueOf(0.25)))
                    .add(qualityPass.multiply(BigDecimal.valueOf(0.30)))
                    .add(BigDecimal.valueOf(100).subtract(priceVar.min(BigDecimal.valueOf(100)))
                            .multiply(BigDecimal.valueOf(0.10)))
                    .setScale(2, RoundingMode.HALF_UP);
            if (score.compareTo(BigDecimal.ZERO) < 0) score = BigDecimal.ZERO;
            BigDecimal finalScore = score;
            String grade = finalScore.compareTo(BigDecimal.valueOf(90)) >= 0 ? "A"
                    : (finalScore.compareTo(BigDecimal.valueOf(75)) >= 0 ? "B" : "C");
            jdbcTemplate.update("""
                    INSERT INTO sc.supplier_eval
                    (supplier_id, period_month, otd_rate, otif_rate, quality_pass_rate,
                     price_variance, score, grade, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, now())
                    ON CONFLICT (supplier_id, period_month) DO UPDATE SET
                        otd_rate = EXCLUDED.otd_rate, otif_rate = EXCLUDED.otif_rate,
                        quality_pass_rate = EXCLUDED.quality_pass_rate,
                        price_variance = EXCLUDED.price_variance,
                        score = EXCLUDED.score, grade = EXCLUDED.grade
                    """, sid, p, otd, otif, qualityPass, priceVar, finalScore, grade);
        }
        auditLogService.logStrict("SUPPLIER_EVAL_REFRESH", "sc.supplier_eval", p,
                "按实际 PO/GRN 刷新供应商评价，周期 " + p + "，窗口 " + start + " ~ " + end);
        return jdbcTemplate.queryForList("""
                SELECT e.*, s.name AS supplier_name
                FROM sc.supplier_eval e JOIN public.md_supplier s ON s.id = e.supplier_id
                WHERE e.period_month = ? ORDER BY e.score DESC, e.supplier_id
                """, p);
    }

    private void accumulate(Map<String, BigDecimal[]> map, String key, BigDecimal value) {
        BigDecimal[] box = map.computeIfAbsent(key, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        box[0] = box[0].add(value);
        box[1] = box[1].add(BigDecimal.ONE);
    }

    private BigDecimal priceVariance(Map<String, BigDecimal[]> supplierCost, Map<String, BigDecimal[]> globalCost) {
        if (supplierCost == null || supplierCost.isEmpty()) return BigDecimal.ZERO;
        BigDecimal sum = BigDecimal.ZERO;
        int n = 0;
        for (Map.Entry<String, BigDecimal[]> e : supplierCost.entrySet()) {
            BigDecimal[] g = globalCost.get(e.getKey());
            if (g == null || g[1].signum() == 0) continue;
            BigDecimal gAvg = g[0].divide(g[1], 4, RoundingMode.HALF_UP);
            BigDecimal sAvg = e.getValue()[0].divide(e.getValue()[1], 4, RoundingMode.HALF_UP);
            if (gAvg.signum() == 0) continue;
            sum = sum.add(sAvg.subtract(gAvg).abs().multiply(BigDecimal.valueOf(100))
                    .divide(gAvg, 4, RoundingMode.HALF_UP));
            n++;
        }
        return n == 0 ? BigDecimal.ZERO : sum.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
    }

    // ==================== 通用校验/辅助 ====================

    private Map<String, Object> requireSupplier(long supplierId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, code, name, status FROM public.md_supplier WHERE id = ?
                """, supplierId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "供应商不存在: " + supplierId);
        }
        Map<String, Object> supplier = rows.get(0);
        if (!"ACTIVE".equalsIgnoreCase(str(supplier.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "供应商状态非 ACTIVE，禁止采购/收货: " + supplier.get("name"));
        }
        return supplier;
    }

    /**
     * 供应商资质校验：无资质/过期阻断；特批需原因并留痕（返回快照标识）。
     */
    private String validateSupplierQualification(long supplierId, boolean specialApproval, String specialReason) {
        if (specialApproval && (specialReason == null || specialReason.isBlank())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "特批必须填写原因");
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, license_type, license_no, expiry_date, status
                FROM sc.supplier_qualification WHERE supplier_id = ? ORDER BY expiry_date
                """, supplierId);
        String violation = null;
        if (rows.isEmpty()) {
            violation = "供应商缺少首营资质";
        } else {
            for (Map<String, Object> row : rows) {
                LocalDate expiry = rowDate(row.get("expiry_date"));
                if (expiry == null || expiry.isBefore(LocalDate.now())) {
                    violation = "供应商资质过期/缺少有效期: " + row.get("license_type")
                            + " " + row.get("license_no") + "（有效期 " + row.get("expiry_date") + "）";
                    break;
                }
            }
        }
        if (violation != null) {
            if (specialApproval) {
                return "SPECIAL";
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, violation);
        }
        return "VALID";
    }

    private boolean warehouseExists(long id) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.md_warehouse WHERE id = ?", Integer.class, id);
        return count != null && count > 0;
    }

    private String productZone(long productId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT storage_condition FROM sales.product WHERE id = ?
                """, productId);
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

    private List<Map<String, Object>> extractItems(Map<String, Object> body) {
        Object obj = body == null ? null : body.get("items");
        if (obj == null && body != null) obj = body.get("lines");
        return toMapList(obj);
    }

    private List<Map<String, Object>> extractLines(Map<String, Object> body) {
        Object obj = body == null ? null : body.get("lines");
        if (obj == null && body != null) obj = body.get("items");
        return toMapList(obj);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> toMapList(Object obj) {
        List<Map<String, Object>> list = new ArrayList<>();
        if (obj instanceof List<?> raw) {
            for (Object o : raw) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        item.put(String.valueOf(e.getKey()), e.getValue());
                    }
                    list.add(item);
                }
            }
        }
        return list;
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
                    return new BigDecimal(String.valueOf(value).trim()).longValue();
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

    private boolean bodyBoolean(Map<String, Object> body, String... keys) {
        if (body == null) return false;
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null) {
                if (value instanceof Boolean b) return b;
                String s = String.valueOf(value).trim();
                if ("true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s)) return true;
            }
        }
        return false;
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
