package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 年度收支总表：与 FinanceService 月度损益共用 PnlService 口径（仅 APPROVED 费用入账）。
 */
@Service
@RequiredArgsConstructor
public class IncomeStatementService {

    private final JdbcTemplate jdbcTemplate;
    private final PnlService pnlService;

    public int resolveYear(Integer year) {
        if (year != null) return PeriodSupport.requireYear(year);
        int current = PeriodSupport.currentYear();
        if (yearHasInvoices(current)) return current;
        if (current != PeriodSupport.DEMO_YEAR && yearHasInvoices(PeriodSupport.DEMO_YEAR)) {
            return PeriodSupport.DEMO_YEAR;
        }
        return current;
    }

    private boolean yearHasInvoices(int year) {
        Long c = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY') = ?
                """, Long.class, String.valueOf(year));
        return c != null && c > 0;
    }

    public Map<String, Object> overview(int year) {
        Map<String, Object> pnl = pnlService.yearly(year);
        BigDecimal revenue = dec(pnl.get("revenue"));
        BigDecimal cogs = dec(pnl.get("cogs"));
        BigDecimal salary = dec(pnl.get("salaryCost"));
        BigDecimal bonus = dec(pnl.get("bonusCost"));
        BigDecimal rnd = dec(pnl.get("rndCost"));
        BigDecimal incomeTax = dec(pnl.get("incomeTax"));
        BigDecimal other = dec(pnl.get("otherExpense"));
        BigDecimal profitBeforeTax = dec(pnl.get("profitBeforeTax"));
        BigDecimal netWithRnd = dec(pnl.get("netProfitWithRnd"));
        BigDecimal netWithoutRnd = dec(pnl.get("netProfitWithoutRnd"));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("year", year);
        result.put("revenue", revenue);
        result.put("cogs", cogs);
        result.put("salaryCost", salary);
        result.put("bonusCost", bonus);
        result.put("rndCost", rnd);
        result.put("otherExpense", other);
        result.put("incomeTax", incomeTax);
        result.put("expenseTotal", dec(pnl.get("expenseTotal")));
        result.put("pendingExpenseTotal", dec(pnl.get("pendingExpenseTotal")));
        result.put("pendingExpenseCount", pnl.get("pendingExpenseCount"));
        result.put("creditNoteTotal", pnl.get("creditNoteTotal"));
        result.put("invoiceTax", pnl.get("invoiceTax"));
        result.put("profitBeforeTax", profitBeforeTax);
        result.put("netProfitWithRnd", netWithRnd);
        result.put("netProfitWithoutRnd", netWithoutRnd);
        result.put("netProfit", netWithRnd);
        result.put("grossProfit", revenue.subtract(cogs));
        result.put("grossMargin", dec(pnl.get("grossMargin")));
        result.put("netMarginWithRnd", dec(pnl.get("netMarginWithRnd")));
        result.put("invoiceCount", pnl.get("invoiceCount"));
        result.put("lines", List.of(
                line("营业收入", revenue, "财务发票金额合计"),
                line("减：药品/原材料成本", cogs.negate(), "发票成本字段 / 批次成本口径"),
                line("减：工资成本", salary.negate(), "已审批 SALARY 费用（工资批次财务批准入账）"),
                line("减：奖金成本", bonus.negate(), "已审批 BONUS 费用（月度批次/年终奖终审入账）"),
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
}
