package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 退货财务红冲最小闭环（读取 sc.return_order.finance_status/refund_amount）：
 * 幂等状态机（credit_note.return_order_id 唯一）→ 红字贷项 fin.credit_note；
 * 冲减收入/应收（PnlService/FinanceService 计入）；按发票/订单销售代表写 perf.bonus_clawback_ledger 追回台账；
 * 回写 return_order.finance_status/finance_reference/finance_processed_at 并审计。
 */
@Service
@RequiredArgsConstructor
public class FinanceReturnService {

    private static final Set<String> FINANCE_STATUSES = Set.of("REVERSED", "RECOVERED", "WRITTEN_OFF");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public List<Map<String, Object>> creditNotes() {
        return jdbcTemplate.queryForList("""
                SELECT c.*, i.invoice_no, r.return_no
                FROM fin.credit_note c
                LEFT JOIN public.fin_invoice i ON i.id = c.invoice_id
                LEFT JOIN sc.return_order r ON r.id = c.return_order_id
                ORDER BY c.id DESC
                """);
    }

    @Transactional
    public Map<String, Object> reverseReturn(long returnId, Map<String, Object> body) {
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM sc.return_order WHERE id = ? FOR UPDATE", returnId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "退货单不存在: " + returnId);
        }
        Map<String, Object> ret = rows.get(0);
        // 幂等：同一退货单已有贷项记录直接返回
        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT * FROM fin.credit_note WHERE return_order_id = ?", returnId);
        if (!existing.isEmpty()) {
            BigDecimal amount = bodyDecimal(body, "refundAmount", "refund_amount", "amount");
            String state = bodyString(body, "financeStatus", "finance_status");
            String date = bodyString(body, "creditDate", "credit_date");
            if ((amount != null && amount.compareTo(dec(existing.get(0).get("amount"))) != 0)
                    || (state != null && !state.equalsIgnoreCase(String.valueOf(ret.get("finance_status"))))
                    || (date != null && !date.equals(String.valueOf(existing.get(0).get("credit_date"))))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "该退货已有不同的贷项记录，请核对原凭证");
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("returnOrderId", returnId);
            result.put("returnNo", ret.get("return_no"));
            result.put("creditNoteId", existing.get(0).get("id"));
            result.put("creditNoteNo", existing.get(0).get("credit_note_no"));
            result.put("amount", dec(existing.get(0).get("amount")));
            result.put("creditDate", existing.get(0).get("credit_date"));
            result.put("status", existing.get(0).get("status"));
            result.put("idempotent", true);
            return result;
        }
        String returnStatus = ret.get("status") == null ? "" : String.valueOf(ret.get("status")).toUpperCase();
        if (!Set.of("RESTOCKED", "DESTROYED").contains(returnStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅处置完毕且未结案的退货可以红冲，当前状态 " + returnStatus);
        }
        String financeStatus = bodyString(body, "financeStatus", "finance_status");
        financeStatus = financeStatus == null || financeStatus.isBlank() ? "REVERSED" : financeStatus.toUpperCase();
        if (!FINANCE_STATUSES.contains(financeStatus)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "财务处理状态仅支持 REVERSED/RECOVERED/WRITTEN_OFF");
        }
        LocalDate creditDate;
        try {
            String d = bodyString(body, "creditDate", "credit_date");
            creditDate = d == null || d.isBlank() ? LocalDate.now() : LocalDate.parse(d);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "红冲日期格式必须为 YYYY-MM-DD");
        }
        String reason = bodyString(body, "reason", "note");
        if (reason == null || reason.isBlank()) {
            reason = "退货单 " + ret.get("return_no") + " 财务红冲/追回";
        }
        if (reason.length() > 300) reason = reason.substring(0, 300);

        Map<String, Object> link = loadReturnLink(ret);
        Long invoiceId = link == null || link.get("invoice_id") == null ? null
                : ((Number) link.get("invoice_id")).longValue();
        Long deliveryId = link == null || link.get("delivery_id") == null ? null
                : ((Number) link.get("delivery_id")).longValue();
        Long customerId = link == null || link.get("customer_id") == null ? null
                : ((Number) link.get("customer_id")).longValue();
        Long repId = null;
        if (link != null) {
            if (link.get("rep_id") != null) repId = ((Number) link.get("rep_id")).longValue();
            else if (link.get("order_rep_id") != null) repId = ((Number) link.get("order_rep_id")).longValue();
        }
        if (invoiceId == null || customerId == null || deliveryId == null || link.get("sales_order_id") == null
                || !"COMPLETED".equals(link.get("order_status")) || !"DELIVERED".equals(link.get("delivery_status"))
                || !"AR".equals(link.get("invoice_type")) || "CANCELLED".equals(link.get("invoice_status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先核实已交付订单、原应收发票与客户的对应关系");
        }
        LocalDate issued = toLocalDate(link.get("invoice_issue_date"));
        if (creditDate.isAfter(LocalDate.now()) || (issued != null && creditDate.isBefore(issued))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "红冲日期须在开票日至今天之间");
        }
        BigDecimal invoiceAmount = dec(link.get("invoice_amount"));
        BigDecimal orderQty = dec(link.get("order_qty"));
        BigDecimal returnQty = dec(ret.get("quantity"));
        if (invoiceAmount.signum() <= 0 || orderQty.signum() <= 0 || returnQty.signum() <= 0
                || returnQty.compareTo(orderQty) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "发票金额或退货数量异常，请核对原单");
        }
        BigDecimal previouslyIssued = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount),0) FROM fin.credit_note WHERE invoice_id = ? AND status = 'ISSUED'
                """, BigDecimal.class, invoiceId));
        BigDecimal refund = invoiceAmount.multiply(returnQty).divide(orderQty, 2, RoundingMode.HALF_UP);
        BigDecimal requested = bodyDecimal(body, "refundAmount", "refund_amount", "amount");
        if (refund.signum() <= 0 || previouslyIssued.add(refund).compareTo(invoiceAmount) > 0
                || (requested != null && requested.compareTo(refund) != 0)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "红冲金额应与退货数量对应，累计金额不可超过原发票");
        }

        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.credit_note_no_seq')", Long.class);
        String creditNoteNo = "CN-" + YearMonth.from(creditDate).toString().replace("-", "") + "-"
                + String.format("%06d", seq == null ? 0 : seq);
        Long creditNoteId = jdbcTemplate.queryForObject("""
                INSERT INTO fin.credit_note
                (credit_note_no, return_order_id, invoice_id, delivery_id, customer_id, amount, credit_date,
                 status, reason, created_by, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'ISSUED', ?, ?, ?, now(), now())
                RETURNING id
                """, Long.class, creditNoteNo, returnId, invoiceId, deliveryId, customerId, refund,
                creditDate, reason, actor.name(), actor.userId());
        String beforeFinance = ret.get("finance_status") == null ? "PENDING" : String.valueOf(ret.get("finance_status"));
        int updated = jdbcTemplate.update("""
                UPDATE sc.return_order
                SET finance_status = ?, refund_amount = ?, finance_reference = ?, finance_processed_at = now(),
                    status = 'CLOSED', completed_at = COALESCE(completed_at, now()), updated_at = now()
                WHERE id = ?
                """, financeStatus, refund, creditNoteNo, returnId);
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "退货单状态已变化，请刷新后重试");
        }

        // 仅在所有件数均已开具有效贷项后将订单置为已退货，部分退回仍可继续按批次处理。
        jdbcTemplate.update("""
                UPDATE sales.sales_order o SET status = 'REFUNDED', updated_at = now()
                WHERE o.id = ? AND o.status = 'COMPLETED' AND o.quantity = (
                    SELECT SUM(r.quantity) FROM sc.return_order r
                    JOIN sc.outbound_delivery d ON d.id = r.original_delivery_id
                    JOIN fin.credit_note c ON c.return_order_id = r.id AND c.status = 'ISSUED'
                    WHERE d.sales_order_id = o.id AND r.status = 'CLOSED')
                """, link.get("sales_order_id"));

        // 退款金额只作复核基准，业务批准具体金额后才进入 PENDING。引用发票/订单销售代表，按 source_type+source_id 幂等（WRITTEN_OFF 不追回）
        int clawbackInserted = 0;
        LocalDate originPeriod = null;
        if (repId != null && !"WRITTEN_OFF".equals(financeStatus)) {
            LocalDate invoiceIssue = link == null ? null : toLocalDate(link.get("invoice_issue_date"));
            LocalDate originDate = invoiceIssue != null ? invoiceIssue : creditDate;
            originPeriod = LocalDate.of(originDate.getYear(), originDate.getMonth(), 1);
            String clawbackReason = "退货红冲追回：" + ret.get("return_no") + "，退款 " + refund
                    + (invoiceId != null ? "，关联发票 ID " + invoiceId : "");
            if (clawbackReason.length() > 300) clawbackReason = clawbackReason.substring(0, 300);
            clawbackInserted = jdbcTemplate.update("""
                    INSERT INTO perf.bonus_clawback_ledger
                    (rep_id, origin_period, clawback_amount, reason, status, source_type, source_id, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'REVIEW', 'RETURN_ORDER', ?, now(), now())
                    ON CONFLICT (source_type, source_id) WHERE source_type IS NOT NULL DO NOTHING
                    """, repId, originPeriod, refund, clawbackReason, returnId);
        }
        FinanceAudit.strict(auditLogService, "RETURN_FINANCE_REVERSAL", "sc.return_order", returnId,
                FinanceAudit.stageDetail(actor,
                        "financeStatus=" + beforeFinance + ",refundAmount=" + ret.get("refund_amount"),
                        "financeStatus=" + financeStatus + ",refundAmount=" + refund
                                + ",creditNoteNo=" + creditNoteNo + ",invoiceId=" + invoiceId
                                + ",repId=" + repId + ",clawbackInserted=" + clawbackInserted,
                        "REVERSE", reason));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("returnOrderId", returnId);
        result.put("returnNo", ret.get("return_no"));
        result.put("creditNoteId", creditNoteId);
        result.put("creditNoteNo", creditNoteNo);
        result.put("invoiceId", invoiceId);
        result.put("deliveryId", deliveryId);
        result.put("repId", repId);
        result.put("amount", refund);
        result.put("creditDate", creditDate);
        result.put("financeStatus", financeStatus);
        result.put("clawbackInserted", clawbackInserted);
        result.put("idempotent", false);
        return result;
    }

    private Map<String, Object> loadReturnLink(Map<String, Object> ret) {
        Object deliveryObj = ret.get("original_delivery_id");
        if (deliveryObj == null) return null;
        long deliveryId = ((Number) deliveryObj).longValue();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT d.id AS delivery_id, d.sales_order_id, d.invoice_id AS delivery_invoice_id,
                       i.id AS invoice_id, i.rep_id, i.customer_id, i.amount AS invoice_amount,
                       i.issue_date AS invoice_issue_date, i.invoice_type, i.status AS invoice_status,
                       o.rep_id AS order_rep_id, o.quantity AS order_qty, o.status AS order_status,
                       d.status AS delivery_status
                FROM sc.outbound_delivery d
                JOIN sales.sales_order o ON o.id = d.sales_order_id
                JOIN public.fin_invoice i ON i.id = d.invoice_id AND i.customer_id = o.customer_id
                   AND i.sales_order_id = o.id AND i.outbound_delivery_id = d.id
                WHERE d.id = ? AND o.product_id = ?
                  AND EXISTS (SELECT 1 FROM sc.outbound_delivery_batch b WHERE b.delivery_id = d.id
                              AND b.batch_no = ? AND (b.id = ? OR ?::bigint IS NULL)
                              AND b.quantity >= ?)
                FOR UPDATE OF o, i
                """, deliveryId, ret.get("product_id"), ret.get("batch_no"), ret.get("outbound_batch_id"),
                ret.get("outbound_batch_id"), ret.get("quantity"));
        return rows.isEmpty() ? null : rows.get(0);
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
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "金额格式不正确");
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
