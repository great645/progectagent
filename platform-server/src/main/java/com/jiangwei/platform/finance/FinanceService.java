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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 财务中心：营收、成本、费用、毛利、应收回款、预算执行、利润中心。
 * 月度损益统一走 PnlService；fin.payment_plan 停止新写入（D2 历史只读）。
 */
@Service
@RequiredArgsConstructor
public class FinanceService {

    private final JdbcTemplate jdbcTemplate;
    private final PnlService pnlService;
    private final AuditLogService auditLogService;
    private final FinanceOverviewService financeOverviewService;

    public Map<String, Object> overview(String month) {
        String requested = month;
        String m = resolveMonth(month);
        boolean fallback = (requested == null || requested.isBlank()) && !m.equals(PeriodSupport.currentMonth());
        Map<String, Object> pnl = pnlService.monthly(m);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("demoFallback", fallback);
        Map<String, Object> invoice = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) AS revenue,
                       COALESCE(SUM(cost_amount), 0) AS cost,
                       COALESCE(SUM(paid_amount), 0) AS collected,
                       COALESCE(SUM(amount - paid_amount), 0) AS receivable,
                       COUNT(*) AS invoice_count
                FROM public.fin_invoice
                WHERE to_char(issue_date, 'YYYY-MM') = ?
                """, m);
        BigDecimal rev = dec(pnl.get("revenue"));
        BigDecimal netProfit = dec(pnl.get("netProfit"));
        BigDecimal creditNoteTotal = dec(pnl.get("creditNoteTotal"));
        BigDecimal ar = dec(invoice.get("receivable")).subtract(creditNoteTotal).max(BigDecimal.ZERO);
        BigDecimal overdue = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount - paid_amount), 0) FROM public.fin_invoice
                WHERE due_date < CURRENT_DATE AND amount > paid_amount
                """, BigDecimal.class));

        result.put("revenue", rev);
        result.put("cost", dec(pnl.get("cogs")));
        result.put("grossProfit", dec(pnl.get("grossProfit")));
        result.put("grossMargin", dec(pnl.get("grossMargin")));
        result.put("expenseTotal", dec(pnl.get("expenseTotal")));
        result.put("salaryCost", dec(pnl.get("salaryCost")));
        result.put("bonusCost", dec(pnl.get("bonusCost")));
        result.put("rndCost", dec(pnl.get("rndCost")));
        result.put("incomeTax", dec(pnl.get("incomeTax")));
        result.put("otherExpense", dec(pnl.get("otherExpense")));
        result.put("approvedExpenseTotal", dec(pnl.get("approvedExpenseTotal")));
        result.put("pendingExpenseTotal", dec(pnl.get("pendingExpenseTotal")));
        result.put("pendingExpenseCount", pnl.get("pendingExpenseCount"));
        result.put("creditNoteTotal", creditNoteTotal);
        result.put("creditNotes", jdbcTemplate.queryForList("""
                SELECT c.id, c.credit_note_no, c.return_order_id, c.invoice_id, c.amount, c.credit_date, c.status,
                       c.reason, i.invoice_no
                FROM fin.credit_note c LEFT JOIN public.fin_invoice i ON i.id = c.invoice_id
                WHERE to_char(c.credit_date, 'YYYY-MM') = ?
                ORDER BY c.id DESC
                """, m));
        result.put("profitBeforeTax", dec(pnl.get("profitBeforeTax")));
        result.put("netProfit", netProfit);
        result.put("netProfitWithRnd", dec(pnl.get("netProfitWithRnd")));
        result.put("netProfitWithoutRnd", dec(pnl.get("netProfitWithoutRnd")));
        result.put("netMargin", pct(netProfit, rev));
        result.put("collected", invoice.get("collected"));
        result.put("receivable", ar);
        result.put("overdue", overdue);
        result.put("collectionRate", pct(dec(invoice.get("collected")), rev));
        result.put("invoiceCount", invoice.get("invoice_count"));

        BudgetMatch budget = budgetMatch(m);
        result.put("budgetAmount", budget.budgetAmount());
        result.put("budgetActual", budget.budgetActual());
        result.put("budgetExecution", budget.budgetAmount().signum() == 0 ? null : budget.executionRate());
        result.put("budgetExecutions", budget.rows());
        result.put("budgetUnmatchedExpense", budget.unmatched());

        long invoiceTotal = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM public.fin_invoice", Long.class);
        long batchLinked = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice WHERE outbound_delivery_id IS NOT NULL
                """, Long.class);
        result.put("batchLinkedCount", batchLinked);
        result.put("invoiceTotal", invoiceTotal);
        result.put("batchCoverage", pct(BigDecimal.valueOf(batchLinked), BigDecimal.valueOf(invoiceTotal)));
        result.put("trend", trend());
        result.put("aging", aging());
        result.put("byRegion", byRegion(m));
        result.put("byProduct", byProduct(m));
        result.put("invoices", invoices(m));
        result.put("monthReview", monthReview(m));
        result.put("expenseList", expenses(m));
        result.put("pendingExpenseList", expensesByStatuses(m, "PENDING", "PENDING_FINANCE", "DRAFT"));
        result.put("budgets", budgets(m));
        result.put("payrollAdjustments", jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month, a.adjustment_type,
                       a.direction,
                       CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END AS signed_amount,
                       a.amount, a.reason, a.status, e.name AS employee_name
                FROM fin.payroll_adjustment a LEFT JOIN org.employee e ON e.id = a.employee_id
                WHERE to_char(a.period_month, 'YYYY-MM') = ?
                ORDER BY a.id DESC LIMIT 20
                """, m));
        // 历史只读：fin.payment_plan 不再由任何服务新写
        result.put("paymentPlans", jdbcTemplate.queryForList("""
                SELECT id, plan_no, plan_month, total_amount, status, 'LEGACY_READONLY' AS ledger_flag
                FROM fin.payment_plan
                WHERE to_char(plan_month, 'YYYY-MM') = ?
                ORDER BY id DESC LIMIT 20
                """, m));
        result.put("apPayables", jdbcTemplate.queryForList("""
                SELECT a.id, a.payable_no, a.supplier_id, a.amount, a.paid_amount, a.due_date, a.status,
                       s.name AS supplier_name
                FROM fin.ap_payable a LEFT JOIN public.md_supplier s ON s.id = a.supplier_id
                ORDER BY a.due_date LIMIT 20
                """));

        // 财务总览 v2：责任中心、应收/应付、工资调整与支付批次、ToB 销售绩效汇总。
        // 仅新增字段，不改动以上既有字段与损益/预算口径。
        FinanceOverviewService.CenterReport centerReport = financeOverviewService.centerReport(m);
        result.put("byResponsibilityCenter", centerReport.byResponsibilityCenter());
        result.put("profitCenterSummary", centerReport.profitCenterSummary());
        result.put("costCenterSummary", centerReport.costCenterSummary());
        result.put("responsibilityCenterUnassigned", centerReport.unassigned());
        result.put("responsibilityCenterNotes", centerReport.notes());
        result.put("arSummary", financeOverviewService.arSummary(m));
        result.put("apSummary", financeOverviewService.apSummary());
        result.put("payrollSummary", financeOverviewService.payrollSummary(m));
        result.put("tobPerformance", financeOverviewService.tobPerformance(m));
        return result;
    }

    /** 财务口径 ToB 销售绩效只读汇总（由 FinanceController 在财务角色校验后调用）。 */
    public Map<String, Object> tobPerformance(String month) {
        String m = resolveMonth(month);
        return financeOverviewService.tobPerformance(m);
    }

    public List<Map<String,Object>> monthReview(String m) {
        return jdbcTemplate.queryForList("""
                SELECT 'LINK' AS kind,i.invoice_no AS document_no,d.delivery_no AS related_no,
                       i.amount AS amount,NULL::numeric AS compared
                FROM public.fin_invoice i LEFT JOIN sc.outbound_delivery d ON d.id=i.outbound_delivery_id
                WHERE to_char(i.issue_date,'YYYY-MM')=? AND (i.sales_order_id IS NOT NULL OR i.outbound_delivery_id IS NOT NULL)
                    AND (d.id IS NULL OR d.invoice_id IS DISTINCT FROM i.id OR d.sales_order_id IS DISTINCT FROM i.sales_order_id)
                UNION ALL
                SELECT 'COST',i.invoice_no,d.delivery_no,i.cost_amount,sum(b.quantity*b.unit_cost)
                FROM public.fin_invoice i JOIN sc.outbound_delivery d ON d.id=i.outbound_delivery_id AND d.invoice_id=i.id
                LEFT JOIN sc.outbound_delivery_batch b ON b.delivery_id=d.id
                WHERE to_char(i.issue_date,'YYYY-MM')=?
                GROUP BY i.id,d.id HAVING i.cost_amount IS NULL OR count(b.id)=0
                    OR abs(i.cost_amount-sum(b.quantity*b.unit_cost))>0.01
                UNION ALL
                SELECT 'RECEIPT',i.invoice_no,NULL,i.paid_amount,sum(p.amount)
                FROM public.fin_invoice i LEFT JOIN public.fin_payment p ON p.invoice_id=i.id
                WHERE to_char(i.issue_date,'YYYY-MM')=? OR EXISTS
                    (SELECT 1 FROM public.fin_payment x WHERE x.invoice_id=i.id AND to_char(x.payment_date,'YYYY-MM')=?)
                GROUP BY i.id HAVING i.paid_amount IS DISTINCT FROM coalesce(sum(p.amount),0)
                UNION ALL
                SELECT 'CREDIT',c.credit_note_no,r.return_no,c.amount,r.refund_amount
                FROM fin.credit_note c LEFT JOIN sc.return_order r ON r.id=c.return_order_id
                LEFT JOIN sc.outbound_delivery d ON d.id=r.original_delivery_id
                LEFT JOIN public.fin_invoice i ON i.id=c.invoice_id
                WHERE to_char(c.credit_date,'YYYY-MM')=? AND c.status='ISSUED'
                    AND (c.amount IS DISTINCT FROM r.refund_amount OR d.id IS NULL OR i.id IS NULL
                      OR c.delivery_id IS DISTINCT FROM d.id OR d.invoice_id IS DISTINCT FROM i.id
                      OR i.outbound_delivery_id IS DISTINCT FROM d.id OR i.customer_id IS DISTINCT FROM c.customer_id)
                UNION ALL
                SELECT 'PAYABLE',a.payable_no,a.invoice_no,a.paid_amount,coalesce(sum(p.amount),0)
                FROM fin.ap_payable a LEFT JOIN fin.ap_payment p ON p.payable_id=a.id
                WHERE EXISTS (SELECT 1 FROM fin.ap_payment x WHERE x.payable_id=a.id AND to_char(x.payment_date,'YYYY-MM')=?)
                GROUP BY a.id HAVING a.paid_amount IS DISTINCT FROM coalesce(sum(p.amount),0)
                ORDER BY kind,document_no
                """, m,m,m,m,m,m);
    }

    public String resolveMonth(String month) {
        if (month != null && !month.isBlank()) return PeriodSupport.requireMonth(month);
        String current = PeriodSupport.currentMonth();
        if (monthHasInvoices(current)) return current;
        String demo = PeriodSupport.DEMO_MONTH;
        if (!current.equals(demo) && monthHasInvoices(demo)) return demo;
        return current;
    }

    private boolean monthHasInvoices(String month) {
        Long c = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY-MM') = ?
                """, Long.class, month);
        return c != null && c > 0;
    }

    private record BudgetMatch(BigDecimal budgetAmount, BigDecimal budgetActual, BigDecimal executionRate,
                               List<Map<String, Object>> rows, Map<String, BigDecimal> unmatched) {
    }

    /** 预算执行按 部门+科目 匹配；仅 APPROVED 费用；无预算不计算执行率（返回 null/不出现 0%）。 */
    private BudgetMatch budgetMatch(String month) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT b.department_code, b.category, b.budget_amount,
                       COALESCE((SELECT SUM(e.amount) FROM public.fin_expense e
                                 WHERE e.status = 'APPROVED'
                                   AND to_char(e.expense_date, 'YYYY-MM') = ?
                                   AND e.department_code = b.department_code
                                   AND e.category = b.category), 0) AS actual_amount
                FROM public.fin_budget b
                WHERE to_char(b.period_month, 'YYYY-MM') = ?
                ORDER BY b.department_code, b.category
                """, month, month);
        BigDecimal budgetTotal = BigDecimal.ZERO;
        BigDecimal actualTotal = BigDecimal.ZERO;
        List<Map<String, Object>> executions = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            BigDecimal budget = dec(r.get("budget_amount"));
            BigDecimal actual = dec(r.get("actual_amount"));
            budgetTotal = budgetTotal.add(budget);
            actualTotal = actualTotal.add(actual);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("departmentCode", r.get("department_code"));
            row.put("category", r.get("category"));
            row.put("budgetAmount", budget);
            row.put("actualAmount", actual);
            row.put("executionRate", budget.signum() == 0 ? null : pct(actual, budget));
            row.put("overBudget", budget.signum() > 0 && actual.compareTo(budget) > 0);
            executions.add(row);
        }
        // 无预算科目的 APPROVED 费用单独列示，不混入预算执行率
        List<Map<String, Object>> unmatchedRows = jdbcTemplate.queryForList("""
                SELECT e.department_code, e.category, SUM(e.amount) AS amount
                FROM public.fin_expense e
                WHERE e.status = 'APPROVED' AND to_char(e.expense_date, 'YYYY-MM') = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM public.fin_budget b
                      WHERE b.department_code = e.department_code AND b.category = e.category
                        AND to_char(b.period_month, 'YYYY-MM') = ?
                  )
                GROUP BY e.department_code, e.category ORDER BY e.department_code, e.category
                """, month, month);
        Map<String, BigDecimal> unmatched = new LinkedHashMap<>();
        for (Map<String, Object> u : unmatchedRows) {
            unmatched.put(u.get("department_code") + "/" + u.get("category"), dec(u.get("amount")));
        }
        BigDecimal rate = budgetTotal.signum() == 0 ? null : pct(actualTotal, budgetTotal);
        return new BudgetMatch(budgetTotal, actualTotal, rate, executions, unmatched);
    }

    private List<Map<String, Object>> trend() {
        return jdbcTemplate.queryForList("""
                SELECT to_char(issue_date, 'YYYY-MM') AS month,
                       SUM(amount) AS revenue,
                       SUM(cost_amount) AS cost,
                       SUM(paid_amount) AS collected
                FROM public.fin_invoice
                GROUP BY to_char(issue_date, 'YYYY-MM')
                ORDER BY month
                """);
    }

    private List<Map<String, Object>> aging() {
        return jdbcTemplate.queryForList("""
                SELECT bucket, COUNT(*) AS cnt, SUM(amount - paid_amount) AS amount
                FROM (
                    SELECT CASE
                        WHEN due_date >= CURRENT_DATE THEN '未到期'
                        WHEN CURRENT_DATE - due_date <= 30 THEN '1-30天'
                        WHEN CURRENT_DATE - due_date <= 60 THEN '31-60天'
                        WHEN CURRENT_DATE - due_date <= 90 THEN '61-90天'
                        ELSE '90天以上' END AS bucket,
                        amount, paid_amount
                    FROM public.fin_invoice WHERE amount > paid_amount
                ) x GROUP BY bucket
                ORDER BY CASE bucket WHEN '未到期' THEN 1 WHEN '1-30天' THEN 2 WHEN '31-60天' THEN 3
                    WHEN '61-90天' THEN 4 ELSE 5 END
                """);
    }

    private List<Map<String, Object>> byRegion(String m) {
        return jdbcTemplate.queryForList("""
                SELECT COALESCE(r.name, '未分配') AS region_name,
                       SUM(i.amount) AS revenue,
                       SUM(i.cost_amount) AS cost,
                       SUM(i.amount - i.cost_amount) AS gross_profit,
                       SUM(i.amount - i.paid_amount) AS receivable
                FROM public.fin_invoice i
                LEFT JOIN sales.sales_region r ON r.id = i.region_id
                WHERE to_char(i.issue_date, 'YYYY-MM') = ?
                GROUP BY r.name ORDER BY revenue DESC
                """, m);
    }

    private List<Map<String, Object>> byProduct(String m) {
        return jdbcTemplate.queryForList("""
                SELECT p.name AS product_name, SUM(i.amount) AS revenue,
                       SUM(i.amount - i.cost_amount) AS gross_profit
                FROM public.fin_invoice i JOIN sales.product p ON p.id = i.drug_id
                WHERE to_char(i.issue_date, 'YYYY-MM') = ?
                GROUP BY p.name ORDER BY revenue DESC LIMIT 10
                """, m);
    }

    private List<Map<String, Object>> invoices(String m) {
        return jdbcTemplate.queryForList("""
                SELECT i.id, i.invoice_no, i.customer_id, i.drug_id, i.amount, i.tax_amount,
                       i.cost_amount, i.issue_date, i.due_date, i.paid_amount, i.status,
                       i.region_id, i.rep_id, i.sales_order_id, i.outbound_delivery_id, i.cost_basis,
                       COALESCE(NULLIF(btrim(o.customer_name),''), '原单名称缺失') AS customer_name, p.name AS product_name,
                       (i.amount - i.paid_amount) AS open_amount
                FROM public.fin_invoice i
                LEFT JOIN sales.sales_order o ON o.id = i.sales_order_id AND o.customer_id = i.customer_id
                LEFT JOIN sales.product p ON p.id = i.drug_id
                WHERE to_char(i.issue_date, 'YYYY-MM') = ?
                ORDER BY i.issue_date DESC, i.id DESC
                """, m);
    }

    private List<Map<String, Object>> expenses(String m) {
        return jdbcTemplate.queryForList("""
                SELECT id, expense_no, department_code, category, amount, expense_date, status, submitted_by,
                       approved_by, approved_at, source_type, source_id
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY-MM') = ?
                ORDER BY expense_date DESC, id DESC
                """, m);
    }

    private List<Map<String, Object>> expensesByStatuses(String m, String... statuses) {
        StringBuilder placeholders = new StringBuilder();
        List<Object> args = new ArrayList<>();
        args.add(m);
        for (String s : statuses) {
            if (placeholders.length() > 0) placeholders.append(",");
            placeholders.append("?");
            args.add(s);
        }
        return jdbcTemplate.queryForList("""
                SELECT id, expense_no, department_code, category, amount, expense_date, status, submitted_by
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY-MM') = ? AND status IN (""" + placeholders + """
                )
                ORDER BY expense_date DESC, id DESC
                """, args.toArray());
    }

    private List<Map<String, Object>> budgets(String m) {
        return jdbcTemplate.queryForList("""
                SELECT id, department_code, period_month, category, budget_amount
                FROM public.fin_budget WHERE to_char(period_month, 'YYYY-MM') = ?
                ORDER BY category
                """, m);
    }

    /**
     * 兼容 ApprovalService 旧调用：不再写 fin.payment_plan，也不再允许跳过财务节点。
     * 通过对账后只允许把已完成审批流程的调整单落为 APPROVED；单步 REST 入口已 410 下线。
     */
    @Transactional
    public Map<String, Object> approvePayroll(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM fin.payroll_adjustment WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工资调整单不存在");
        }
        Map<String, Object> row = rows.get(0);
        String beforeStatus = String.valueOf(row.get("status"));
        if ("APPROVED".equals(beforeStatus)) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            result.put("adjustmentNo", row.get("adjustment_no"));
            result.put("amount", row.get("amount"));
            result.put("status", "APPROVED");
            result.put("planNo", null);
            return result;
        }
        // 兼容 ApprovalService 的 PAYROLL_ADJ 两级 biz_approval 回调：
        // 1) 调整单已在工资工作流走完财务节点（PENDING_MANAGEMENT）时，管理节点可直接落 APPROVED；
        // 2) 调整单仍为 PENDING_FINANCE/PENDING 时，仅当对应 biz_approval 已 APPROVED 且至少两步均通过才允许落 APPROVED，
        //    否则 409，明确禁止 legacy 单步绕过管理节点。
        boolean managementStage = "PENDING_MANAGEMENT".equals(beforeStatus);
        if (!managementStage) {
            if (!("PENDING_FINANCE".equals(beforeStatus) || "PENDING".equals(beforeStatus))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "工资调整当前状态 " + beforeStatus
                                + " 不允许审批（请使用 /payroll/adjustments/{id}/finance-approve 与 management-approve）");
            }
            Long approvedTwoStep = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM public.biz_approval b
                    WHERE b.biz_type = 'PAYROLL_ADJ' AND b.biz_id = ? AND b.status = 'APPROVED'
                      AND b.total_steps >= 2
                      AND (SELECT COUNT(*) FROM public.biz_approval_step s
                           WHERE s.approval_id = b.id AND s.status = 'APPROVED') >= 2
                    """, Long.class, id);
            if (approvedTwoStep == null || approvedTwoStep == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "工资调整尚未完成财务+管理层两级审批，禁止 legacy 回调单步通过；"
                                + "请使用 /payroll/adjustments/{id}/finance-approve 与 management-approve");
            }
        }
        int updated = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'APPROVED',
                    finance_approved_by = COALESCE(finance_approved_by, ?),
                    finance_approved_at = COALESCE(finance_approved_at, now()),
                    management_approved_by = COALESCE(management_approved_by, ?),
                    management_approved_user_id = COALESCE(management_approved_user_id, ?),
                    management_approved_at = COALESCE(management_approved_at, now()),
                    updated_at = now()
                WHERE id = ? AND status = ?
                """, actor.name(), actor.name(), actor.userId(), id, beforeStatus);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工资调整状态已变化，请刷新后重试");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_COMPAT_APPROVE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=APPROVED, paymentPlanWritten=false", "APPROVED", "legacy compatibility path"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("adjustmentNo", row.get("adjustment_no"));
        result.put("amount", row.get("amount"));
        result.put("status", "APPROVED");
        result.put("planNo", null);
        return result;
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }

    private BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }
}
