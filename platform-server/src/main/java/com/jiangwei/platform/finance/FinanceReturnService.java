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
        if (!Set.of("RESTOCKED", "DESTROYED", "CLOSED").contains(returnStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "退货单尚未完成处置/关闭，不能财务红冲，当前: " + returnStatus);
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
        BigDecimal refund = bodyDecimal(body, "refundAmount", "refund_amount", "amount");
        if (refund == null) refund = dec(ret.get("refund_amount"));
        if (refund == null || refund.signum() <= 0) {
            BigDecimal invoiceAmount = link == null ? BigDecimal.ZERO : dec(link.get("invoice_amount"));
            BigDecimal orderQty = link == null ? BigDecimal.ZERO : dec(link.get("order_qty"));
            BigDecimal returnQty = dec(ret.get("quantity"));
            if (invoiceAmount.signum() > 0 && orderQty.signum() > 0 && returnQty.signum() > 0) {
                refund = invoiceAmount.multiply(returnQty)
                        .divide(orderQty, 2, RoundingMode.HALF_UP);
            }
        }
        if (refund == null || refund.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "红冲金额必须大于 0（无法按发票/订单比例推算）");
        }
        refund = refund.setScale(2, RoundingMode.HALF_UP);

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

        // 奖金追回台账：引用发票/订单销售代表，按 source_type+source_id 幂等（WRITTEN_OFF 不追回）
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
                    VALUES (?, ?, ?, ?, 'PENDING', 'RETURN_ORDER', ?, now(), now())
                    ON CONFLICT (source_type, source_id) WHERE source_type IS NOT NULL DO NOTHING
                    """, repId, originPeriod, refund, clawbackReason, returnId);
        }
        FinanceAudit.log(auditLogService, "RETURN_FINANCE_REVERSAL", "sc.return_order", returnId,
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
                       i.issue_date AS invoice_issue_date,
                       o.rep_id AS order_rep_id, o.quantity AS order_qty
                FROM sc.outbound_delivery d
                LEFT JOIN public.fin_invoice i ON i.id = d.invoice_id OR i.outbound_delivery_id = d.id
                LEFT JOIN sales.sales_order o ON o.id = d.sales_order_id
                WHERE d.id = ?
                ORDER BY CASE WHEN i.id = d.invoice_id THEN 0 ELSE 1 END
                LIMIT 1
                """, deliveryId);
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
