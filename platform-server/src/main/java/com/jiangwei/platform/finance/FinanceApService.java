package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 供应链-财务 AP 最小闭环：
 * GRN 放行 → 按 GRN 行/PO 行生成应付（fin.ap_payable，幂等键 grn_line_id）；
 * 采购发票三单匹配（PO 行数量、GRN 已验收数量、发票数量/金额）；
 * 匹配不一致标记 MISMATCH 并阻断付款，人工确认走 override；
 * 付款核销写 fin.ap_payment 并更新应付已付/状态。
 */
@Service
@RequiredArgsConstructor
public class FinanceApService {

    private static final BigDecimal QTY_TOLERANCE = new BigDecimal("0.0001");
    private static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.01");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public List<Map<String, Object>> listPayables(String status, String matchStatus) {
        StringBuilder sql = new StringBuilder("""
                SELECT a.*, s.name AS supplier_name, po.po_no, r.receipt_no
                FROM fin.ap_payable a
                LEFT JOIN public.md_supplier s ON s.id = a.supplier_id
                LEFT JOIN public.sc_purchase_order po ON po.id = a.purchase_order_id
                LEFT JOIN sc.inbound_receipt r ON r.id = a.grn_id
                WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            sql.append(" AND a.status = ? ");
            args.add(status.trim().toUpperCase());
        }
        if (matchStatus != null && !matchStatus.isBlank()) {
            sql.append(" AND COALESCE(a.match_status, 'PENDING_INVOICE') = ? ");
            args.add(matchStatus.trim().toUpperCase());
        }
        sql.append(" ORDER BY a.due_date NULLS LAST, a.id DESC");
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public Map<String, Object> payableDetail(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT a.*, s.name AS supplier_name, po.po_no, r.receipt_no
                FROM fin.ap_payable a
                LEFT JOIN public.md_supplier s ON s.id = a.supplier_id
                LEFT JOIN public.sc_purchase_order po ON po.id = a.purchase_order_id
                LEFT JOIN sc.inbound_receipt r ON r.id = a.grn_id
                WHERE a.id = ?
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "应付单不存在: " + id);
        }
        Map<String, Object> result = new LinkedHashMap<>(rows.get(0));
        result.put("payments", jdbcTemplate.queryForList(
                "SELECT * FROM fin.ap_payment WHERE payable_id = ? ORDER BY id", id));
        return result;
    }

    /** 按已放行 GRN 行生成应付；同一 GRN 行幂等。 */
    @Transactional
    public Map<String, Object> createPayablesForGrn(long grnId) {
        List<Map<String, Object>> grnRows = jdbcTemplate.queryForList("""
                SELECT * FROM sc.inbound_receipt WHERE id = ? FOR UPDATE
                """, grnId);
        if (grnRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "入库验收单不存在: " + grnId);
        }
        Map<String, Object> grn = grnRows.get(0);
        String status = grn.get("status") == null ? "" : String.valueOf(grn.get("status")).toUpperCase();
        String quality = grn.get("quality_status") == null ? "" : String.valueOf(grn.get("quality_status")).toUpperCase();
        if ("REJECTED".equals(status) || "REJECTED".equals(quality)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "GRN 已驳回，不能生成应付");
        }
        if (!"RELEASED".equals(status) && !"RELEASED".equals(quality)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "GRN 尚未放行，不能生成应付");
        }
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT rl.id AS grn_line_id, rl.po_line_id, rl.material_id, rl.drug_id,
                       COALESCE(rl.accepted_qty, rl.quantity, 0) AS qty,
                       COALESCE(rl.unit_cost, pol.unit_cost, 0) AS unit_cost,
                       COALESCE(pol.po_id, r.purchase_order_id) AS po_id,
                       r.supplier_id, r.receipt_no,
                       COALESCE(po.expected_date, COALESCE(r.released_at, r.created_at, now())::date + 30) AS due_date
                FROM sc.inbound_receipt_line rl
                JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
                LEFT JOIN sc.purchase_order_line pol ON pol.id = rl.po_line_id
                LEFT JOIN public.sc_purchase_order po ON po.id = COALESCE(pol.po_id, r.purchase_order_id)
                WHERE rl.receipt_id = ?
                  AND COALESCE(rl.quality_status, 'RELEASED') = 'RELEASED'
                  AND COALESCE(rl.accepted_qty, rl.quantity, 0) > 0
                ORDER BY rl.id
                """, grnId);
        int created = 0;
        int skippedExisting = 0;
        int skippedZero = 0;
        BigDecimal total = BigDecimal.ZERO;
        List<Long> ids = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            long grnLineId = ((Number) line.get("grn_line_id")).longValue();
            List<Long> existing = jdbcTemplate.queryForList(
                    "SELECT id FROM fin.ap_payable WHERE grn_line_id = ?", Long.class, grnLineId);
            if (!existing.isEmpty()) {
                skippedExisting++;
                continue;
            }
            BigDecimal qty = dec(line.get("qty"));
            BigDecimal amount = qty.multiply(dec(line.get("unit_cost"))).setScale(2, RoundingMode.HALF_UP);
            if (amount.signum() <= 0) {
                skippedZero++;
                continue;
            }
            LocalDate dueDate = toLocalDate(line.get("due_date"));
            if (dueDate == null) dueDate = LocalDate.now().plusDays(30);
            Long poId = line.get("po_id") == null ? null : ((Number) line.get("po_id")).longValue();
            Long poLineId = line.get("po_line_id") == null ? null : ((Number) line.get("po_line_id")).longValue();
            Long supplierId = line.get("supplier_id") == null ? null : ((Number) line.get("supplier_id")).longValue();
            try {
                Long id = jdbcTemplate.queryForObject("""
                        INSERT INTO fin.ap_payable
                        (payable_no, supplier_id, purchase_order_id, grn_id, grn_line_id, po_line_id, invoice_no,
                         grn_qty, amount, paid_amount, due_date, status, match_status, created_by, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, 0, ?, 'OPEN', 'PENDING_INVOICE', ?, now(), now())
                        RETURNING id
                        """, Long.class, "AP-GRN-" + grnLineId, supplierId, poId, grnId, grnLineId, poLineId,
                        qty, amount, dueDate, actor.name());
                created++;
                total = total.add(amount);
                if (id != null) ids.add(id);
            } catch (DuplicateKeyException e) {
                skippedExisting++;
            }
        }
        FinanceAudit.strict(auditLogService, "AP_GRN_CREATE", "sc.inbound_receipt", grnId,
                FinanceAudit.stageDetail(actor, "none",
                        "grn=" + grn.get("receipt_no") + ",created=" + created + ",skippedExisting=" + skippedExisting
                                + ",skippedZero=" + skippedZero + ",total=" + total + ",payableIds=" + ids,
                        "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("grnId", grnId);
        result.put("created", created);
        result.put("skippedExisting", skippedExisting);
        result.put("skippedZero", skippedZero);
        result.put("totalAmount", total);
        result.put("payableIds", ids);
        return result;
    }

    /** 回补入口：grnId 为空时同步所有已放行 GRN。 */
    @Transactional
    public Map<String, Object> syncFromReleasedGrns(Long grnId) {
        if (grnId != null) {
            Map<String, Object> one = createPayablesForGrn(grnId);
            Map<String, Object> result = new LinkedHashMap<>(one);
            result.put("grnCount", 1);
            return result;
        }
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT id FROM sc.inbound_receipt
                WHERE COALESCE(status, '') = 'RELEASED' OR COALESCE(quality_status, '') = 'RELEASED'
                ORDER BY id
                """, Long.class);
        int created = 0;
        int skippedExisting = 0;
        int skippedZero = 0;
        int grnCount = 0;
        BigDecimal total = BigDecimal.ZERO;
        List<Long> payableIds = new ArrayList<>();
        for (Long id : ids) {
            grnCount++;
            Map<String, Object> one = createPayablesForGrn(id);
            created += ((Number) one.get("created")).intValue();
            skippedExisting += ((Number) one.get("skippedExisting")).intValue();
            skippedZero += ((Number) one.get("skippedZero")).intValue();
            total = total.add(dec(one.get("totalAmount")));
            Object pids = one.get("payableIds");
            if (pids instanceof List<?> list) {
                for (Object o : list) payableIds.add(((Number) o).longValue());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("grnCount", grnCount);
        result.put("created", created);
        result.put("skippedExisting", skippedExisting);
        result.put("skippedZero", skippedZero);
        result.put("totalAmount", total);
        result.put("payableIds", payableIds);
        return result;
    }

    /** PO 行 / GRN / 采购发票 三单匹配；不一致标记 MISMATCH 并阻断付款。 */
    @Transactional
    public Map<String, Object> matchPayable(long id, Map<String, Object> body) {
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT a.*, rl.accepted_qty AS rl_accepted_qty, rl.quantity AS rl_quantity,
                       pol.quantity AS po_qty, pol.unit_cost AS po_unit_cost
                FROM fin.ap_payable a
                LEFT JOIN sc.inbound_receipt_line rl ON rl.id = a.grn_line_id
                LEFT JOIN sc.purchase_order_line pol ON pol.id = a.po_line_id
                WHERE a.id = ?
                FOR UPDATE OF a
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "应付单不存在: " + id);
        }
        Map<String, Object> row = rows.get(0);
        if (dec(row.get("paid_amount")).signum() > 0 || "PAID".equalsIgnoreCase(String.valueOf(row.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "应付已付款，不能重新匹配");
        }
        String invoiceNo = bodyString(body, "invoiceNo", "invoice_no", "supplierInvoiceNo");
        if (invoiceNo == null || invoiceNo.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "采购发票号不能为空");
        }
        BigDecimal invoiceAmount = bodyDecimal(body, "invoiceAmount", "invoice_amount", "amount");
        if (invoiceAmount == null || invoiceAmount.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "发票金额必须大于 0");
        }
        BigDecimal invoiceQty = bodyDecimal(body, "invoiceQty", "invoice_qty", "qty");
        LocalDate invoiceDate;
        try {
            String d = bodyString(body, "invoiceDate", "invoice_date");
            invoiceDate = d == null || d.isBlank() ? LocalDate.now() : LocalDate.parse(d);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "发票日期格式必须为 YYYY-MM-DD");
        }
        BigDecimal grnQty = row.get("grn_qty") != null ? dec(row.get("grn_qty"))
                : (row.get("rl_accepted_qty") != null ? dec(row.get("rl_accepted_qty"))
                : (row.get("rl_quantity") != null ? dec(row.get("rl_quantity")) : null));
        BigDecimal poQty = row.get("po_qty") == null ? null : dec(row.get("po_qty"));
        BigDecimal grnAmount = dec(row.get("amount"));

        boolean poOk = !(poQty != null && grnQty != null && grnQty.compareTo(poQty) > 0);
        boolean qtyMissing = grnQty != null && invoiceQty == null;
        BigDecimal diffQty = (grnQty != null && invoiceQty != null)
                ? invoiceQty.subtract(grnQty).setScale(4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal diffAmount = invoiceAmount.subtract(grnAmount).setScale(2, RoundingMode.HALF_UP);
        boolean qtyOk = grnQty == null || (invoiceQty != null && diffQty.abs().compareTo(QTY_TOLERANCE) <= 0);
        boolean amountOk = diffAmount.abs().compareTo(AMOUNT_TOLERANCE) <= 0;
        boolean matched = poOk && qtyOk && amountOk && !qtyMissing;
        String matchStatus = matched ? "MATCHED" : "MISMATCH";
        StringBuilder note = new StringBuilder();
        if (!poOk) note.append("GRN数量超过PO数量；");
        if (qtyMissing) note.append("缺少发票数量；");
        if (!qtyOk && !qtyMissing) note.append("数量差异=").append(diffQty).append("；");
        if (!amountOk) note.append("金额差异=").append(diffAmount).append("；");
        if (note.length() == 0) note.append("PO/GRN/发票数量金额一致");
        String matchNote = note.length() > 300 ? note.substring(0, 300) : note.toString();

        String before = "status=" + row.get("match_status") + ",invoiceNo=" + row.get("invoice_no");
        jdbcTemplate.update("""
                UPDATE fin.ap_payable
                SET invoice_no = ?, invoice_amount = ?, invoice_qty = ?, invoice_date = ?,
                    match_status = ?, match_diff_qty = ?, match_diff_amount = ?, match_note = ?, updated_at = now()
                WHERE id = ?
                """, invoiceNo, invoiceAmount.setScale(2, RoundingMode.HALF_UP), invoiceQty, invoiceDate,
                matchStatus, diffQty, diffAmount, matchNote, id);
        FinanceAudit.strict(auditLogService, "AP_THREE_WAY_MATCH", "fin.ap_payable", id,
                FinanceAudit.stageDetail(actor, before,
                        "invoiceNo=" + invoiceNo + ",invoiceAmount=" + invoiceAmount + ",invoiceQty=" + invoiceQty
                                + ",grnQty=" + grnQty + ",poQty=" + poQty + ",matchStatus=" + matchStatus
                                + ",diffQty=" + diffQty + ",diffAmount=" + diffAmount,
                        matchStatus, matchNote));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("invoiceNo", invoiceNo);
        result.put("matchStatus", matchStatus);
        result.put("poQty", poQty);
        result.put("grnQty", grnQty);
        result.put("invoiceQty", invoiceQty);
        result.put("grnAmount", grnAmount);
        result.put("invoiceAmount", invoiceAmount);
        result.put("diffQty", diffQty);
        result.put("diffAmount", diffAmount);
        result.put("matchNote", matchNote);
        return result;
    }

    /** 人工确认差异（仅财务/管理员在控制器层校验）；保留原始差异与确认人。 */
    @Transactional
    public Map<String, Object> overrideMatch(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM fin.ap_payable WHERE id = ? FOR UPDATE", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "应付单不存在: " + id);
        }
        Map<String, Object> row = rows.get(0);
        String before = "matchStatus=" + row.get("match_status");
        if (!"MISMATCH".equalsIgnoreCase(String.valueOf(row.get("match_status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅三单匹配存在差异的应付单可人工确认，当前: " + row.get("match_status"));
        }
        if (reason == null || reason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "人工确认原因不能为空");
        }
        String note = "人工确认差异：" + reason.trim();
        if (note.length() > 300) note = note.substring(0, 300);
        jdbcTemplate.update("""
                UPDATE fin.ap_payable
                SET match_status = 'MATCHED_OVERRIDE', match_note = ?, match_approved_by = ?,
                    match_approved_at = now(), updated_at = now()
                WHERE id = ? AND match_status = 'MISMATCH'
                """, note, actor.name(), id);
        FinanceAudit.strict(auditLogService, "AP_MATCH_OVERRIDE", "fin.ap_payable", id,
                FinanceAudit.stageDetail(actor, before, "matchStatus=MATCHED_OVERRIDE", "OVERRIDE", reason));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("matchStatus", "MATCHED_OVERRIDE");
        result.put("approvedBy", actor.name());
        return result;
    }

    /** 付款核销：仅匹配一致（或已人工确认）的应付可付款；写付款流水并更新已付/状态。 */
    @Transactional
    public Map<String, Object> settlePayable(long id, Map<String, Object> body) {
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM fin.ap_payable WHERE id = ? FOR UPDATE", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "应付单不存在: " + id);
        }
        Map<String, Object> row = rows.get(0);
        String status = String.valueOf(row.get("status"));
        String matchStatus = String.valueOf(row.get("match_status"));
        BigDecimal totalAmount = dec(row.get("amount"));
        BigDecimal paidAmount = dec(row.get("paid_amount"));
        if (!Set.of("MATCHED", "MATCHED_OVERRIDE").contains(matchStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "三单未匹配一致，禁止付款，当前 matchStatus=" + matchStatus);
        }
        BigDecimal amount = bodyDecimal(body, "amount", "payAmount", "pay_amount");
        if (amount == null || amount.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "付款金额必须大于 0");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "核销金额最多保留两位小数");
        }
        amount = amount.setScale(2, RoundingMode.UNNECESSARY);
        LocalDate paymentDate;
        try {
            String d = bodyString(body, "paymentDate", "payment_date");
            paymentDate = d == null || d.isBlank() ? LocalDate.now() : LocalDate.parse(d);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "付款日期格式必须为 YYYY-MM-DD");
        }
        String method = bodyString(body, "method", "paymentMethod");
        if (method == null || method.isBlank()) method = "BANK";
        String reference = PayrollReview.receipt(bodyString(body, "reference", "paymentReference", "payment_reference"));
        if (!Set.of("BANK", "CASH", "TRANSFER", "CHECK").contains(method.toUpperCase(java.util.Locale.ROOT))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "付款方式不受支持");
        }
        if (paymentDate.isAfter(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "不能登记未来的付款回执");
        }
        var recorded = jdbcTemplate.queryForList("""
                SELECT payment_no, amount, payment_date, method FROM fin.ap_payment
                WHERE payable_id = ? AND lower(btrim(reference)) = lower(?)
                """, id, reference);
        if (!recorded.isEmpty()) {
            var previous = recorded.get(0);
            if (recorded.size() != 1 || amount.compareTo(dec(previous.get("amount"))) != 0
                    || !paymentDate.toString().equals(String.valueOf(previous.get("payment_date")))
                    || !method.equalsIgnoreCase(String.valueOf(previous.get("method")))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "回执已登记且内容不同，请打开核销记录核对");
            }
            return Map.of("id", id, "paymentNo", previous.get("payment_no"), "status", status,
                    "amount", amount, "paidAmount", paidAmount, "matchStatus", matchStatus, "replayed", true);
        }
        if (!Set.of("OPEN", "PARTIAL").contains(status) || paidAmount.compareTo(totalAmount) >= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该应付单已结清或不可核销");
        }
        if (paidAmount.add(amount).compareTo(totalAmount) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "付款金额超过应付未付金额");
        }
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.ap_payment_no_seq')", Long.class);
        String paymentNo = "APPAY-" + YearMonth.from(paymentDate).toString().replace("-", "") + "-"
                + String.format("%06d", seq == null ? 0 : seq);
        int updated = jdbcTemplate.update("""
                UPDATE fin.ap_payable
                SET paid_amount = paid_amount + ?,
                    status = CASE WHEN paid_amount + ? >= amount THEN 'PAID' ELSE 'PARTIAL' END,
                    paid_at = CASE WHEN paid_amount + ? >= amount THEN now() ELSE paid_at END,
                    updated_at = now()
                WHERE id = ? AND status IN ('OPEN','PARTIAL') AND paid_amount + ? <= amount
                """, amount, amount, amount, id, amount);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "应付状态已变化，请刷新后重试");
        }
        jdbcTemplate.update("""
                INSERT INTO fin.ap_payment
                (payment_no, payable_id, amount, payment_date, method, reference, receipt_key, created_by, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, lower(?), ?, ?, now())
                """, paymentNo, id, amount, paymentDate, method.toUpperCase(java.util.Locale.ROOT), reference, reference,
                actor.name(), actor.userId());
        Map<String, Object> after = jdbcTemplate.queryForMap(
                "SELECT id, status, amount, paid_amount, match_status FROM fin.ap_payable WHERE id = ?", id);
        FinanceAudit.strict(auditLogService, "AP_PAYMENT", "fin.ap_payable", id,
                FinanceAudit.stageDetail(actor,
                        "paidAmount=" + paidAmount + ",status=" + status,
                        "paidAmount=" + after.get("paid_amount") + ",status=" + after.get("status")
                                + ",paymentNo=" + paymentNo + ",amount=" + amount,
                        "PAY", reference));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("paymentNo", paymentNo);
        result.put("amount", amount);
        result.put("paidAmount", after.get("paid_amount"));
        result.put("status", after.get("status"));
        result.put("matchStatus", after.get("match_status"));
        return result;
    }

    private String bodyString(Map<String, Object> body, String... keys) {
        if (body == null) return null;
        for (String k : keys) {
            Object v = body.get(k);
            if (v != null && !String.valueOf(v).isBlank()) return String.valueOf(v).trim();
        }
        return null;
    }

    private BigDecimal bodyDecimal(Map<String, Object> body, String... keys) {
        String s = bodyString(body, keys);
        if (s == null) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "金额/数量格式不正确");
        }
    }

    private LocalDate toLocalDate(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof LocalDate d) return d;
        try {
            return LocalDate.parse(String.valueOf(o).substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
