package com.jiangwei.platform.acceptance;

import com.jiangwei.platform.masterdata.TerminalTwoInvoiceService;
import com.jiangwei.platform.supplychain.SupplyChainService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.jiangwei.platform.finance.PeriodSupport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局验收：把跨模块关键断言做成可执行的检查项，避免“页面有数据但链路对不上”。
 */
@Service
@RequiredArgsConstructor
public class AcceptanceService {

    private final JdbcTemplate jdbcTemplate;
    private final TerminalTwoInvoiceService terminalTwoInvoiceService;
    private final SupplyChainService supplyChainService;

    private final com.jiangwei.platform.audit.AuditLogService audit;

    @org.springframework.transaction.annotation.Transactional
    public Map<String,Object> recheck(String month) {
        var result = overview("",month);
        String receipt = "CHECK-" + java.util.UUID.randomUUID();
        var details = new LinkedHashMap<>(result);
        details.remove("previous");
        details.remove("receipts");
        audit.logStrict("ACCEPTANCE_RECHECK","acceptance",receipt,details);
        result.put("receipt",receipt);
        return result;
    }

    public Map<String, Object> overview(String receipt, String requestedMonth) {
        String month = requestedMonth.isBlank() ? PeriodSupport.currentMonth() : PeriodSupport.requireMonth(requestedMonth);
        List<Map<String, Object>> checks = new ArrayList<>();
        checks.add(checkFinanceBatchCoverage());
        checks.add(checkBatchCostMismatch());
        checks.add(checkFinanceReconcile(month));
        checks.add(checkOutboundQuantity());
        checks.add(checkInventoryNonNegative());
        checks.add(checkPerformanceVsFinance(month));
        checks.add(checkTwoInvoiceEvidence());
        checks.add(checkSupplierQualification());
        checks.add(checkOrgAndMasterData());

        String overall = "PASS";
        if (checks.stream().anyMatch(c -> "FAIL".equals(c.get("status")))) overall = "FAIL";
        else if (checks.stream().anyMatch(c -> "WARN".equals(c.get("status")))) overall = "WARN";

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month",month);
        result.put("overall", overall);
        result.put("serviceContract", "operations-1");
        result.put("schemaVersion", jdbcTemplate.queryForObject("""
                SELECT MAX(version::integer) FROM public.flyway_schema_history
                WHERE success AND version ~ '^[0-9]+$'
                """, Integer.class));
        result.put("checks", checks);
        result.put("receipts", jdbcTemplate.queryForList("""
                SELECT resource_id,username,created_at FROM audit.operation_log
                WHERE operation='ACCEPTANCE_RECHECK' AND resource='acceptance'
                  AND detail->>'month'=?
                ORDER BY created_at DESC,id DESC LIMIT 30
                """, month));
        result.put("previous", jdbcTemplate.queryForList("""
                WITH latest AS (
                    SELECT resource_id,username,created_at,detail FROM audit.operation_log
                    WHERE operation='ACCEPTANCE_RECHECK' AND resource='acceptance'
                      AND detail->>'month'=? AND (?='' OR resource_id=?)
                    ORDER BY created_at DESC,id DESC LIMIT 1
                )
                SELECT resource_id,username,created_at,c->>'key' AS key,c->>'status' AS status,c->>'value' AS value
                FROM latest CROSS JOIN LATERAL jsonb_array_elements(detail->'checks') c
                """, month,receipt,receipt));
        result.put("summary", Map.of(
                "total", checks.size(),
                "pass", checks.stream().filter(c -> "PASS".equals(c.get("status"))).count(),
                "warn", checks.stream().filter(c -> "WARN".equals(c.get("status"))).count(),
                "fail", checks.stream().filter(c -> "FAIL".equals(c.get("status"))).count()
        ));
        return result;
    }

