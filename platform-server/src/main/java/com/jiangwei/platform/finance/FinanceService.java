package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 财务中心 P0：营收、成本、费用、毛利、应收回款、预算、利润中心、工资调整和支付计划。
 * 不做法定总账/税务/完整算薪；数据来自 fin_invoice / fin_payment / fin_expense / fin_budget。
 */
@Service
@RequiredArgsConstructor
public class FinanceService {

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> overview(String month) {
        String m = month == null || month.isBlank() ? "2026-11" : month;
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> revenue = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) AS revenue,
                       COALESCE(SUM(cost_amount), 0) AS cost,
                       COALESCE(SUM(paid_amount), 0) AS collected,
                       COALESCE(SUM(amount - paid_amount), 0) AS receivable,
                       COUNT(*) AS invoice_count
                FROM public.fin_invoice
                WHERE to_char(issue_date, 'YYYY-MM') = ?
                """, m);
        BigDecimal rev = dec(revenue.get("revenue"));
        BigDecimal cost = dec(revenue.get("cost"));
        BigDecimal grossProfit = rev.subtract(cost);
        BigDecimal expenses = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY-MM') = ? AND status <> 'REJECTED'
                """, BigDecimal.class, m));
        BigDecimal netProfit = grossProfit.subtract(expenses);
        BigDecimal ar = dec(revenue.get("receivable"));
        BigDecimal overdue = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount - paid_amount), 0) FROM public.fin_invoice
                WHERE due_date < CURRENT_DATE AND amount > paid_amount
                """, BigDecimal.class));

        result.put("month", m);
        result.put("revenue", rev);
        result.put("cost", cost);
        result.put("grossProfit", grossProfit);
        result.put("grossMargin", pct(grossProfit, rev));
        result.put("expenseTotal", expenses);
        result.put("netProfit", netProfit);
        result.put("netMargin", pct(netProfit, rev));
        result.put("collected", revenue.get("collected"));
        result.put("receivable", ar);
        result.put("overdue", overdue);
        result.put("collectionRate", pct(dec(revenue.get("collected")), rev));
        result.put("invoiceCount", revenue.get("invoice_count"));
        result.put("budgetAmount", dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(budget_amount), 0) FROM public.fin_budget
                WHERE to_char(period_month, 'YYYY-MM') = ?
                """, BigDecimal.class, m)));
        result.put("budgetExecution", pct(expenses, dec(result.get("budgetAmount"))));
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
        result.put("expenseList", expenses(m));
        result.put("budgets", budgets(m));
        result.put("payrollAdjustments", jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month, a.adjustment_type,
                       a.amount, a.reason, a.status, e.name AS employee_name
                FROM fin.payroll_adjustment a LEFT JOIN org.employee e ON e.id = a.employee_id
                ORDER BY a.id DESC LIMIT 20
                """));
        result.put("paymentPlans", jdbcTemplate.queryForList("""
                SELECT id, plan_no, plan_month, total_amount, status FROM fin.payment_plan
                ORDER BY id DESC LIMIT 20
                """));
        result.put("apPayables", jdbcTemplate.queryForList("""
                SELECT a.id, a.payable_no, a.supplier_id, a.amount, a.paid_amount, a.due_date, a.status,
                       s.name AS supplier_name
                FROM fin.ap_payable a LEFT JOIN public.md_supplier s ON s.id = a.supplier_id
                ORDER BY a.due_date LIMIT 20
                """));
        return result;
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
                       c.name AS customer_name, p.name AS product_name,
                       (i.amount - i.paid_amount) AS open_amount
                FROM public.fin_invoice i
                LEFT JOIN public.md_customer c ON c.id = i.customer_id
                LEFT JOIN sales.product p ON p.id = i.drug_id
                WHERE to_char(i.issue_date, 'YYYY-MM') = ?
                ORDER BY i.issue_date DESC, i.id DESC
                """, m);
    }

    private List<Map<String, Object>> expenses(String m) {
        return jdbcTemplate.queryForList("""
                SELECT id, expense_no, department_code, category, amount, expense_date, status, submitted_by
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY-MM') = ?
                ORDER BY expense_date DESC, id DESC
                """, m);
    }

    private List<Map<String, Object>> budgets(String m) {
        return jdbcTemplate.queryForList("""
                SELECT id, department_code, period_month, category, budget_amount
                FROM public.fin_budget WHERE to_char(period_month, 'YYYY-MM') = ?
                ORDER BY category
                """, m);
    }

    /**
     * P0 工资调整审批：财务/管理层将 PENDING 调整单置为 APPROVED，并生成支付计划行。
     * 真实部署应接入统一 biz_approval 多级审批；这里先把财务闭环跑通。
     */
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> approvePayroll(long id) {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT id, adjustment_no, employee_id, rep_id, period_month, adjustment_type, amount, reason, status
                FROM fin.payroll_adjustment WHERE id = ?
                """, id);
        if ("APPROVED".equals(String.valueOf(row.get("status")))) {
            return row;
        }
        jdbcTemplate.update("UPDATE fin.payroll_adjustment SET status = 'APPROVED' WHERE id = ?", id);
        String planNo = "PP-" + row.get("period_month").toString().substring(0, 7) + "-001";
        List<Map<String, Object>> plans = jdbcTemplate.queryForList(
                "SELECT id FROM fin.payment_plan WHERE plan_no = ?", planNo);
        Long planId;
        if (plans.isEmpty()) {
            jdbcTemplate.update("""
                    INSERT INTO fin.payment_plan (plan_no, plan_month, total_amount, status)
                    VALUES (?, ?, ?, 'PENDING')
                    """, planNo, row.get("period_month"), row.get("amount"));
            planId = jdbcTemplate.queryForObject(
                    "SELECT id FROM fin.payment_plan WHERE plan_no = ?", Long.class, planNo);
        } else {
            planId = ((Number) plans.get(0).get("id")).longValue();
        }
        jdbcTemplate.update("""
                INSERT INTO fin.payment_plan_line (plan_id, payroll_adjustment_id, amount, payee, status)
                SELECT ?, ?, ?, COALESCE((SELECT name FROM org.employee WHERE id = ?), '员工'), 'PENDING'
                WHERE NOT EXISTS (
                    SELECT 1 FROM fin.payment_plan_line l
                    WHERE l.plan_id = ? AND l.payroll_adjustment_id = ?
                )
                """, planId, id, row.get("amount"), row.get("employee_id"), planId, id);
        // 以明细汇总重算计划金额，避免重复审批导致金额累加
        jdbcTemplate.update("""
                UPDATE fin.payment_plan p
                SET total_amount = (SELECT COALESCE(SUM(l.amount),0) FROM fin.payment_plan_line l WHERE l.plan_id = p.id)
                WHERE p.id = ?
                """, planId);
        return jdbcTemplate.queryForMap("""
                SELECT a.id, a.adjustment_no, a.amount, a.status, p.plan_no
                FROM fin.payroll_adjustment a
                LEFT JOIN fin.payment_plan_line l ON l.payroll_adjustment_id = a.id
                LEFT JOIN fin.payment_plan p ON p.id = l.plan_id
                WHERE a.id = ?
                """, id);
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }

    private BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, java.math.RoundingMode.HALF_UP);
    }
}
