package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 出库单 ↔ 财务发票 最小回写路径：
 * 双向维护 outbound_delivery.invoice_id 与 fin_invoice.outbound_delivery_id，
 * 并在关联时用出库批次成本回写发票 cost_amount，供 FIN_BATCH_COVERAGE/FIN_BATCH_COST_MATCH 验收。
 */
@Service
@RequiredArgsConstructor
public class FinanceBatchLinkService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    /** Read-only selector. The link transaction rechecks both records under row locks. */
    public List<Map<String, Object>> options(String kind, String keyword) {
        String q = keyword == null ? "" : keyword.trim();
        return switch (kind) {
            case "delivery" -> jdbcTemplate.queryForList("""
                    SELECT d.id, d.delivery_no AS code, d.sales_order_id, o.order_no,
                           d.invoice_id AS linked_id, d.delivery_date AS business_date
                    FROM sc.outbound_delivery d LEFT JOIN sales.sales_order o ON o.id = d.sales_order_id
                    WHERE d.status <> 'CANCELLED' AND
                       (strpos(lower(d.delivery_no),lower(?))>0 OR strpos(lower(o.order_no),lower(?))>0)
                    ORDER BY (d.delivery_no = ?) DESC, d.id DESC LIMIT 50
                    """, q, q, q);
            case "invoice" -> jdbcTemplate.queryForList("""
                    SELECT i.id, i.invoice_no AS code, i.sales_order_id, o.order_no, i.amount,
                           i.outbound_delivery_id AS linked_id, i.issue_date AS business_date
                    FROM public.fin_invoice i LEFT JOIN sales.sales_order o ON o.id = i.sales_order_id
                    WHERE strpos(lower(i.invoice_no),lower(?))>0 OR strpos(lower(o.order_no),lower(?))>0
                    ORDER BY (i.invoice_no = ?) DESC, i.id DESC LIMIT 50
                    """, q, q, q);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择出库单或发票");
        };
    }

    /** 指定出库单与发票关联；已双向一致时幂等返回。 */
    @Transactional
    public Map<String, Object> link(long deliveryId, long invoiceId) {
        return doLink(deliveryId, invoiceId, true);
    }

    private Map<String, Object> doLink(long deliveryId, long invoiceId, boolean audit) {
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> deliveries = jdbcTemplate.queryForList(
                "SELECT * FROM sc.outbound_delivery WHERE id = ? FOR UPDATE", deliveryId);
        if (deliveries.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "出库单不存在: " + deliveryId);
        }
        Map<String, Object> delivery = deliveries.get(0);
        if ("CANCELLED".equalsIgnoreCase(String.valueOf(delivery.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已取消出库单不能关联发票");
        }
        List<Map<String, Object>> invoices = jdbcTemplate.queryForList(
                "SELECT * FROM public.fin_invoice WHERE id = ? FOR UPDATE", invoiceId);
        if (invoices.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "发票不存在: " + invoiceId);
        }
        Map<String, Object> invoice = invoices.get(0);
        Long existingDeliveryInvoice = delivery.get("invoice_id") == null ? null
                : ((Number) delivery.get("invoice_id")).longValue();
        Long existingInvoiceDelivery = invoice.get("outbound_delivery_id") == null ? null
                : ((Number) invoice.get("outbound_delivery_id")).longValue();
        if (existingDeliveryInvoice != null && existingDeliveryInvoice != invoiceId) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "出库单已关联其他发票");
        }
        if (existingInvoiceDelivery != null && existingInvoiceDelivery != deliveryId) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "发票已关联其他出库单");
        }
        Long deliveryOrderId = delivery.get("sales_order_id") == null ? null
                : ((Number) delivery.get("sales_order_id")).longValue();
        Long invoiceOrderId = invoice.get("sales_order_id") == null ? null
                : ((Number) invoice.get("sales_order_id")).longValue();
        if (deliveryOrderId != null && invoiceOrderId != null && !deliveryOrderId.equals(invoiceOrderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "出库单与发票的销售订单不一致");
        }
        if (existingDeliveryInvoice != null && existingInvoiceDelivery != null
                && existingDeliveryInvoice == invoiceId && existingInvoiceDelivery == deliveryId) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("deliveryId", deliveryId);
            result.put("invoiceId", invoiceId);
            result.put("invoiceNo", invoice.get("invoice_no"));
            result.put("linked", true);
            result.put("existing", true);
            return result;
        }
        Long orderId = invoiceOrderId != null ? invoiceOrderId : deliveryOrderId;
        BigDecimal batchCost = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(quantity * unit_cost), 0) FROM sc.outbound_delivery_batch WHERE delivery_id = ?
                """, BigDecimal.class, deliveryId));
        jdbcTemplate.update("""
                UPDATE sc.outbound_delivery SET invoice_id = ? WHERE id = ?
                """, invoiceId, deliveryId);
        jdbcTemplate.update("""
                UPDATE public.fin_invoice
                SET outbound_delivery_id = ?, sales_order_id = COALESCE(sales_order_id, ?), cost_amount = ?,
                    cost_basis = COALESCE(NULLIF(cost_basis, ''), 'OUTBOUND_BATCH')
                WHERE id = ?
                """, deliveryId, orderId, batchCost, invoiceId);
        if (audit) {
            FinanceAudit.strict(auditLogService, "FIN_BATCH_LINK", "sc.outbound_delivery", deliveryId,
                    FinanceAudit.stageDetail(actor,
                            "invoiceId=" + existingDeliveryInvoice + ",invoiceDeliveryId=" + existingInvoiceDelivery,
                            "invoiceId=" + invoiceId + ",invoiceNo=" + invoice.get("invoice_no")
                                    + ",deliveryId=" + deliveryId + ",costAmount=" + batchCost,
                            "LINK", null));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deliveryId", deliveryId);
        result.put("invoiceId", invoiceId);
        result.put("invoiceNo", invoice.get("invoice_no"));
        result.put("costAmount", batchCost);
        result.put("linked", true);
        result.put("existing", false);
        return result;
    }

    /** 全量回补：出库单/批次发票双向关联（幂等，可重复调用）。 */
    @Transactional
    public Map<String, Object> sync() {
        CurrentActor.Actor actor = CurrentActor.current();
        // 1) 先按 Invoice.outbound_delivery_id 反向补齐 delivery.invoice_id
        int reverseLinked = jdbcTemplate.update("""
                UPDATE sc.outbound_delivery d
                SET invoice_id = i.id
                FROM public.fin_invoice i
                WHERE i.outbound_delivery_id = d.id
                  AND d.invoice_id IS NULL
                  AND d.status <> 'CANCELLED'
                """);
        // 2) 再按同销售订单自动匹配未关联发票
        List<Long> unlinkedDeliveries = jdbcTemplate.queryForList("""
                SELECT d.id FROM sc.outbound_delivery d
                WHERE d.invoice_id IS NULL AND d.status <> 'CANCELLED' AND d.sales_order_id IS NOT NULL
                ORDER BY d.id
                """, Long.class);
        int autoLinked = 0;
        int skipped = 0;
        for (Long deliveryId : unlinkedDeliveries) {
            List<Map<String, Object>> dRows = jdbcTemplate.queryForList(
                    "SELECT sales_order_id FROM sc.outbound_delivery WHERE id = ?", deliveryId);
            if (dRows.isEmpty()) continue;
            Long orderId = dRows.get(0).get("sales_order_id") == null ? null
                    : ((Number) dRows.get(0).get("sales_order_id")).longValue();
            if (orderId == null) continue;
            List<Long> invoiceIds = jdbcTemplate.queryForList("""
                    SELECT i.id FROM public.fin_invoice i
                    WHERE i.sales_order_id = ?
                      AND (i.outbound_delivery_id IS NULL OR i.outbound_delivery_id = ?)
                      AND NOT EXISTS (
                          SELECT 1 FROM sc.outbound_delivery d2
                          WHERE d2.invoice_id = i.id AND d2.id <> ?
                      )
                    ORDER BY i.id LIMIT 1
                    """, Long.class, orderId, deliveryId, deliveryId);
            if (invoiceIds.isEmpty()) {
                skipped++;
                continue;
            }
            try {
                doLink(deliveryId, invoiceIds.get(0), true);
                autoLinked++;
            } catch (ResponseStatusException e) {
                skipped++;
            }
        }
        Map<String, Object> coverage = coverage();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reverseLinked", reverseLinked);
        result.put("autoLinked", autoLinked);
        result.put("skipped", skipped);
        result.put("coverage", coverage);
        FinanceAudit.strict(auditLogService, "FIN_BATCH_LINK_SYNC", "sc.outbound_delivery", null,
                FinanceAudit.stageDetail(actor, "reverseLinked=" + reverseLinked,
                        "autoLinked=" + autoLinked + ",skipped=" + skipped + ",coverage=" + coverage,
                        "SYNC", null));
        return result;
    }

    public Map<String, Object> coverage() {
        Long totalDeliveries = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sc.outbound_delivery WHERE status <> 'CANCELLED'
                """, Long.class);
        Long linkedDeliveries = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sc.outbound_delivery d
                JOIN public.fin_invoice i ON i.id = d.invoice_id AND i.outbound_delivery_id = d.id
                WHERE d.status <> 'CANCELLED'
                """, Long.class);
        Long batchInvoices = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice
                WHERE outbound_delivery_id IS NOT NULL OR sales_order_id IS NOT NULL
                """, Long.class);
        Long linkedBatchInvoices = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice i
                JOIN sc.outbound_delivery d ON d.id = i.outbound_delivery_id AND d.invoice_id = i.id
                WHERE i.outbound_delivery_id IS NOT NULL OR i.sales_order_id IS NOT NULL
                """, Long.class);
        Long totalInvoices = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.fin_invoice", Long.class);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalDeliveries", totalDeliveries == null ? 0 : totalDeliveries);
        result.put("linkedDeliveries", linkedDeliveries == null ? 0 : linkedDeliveries);
        result.put("batchInvoices", batchInvoices == null ? 0 : batchInvoices);
        result.put("linkedBatchInvoices", linkedBatchInvoices == null ? 0 : linkedBatchInvoices);
        result.put("totalInvoices", totalInvoices == null ? 0 : totalInvoices);
        boolean pass = totalDeliveries != null && totalDeliveries > 0
                && linkedDeliveries != null && linkedDeliveries.longValue() == totalDeliveries.longValue()
                && batchInvoices != null && batchInvoices > 0
                && linkedBatchInvoices != null && linkedBatchInvoices.longValue() == batchInvoices.longValue();
        result.put("status", pass ? "PASS" : ((linkedDeliveries != null && linkedDeliveries > 0) ? "WARN" : "FAIL"));
        return result;
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