    private Map<String, Object> checkFinanceBatchCoverage() {
        Long totalInvoices = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM public.fin_invoice", Long.class);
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
        long td = totalDeliveries == null ? 0 : totalDeliveries;
        long ld = linkedDeliveries == null ? 0 : linkedDeliveries;
        long bi = batchInvoices == null ? 0 : batchInvoices;
        long lb = linkedBatchInvoices == null ? 0 : linkedBatchInvoices;
        long ti = totalInvoices == null ? 0 : totalInvoices;
        boolean pass = td > 0 && ld == td && bi > 0 && lb == bi;
        String status = pass ? "PASS" : ((ld > 0 || lb > 0) ? "WARN" : "FAIL");
        return check("FIN_BATCH_COVERAGE", "财务发票批次成本覆盖",
                status, "出库单 " + ld + "/" + td + "，批次发票 " + lb + "/" + bi + "（总发票 " + ti + "）",
                "出库单与发票双向关联（outbound_delivery.invoice_id ↔ fin_invoice.outbound_delivery_id）。"
                        + "批次发票口径为关联销售订单/出库单的发票；历史无出库单的普通销售发票不计入批次覆盖，"
                        + "如出现未关联批次发票/出库单，可调用 POST /api/v1/finance/batch-links/sync 回写。");
    }

