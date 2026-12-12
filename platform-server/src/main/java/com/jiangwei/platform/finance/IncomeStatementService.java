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
 * 年度收支总表：收入、成本、期间费用、税金、含研发/不含研发净利润。
 * 口径是管理会计，不等同于法定财务报表。
 */
@Service
@RequiredArgsConstructor
public class IncomeStatementService {

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> overview(int year) {
        String y = String.valueOf(year);
        Map<String, Object> invoice = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(amount), 0) revenue,
                       COALESCE(SUM(cost_amount), 0) cogs,
                       COALESCE(SUM(tax_amount), 0) invoice_tax,
                       COUNT(*) invoice_count
                FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY') = ?
                """, y);

        Map<String, BigDecimal> expense = new LinkedHashMap<>();
        expense.put("SALARY", BigDecimal.ZERO);
        expense.put("BONUS", BigDecimal.ZERO);
        expense.put("RND", BigDecimal.ZERO);
        expense.put("INCOME_TAX", BigDecimal.ZERO);
        expense.put("OTHER", BigDecimal.ZERO);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT category, COALESCE(SUM(amount),0) amount
                FROM public.fin_expense
                WHERE to_char(expense_date, 'YYYY') = ? AND status <> 'REJECTED'
                GROUP BY category
                """, y);
        for (Map<String, Object> r : rows) {
            String category = String.valueOf(r.get("category"));
            BigDecimal amount = dec(r.get("amount"));
            if (expense.containsKey(category)) {
                expense.put(category, expense.get(category).add(amount));
            } else {
                expense.put("OTHER", expense.get("OTHER").add(amount));
            }
        }

        BigDecimal revenue = dec(invoice.get("revenue"));
        BigDecimal cogs = dec(invoice.get("cogs"));
        BigDecimal salary = expense.get("SALARY");
        BigDecimal bonus = expense.get("BONUS");
        BigDecimal rnd = expense.get("RND");
        BigDecimal incomeTax = expense.get("INCOME_TAX");
        BigDecimal other = expense.get("OTHER");
        BigDecimal profitBeforeTax = revenue.subtract(cogs).subtract(salary).subtract(bonus)
                .subtract(rnd).subtract(other);
        BigDecimal netWithRnd = profitBeforeTax.subtract(incomeTax);
        BigDecimal netWithoutRnd = netWithRnd.add(rnd);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("year", year);
        result.put("revenue", revenue);
        result.put("cogs", cogs);
        result.put("salaryCost", salary);
        result.put("bonusCost", bonus);
        result.put("rndCost", rnd);
        result.put("otherExpense", other);
        result.put("incomeTax", incomeTax);
        result.put("invoiceTax", invoice.get("invoice_tax"));
        result.put("profitBeforeTax", profitBeforeTax);
        result.put("netProfitWithRnd", netWithRnd);
        result.put("netProfitWithoutRnd", netWithoutRnd);
        result.put("grossProfit", revenue.subtract(cogs));
        result.put("grossMargin", pct(revenue.subtract(cogs), revenue));
        result.put("netMarginWithRnd", pct(netWithRnd, revenue));
        result.put("invoiceCount", invoice.get("invoice_count"));
        result.put("lines", List.of(
                line("营业收入", revenue, "财务发票金额合计"),
                line("减：药品/原材料成本", cogs.negate(), "发票成本字段 / 批次成本口径"),
                line("减：工资成本", salary.negate(), "工资类费用"),
                line("减：奖金成本", bonus.negate(), "绩效/年终奖金费用"),
                line("减：研发成本", rnd.negate(), "药品研发费用"),
                line("减：其他期间费用", other.negate(), "销售、管理、物流、学术等"),
                line("利润总额（含研发）", profitBeforeTax, "未扣所得税"),
                line("减：所得税费用", incomeTax.negate(), "管理会计所得税费用"),
                line("净利润（含研发）", netWithRnd, "利润总额 - 所得税"),
                line("净利润（不含研发）", netWithoutRnd, "含研发净利润 + 研发费用加回")
        ));
        result.put("byCategory", List.of(
                line("工资", salary, "SALARY"),
                line("奖金", bonus, "BONUS"),
                line("研发", rnd, "RND"),
                line("其他", other, "OTHER"),
                line("所得税", incomeTax, "INCOME_TAX")
        ));
        return result;
    }

    private Map<String, Object> line(String name, BigDecimal amount, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("amount", amount);
        m.put("note", note);
        return m;
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }

    private BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }
}
