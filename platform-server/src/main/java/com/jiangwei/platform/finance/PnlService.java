package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一损益计算（FIN-20）：FinanceService 月度与 IncomeStatementService 年度共用同一口径。
 * 收入/成本来自 fin_invoice；费用只计入 status='APPROVED' 的 fin_expense；PENDING/DRAFT 单独列示。
 */
@Service
@RequiredArgsConstructor
public class PnlService {

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> monthly(String month) {
        String m = PeriodSupport.requireMonth(month);
        Map<String, Object> invoice = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) revenue,
                       COALESCE(SUM(cost_amount), 0) cogs,
                       COALESCE(SUM(tax_amount), 0) invoice_tax,
                       COUNT(*) invoice_count
                FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY-MM') = ?
                """, m);
        List<Map<String, Object>> approved = jdbcTemplate.queryForList("""
                SELECT category, COALESCE(SUM(amount), 0) amount
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY-MM') = ? AND status = 'APPROVED'
                GROUP BY category
                """, m);
        Map<String, Object> pending = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) total, COUNT(*) cnt
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY-MM') = ? AND status IN ('PENDING', 'PENDING_FINANCE', 'DRAFT')
                """, m);
        Map<String, Object> result = build(invoice, approved, dec(pending.get("total")), longVal(pending.get("cnt")));
        BigDecimal credit = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM fin.credit_note
                WHERE status = 'ISSUED' AND to_char(credit_date, 'YYYY-MM') = ?
                """, BigDecimal.class, m);
        applyCreditNotes(result, credit);
        result.put("month", m);
        return result;
    }

    public Map<String, Object> yearly(int year) {
        String y = String.valueOf(year);
        Map<String, Object> invoice = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) revenue,
                       COALESCE(SUM(cost_amount), 0) cogs,
                       COALESCE(SUM(tax_amount), 0) invoice_tax,
                       COUNT(*) invoice_count
                FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY') = ?
                """, y);
        List<Map<String, Object>> approved = jdbcTemplate.queryForList("""
                SELECT category, COALESCE(SUM(amount), 0) amount
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY') = ? AND status = 'APPROVED'
                GROUP BY category
                """, y);
        Map<String, Object> pending = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) total, COUNT(*) cnt
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY') = ? AND status IN ('PENDING', 'PENDING_FINANCE', 'DRAFT')
                """, y);
        Map<String, Object> result = build(invoice, approved, dec(pending.get("total")), longVal(pending.get("cnt")));
        BigDecimal credit = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM fin.credit_note
                WHERE status = 'ISSUED' AND to_char(credit_date, 'YYYY-MM') = ?
                """, BigDecimal.class, y);
        applyCreditNotes(result, credit);
        result.put("year", year);
        return result;
    }

    /** 退货红字贷项冲减收入/毛利/利润（按贷项日期计入期间）。 */
    static void applyCreditNotes(Map<String, Object> result, BigDecimal credit) {
        BigDecimal safeCredit = credit == null ? BigDecimal.ZERO : credit;
        result.put("creditNoteTotal", safeCredit);
        if (safeCredit.signum() == 0) return;
        BigDecimal revenue = dec(result.get("revenue")).subtract(safeCredit);
        BigDecimal cogs = dec(result.get("cogs"));
        BigDecimal gross = revenue.subtract(cogs);
        BigDecimal profitBeforeTax = dec(result.get("profitBeforeTax")).subtract(safeCredit);
        BigDecimal netWithRnd = dec(result.get("netProfitWithRnd")).subtract(safeCredit);
        BigDecimal netWithoutRnd = dec(result.get("netProfitWithoutRnd")).subtract(safeCredit);
        result.put("revenue", revenue);
        result.put("grossProfit", gross);
        result.put("grossMargin", pct(gross, revenue));
        result.put("profitBeforeTax", profitBeforeTax);
        result.put("netProfitWithRnd", netWithRnd);
        result.put("netProfitWithoutRnd", netWithoutRnd);
        result.put("netProfit", netWithRnd);
        result.put("netMargin", pct(netWithRnd, revenue));
        result.put("netMarginWithRnd", pct(netWithRnd, revenue));
    }

    /** 纯计算入口，便于单元测试费用口径与利润公式。 */
    static Map<String, Object> build(Map<String, Object> invoice, List<Map<String, Object>> approvedExpenses,
                                     BigDecimal pendingTotal, long pendingCount) {
        Map<String, BigDecimal> expense = new LinkedHashMap<>();
        expense.put("SALARY", BigDecimal.ZERO);
        expense.put("BONUS", BigDecimal.ZERO);
        expense.put("RND", BigDecimal.ZERO);
        expense.put("INCOME_TAX", BigDecimal.ZERO);
        expense.put("OTHER", BigDecimal.ZERO);
        if (approvedExpenses != null) {
            for (Map<String, Object> r : approvedExpenses) {
                String category = String.valueOf(r.get("category"));
                BigDecimal amount = dec(r.get("amount"));
                if (expense.containsKey(category)) {
                    expense.put(category, expense.get(category).add(amount));
                } else {
                    expense.put("OTHER", expense.get("OTHER").add(amount));
                }
            }
        }
        BigDecimal revenue = dec(invoice.get("revenue"));
        BigDecimal cogs = dec(invoice.get("cogs"));
        BigDecimal salary = expense.get("SALARY");
        BigDecimal bonus = expense.get("BONUS");
        BigDecimal rnd = expense.get("RND");
        BigDecimal incomeTax = expense.get("INCOME_TAX");
        BigDecimal other = expense.get("OTHER");
        BigDecimal expenseTotal = salary.add(bonus).add(rnd).add(incomeTax).add(other);
        BigDecimal profitBeforeTax = revenue.subtract(cogs).subtract(salary).subtract(bonus)
                .subtract(rnd).subtract(other);
        BigDecimal netWithRnd = profitBeforeTax.subtract(incomeTax);
        BigDecimal netWithoutRnd = netWithRnd.add(rnd);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("revenue", revenue);
        result.put("cogs", cogs);
        result.put("grossProfit", revenue.subtract(cogs));
        result.put("grossMargin", pct(revenue.subtract(cogs), revenue));
        result.put("salaryCost", salary);
        result.put("bonusCost", bonus);
        result.put("rndCost", rnd);
        result.put("otherExpense", other);
        result.put("incomeTax", incomeTax);
        result.put("expenseTotal", expenseTotal);
        result.put("profitBeforeTax", profitBeforeTax);
        result.put("netProfitWithRnd", netWithRnd);
        result.put("netProfitWithoutRnd", netWithoutRnd);
        result.put("netProfit", netWithRnd);
        result.put("netMargin", pct(netWithRnd, revenue));
        result.put("netMarginWithRnd", pct(netWithRnd, revenue));
        result.put("invoiceTax", invoice.get("invoice_tax"));
        result.put("invoiceCount", invoice.get("invoice_count"));
        result.put("approvedExpenseTotal", expenseTotal);
        result.put("pendingExpenseTotal", pendingTotal == null ? BigDecimal.ZERO : pendingTotal);
        result.put("pendingExpenseCount", pendingCount);
        return result;
    }

    static BigDecimal dec(Object o) {
        if (o == null) return BigDecimal.ZERO;
        return new BigDecimal(String.valueOf(o));
    }

    static BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }

    private static long longVal(Object o) {
        return o == null ? 0L : ((Number) o).longValue();
    }
}