    private Map<String, Object> checkBatchCostMismatch() {
        Long bad = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice i
                WHERE i.outbound_delivery_id IS NOT NULL
                  AND ABS(i.cost_amount - COALESCE((
                      SELECT SUM(b.quantity * b.unit_cost)
                      FROM sc.outbound_delivery_batch b WHERE b.delivery_id = i.outbound_delivery_id
                  ), 0)) > 0.01
                """, Long.class);
        return check("FIN_BATCH_COST_MATCH", "财务成本与出库批次一致",
                bad == null || bad == 0 ? "PASS" : "FAIL",
                String.valueOf(bad), "已关联发票的成本应等于对应出库批次数量×批次成本。");
    }

    private Map<String, Object> checkFinanceReconcile(String month) {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount),0) revenue,
                       COALESCE(SUM(cost_amount),0) cost
                FROM public.fin_invoice WHERE to_char(issue_date,'YYYY-MM')=?
                """,month);
        BigDecimal revenue = dec(row.get("revenue"));
        BigDecimal cost = dec(row.get("cost"));
        BigDecimal gross = revenue.subtract(cost);
        // 跨表勾稽：发票已收金额应等于回款流水合计，且状态与金额不得矛盾
        Long ledgerMismatch = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice i
                WHERE i.paid_amount <> COALESCE((
                    SELECT SUM(p.amount) FROM public.fin_payment p WHERE p.invoice_id = i.id
                ), 0)
                """, Long.class);
        Long statusMismatch = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice
                WHERE paid_amount > amount
                   OR (status = 'PAID' AND paid_amount < amount)
                   OR (status = 'PARTIAL' AND (paid_amount <= 0 OR paid_amount >= amount))
                   OR (status IN ('ISSUED','OVERDUE') AND paid_amount >= amount)
                """, Long.class);
        long ledgerBad = ledgerMismatch == null ? 0 : ledgerMismatch;
        long statusBad = statusMismatch == null ? 0 : statusMismatch;
        boolean ok = ledgerBad == 0 && statusBad == 0;
        return check("FIN_RECONCILE", "财务毛利勾稽",
                ok ? "PASS" : "FAIL",
                "收入 " + revenue + " - 成本 " + cost + " = 毛利 " + gross
                        + "；回款账实不一致 " + ledgerBad + " 条；状态金额矛盾 " + statusBad + " 条",
                "发票营收-成本=毛利；同时勾稽 fin_invoice.paid_amount 与 fin_payment 回款流水，"
                        + "并校验发票状态与已收金额一致。存在差异时验收失败。");
    }

    private Map<String, Object> checkOutboundQuantity() {
        Long bad = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sc.outbound_delivery d
                JOIN sales.sales_order o ON o.id = d.sales_order_id
                WHERE (SELECT COALESCE(SUM(b.quantity),0) FROM sc.outbound_delivery_batch b WHERE b.delivery_id = d.id)
                      <> o.quantity
                """, Long.class);
        return check("SC_OUTBOUND_QTY", "出库单数量 = 销售订单数量",
                bad == null || bad == 0 ? "PASS" : "FAIL",
                String.valueOf(bad), "每张出库单的批次分配数量应等于销售订单数量。");
    }

    private Map<String, Object> checkInventoryNonNegative() {
        Long bad = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.sc_inventory WHERE quantity < 0", Long.class);
        return check("SC_STOCK_NON_NEGATIVE", "库存数量非负",
                bad == null || bad == 0 ? "PASS" : "FAIL",
                String.valueOf(bad), "FEFO 扣减后不允许出现负库存。");
    }

    private Map<String, Object> checkPerformanceVsFinance(String month) {
        BigDecimal finance = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount),0) FROM public.fin_invoice
                WHERE to_char(issue_date,'YYYY-MM')=?
                """, BigDecimal.class, month));
        BigDecimal target = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(target_revenue),0) FROM perf.sales_target_plan
                WHERE to_char(period_month,'YYYY-MM')=?
                """, BigDecimal.class, month));
        Long targetRows = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM perf.sales_target_plan
                WHERE to_char(period_month,'YYYY-MM')=?
                """, Long.class, month);
        Long orphanInvoices = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice i
                WHERE to_char(i.issue_date,'YYYY-MM')=?
                  AND NOT EXISTS (
                      SELECT 1 FROM perf.sales_target_plan t
                      WHERE to_char(t.period_month,'YYYY-MM')=?
                        AND t.rep_id = i.rep_id
                  )
                """, Long.class, month, month);
        BigDecimal covered = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(i.amount),0) FROM public.fin_invoice i
                WHERE to_char(i.issue_date,'YYYY-MM')=?
                  AND EXISTS (
                      SELECT 1 FROM perf.sales_target_plan t
                      WHERE to_char(t.period_month,'YYYY-MM')=?
                        AND t.rep_id = i.rep_id
                  )
                """, BigDecimal.class, month, month));
        long rows = targetRows == null ? 0 : targetRows;
        long orphans = orphanInvoices == null ? 0 : orphanInvoices;
        boolean ok = target.compareTo(BigDecimal.ZERO) > 0
                && rows > 0
                && finance.compareTo(BigDecimal.ZERO) > 0
                && orphans == 0
                && finance.subtract(covered).abs().compareTo(BigDecimal.valueOf(0.01)) <= 0;
        return check("PERF_FINANCE_ALIGN", "销售绩效目标与财务口径",
                ok ? "PASS" : "FAIL",
                "财务收入 " + finance + " / 目标 " + target + " / 目标行数 " + rows
                        + " / 未被目标覆盖的发票 " + orphans + " / 目标覆盖收入 " + covered,
                "绩效使用财务开票收入作为销售额口径；不仅要求目标>0，还要求财务收入>0、"
                        + "当月每张发票的销售代表都能在目标计划中匹配，且目标覆盖收入等于当月财务收入。");
    }

    private Map<String, Object> checkTwoInvoiceEvidence() {
        List<Map<String, Object>> list = terminalTwoInvoiceService.list();
        long exceeded = list.stream().filter(x -> "EXCEEDED".equals(x.get("verdict"))).count();
        long gap = list.stream().filter(x -> "DATA_GAP".equals(x.get("verdict"))).count();
        long compliant = list.stream().filter(x -> "COMPLIANT".equals(x.get("verdict"))).count();
        String status = exceeded > 0 ? "FAIL" : (gap == 0 ? "PASS" : "WARN");
        return check("TW_EVIDENCE", "两票制发票链证据",
                status, "超限(EXCEEDED) " + exceeded + " / 证据缺口(DATA_GAP) " + gap
                        + " / 合规 " + compliant,
                "缺发票证据应转人工，不允许自动判三票；EXCEEDED 必须有政策依据并阻断为 FAIL。");
    }

    private Map<String, Object> checkSupplierQualification() {
        Long expired = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc.supplier_qualification WHERE expiry_date < CURRENT_DATE", Long.class);
        return check("SC_QUALIFICATION", "供应商首营资质效期",
                expired == null || expired == 0 ? "PASS" : "WARN",
                String.valueOf(expired), "过期资质应阻断采购/收货；演示数据保留过期样例用于验证阻断。");
    }

    private Map<String, Object> checkOrgAndMasterData() {
        Long employees = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM org.employee", Long.class);
        Long companies = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM org.company", Long.class);
        boolean ok = employees != null && employees > 0 && companies != null && companies > 0;
        return check("ORG_BASE", "组织与员工基础数据",
                ok ? "PASS" : "FAIL", "公司 " + companies + " / 员工 " + employees,
                "财务成本中心、销售归属和供应链责任都需要组织和员工数据。");
    }

    private Map<String, Object> check(String key, String label, String status, String value, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("status", status);
        m.put("value", value);
        m.put("detail", detail);
        return m;
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
