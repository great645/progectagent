package com.jiangwei.platform.finance;

import com.jiangwei.platform.salesperformance.SalesPerformanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 财务总览 v2 聚合（只读）：
 * <ul>
 *   <li>责任中心（成本/利润中心）：收入/成本按 {@code fin_invoice.profit_center_id} 归属；
 *       费用/预算按 {@code department_code -> md_department.id -> responsibility_center.department_id}
 *       归属，仅当部门唯一绑定一个中心时才归属，一部门多中心/无中心时进入“未分配”；</li>
 *   <li>AR/AP 汇总：应收未收、逾期、账龄；应付已付/未付/逾期；</li>
 *   <li>工资调整/支付批次摘要：调整单状态计数、已批准未进入批次金额、支付批次状态汇总；</li>
 *   <li>ToB 销售绩效汇总：复用 {@link SalesPerformanceService} 全量口径 + 贷项退货/追回台账。</li>
 * </ul>
 * 口径保持与 PnlService 一致：费用仅 APPROVED 入损益/预算实际数，贷项仅 ISSUED 冲减收入。
 * 所有金额字段无数据时返回 0，执行率在预算为 0/无预算时返回 null。
 */
@Service
@RequiredArgsConstructor
public class FinanceOverviewService {

    private static final List<String> GRADES = List.of("S", "A", "B", "C", "D");
    private static final List<String> BATCH_STATUSES = List.of(
            "DRAFT", "PENDING_FINANCE", "APPROVED", "DISPATCHED", "PAID", "REJECTED", "CANCELLED", "FAILED");
    private static final Set<String> IN_TRANSIT_BATCH_STATUSES = Set.of("DRAFT", "PENDING_FINANCE", "APPROVED", "DISPATCHED");
    private static final Set<String> PENDING_BATCH_STATUSES = Set.of("DRAFT", "PENDING_FINANCE", "APPROVED");

    private final JdbcTemplate jdbcTemplate;
    private final SalesPerformanceService salesPerformanceService;

    public record CenterReport(List<Map<String, Object>> byResponsibilityCenter,
                               Map<String, Object> profitCenterSummary,
                               Map<String, Object> costCenterSummary,
                               Map<String, Object> unassigned,
                               List<String> notes) {
    }

    // ------------------------------------------------------------------ 责任中心

    public CenterReport centerReport(String month) {
        List<Map<String, Object>> centerRows = jdbcTemplate.queryForList("""
                SELECT rc.id, rc.code, rc.name, rc.center_type, rc.manager, rc.department_id,
                       rc.status, d.code AS department_code, d.name AS department_name
                FROM fin.responsibility_center rc
                LEFT JOIN public.md_department d ON d.id = rc.department_id
                ORDER BY rc.id
                """);
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        Map<Long, List<Map<String, Object>>> centersByDept = new HashMap<>();
        for (Map<String, Object> c : centerRows) {
            Long id = longId(c.get("id"));
            Map<String, Object> row = newCenterRow(id, c.get("code"), c.get("name"), c.get("center_type"),
                    c.get("manager"), longId(c.get("department_id")), c.get("department_code"),
                    c.get("department_name"), c.get("status"));
            if (id != null) byId.put(id, row);
            Long deptId = longId(c.get("department_id"));
            if (deptId != null) centersByDept.computeIfAbsent(deptId, k -> new ArrayList<>()).add(row);
        }
        Map<String, Object> unassigned = newCenterRow(null, "UNASSIGNED", "未分配", "UNASSIGNED", null,
                null, null, null, "N/A");
        List<Map<String, Object>> unassignedExpenses = new ArrayList<>();
        List<Map<String, Object>> unassignedBudgets = new ArrayList<>();

        // 1) 收入/成本：发票 issue_date 月份，按 profit_center_id 直接对应 responsibility_center.id
        for (Map<String, Object> r : jdbcTemplate.queryForList("""
                SELECT i.profit_center_id,
                       COALESCE(SUM(i.amount), 0) AS revenue,
                       COALESCE(SUM(i.cost_amount), 0) AS cost,
                       COUNT(*) AS invoice_count
                FROM public.fin_invoice i
                WHERE to_char(i.issue_date, 'YYYY-MM') = ?
                GROUP BY i.profit_center_id
                """, month)) {
            Map<String, Object> row = resolveCenter(byId, r.get("profit_center_id"), unassigned);
            add(row, "invoiceRevenue", dec(r.get("revenue")));
            add(row, "cost", dec(r.get("cost")));
            row.put("invoiceCount", longVal(row.get("invoiceCount")) + longVal(r.get("invoice_count")));
        }

        // 2) 退货红字贷项：仅 ISSUED，按贷项日期计入期间；有发票的按发票 profit_center_id 归属
        for (Map<String, Object> r : jdbcTemplate.queryForList("""
                SELECT i.profit_center_id, COALESCE(SUM(c.amount), 0) AS period_credit_note
                FROM fin.credit_note c
                LEFT JOIN public.fin_invoice i ON i.id = c.invoice_id
                WHERE c.status = 'ISSUED' AND to_char(c.credit_date, 'YYYY-MM') = ?
                GROUP BY i.profit_center_id
                """, month)) {
            Map<String, Object> row = resolveCenter(byId, r.get("profit_center_id"), unassigned);
            add(row, "creditNote", dec(r.get("period_credit_note")));
        }

        // 3) 费用：仅 APPROVED；department_code -> md_department.id -> 唯一责任中心
        for (Map<String, Object> r : jdbcTemplate.queryForList("""
                SELECT e.department_code, d.id AS department_id,
                       COALESCE(SUM(e.amount), 0) AS amount, COUNT(*) AS expense_count
                FROM public.fin_expense e
                LEFT JOIN public.md_department d ON d.code = e.department_code
                WHERE e.status = 'APPROVED' AND to_char(e.expense_date, 'YYYY-MM') = ?
                GROUP BY e.department_code, d.id
                ORDER BY e.department_code
                """, month)) {
            Long deptId = longId(r.get("department_id"));
            List<Map<String, Object>> mapped = deptId == null ? null : centersByDept.get(deptId);
            BigDecimal amount = dec(r.get("amount"));
            if (mapped != null && mapped.size() == 1) {
                add(mapped.get(0), "expense", amount);
            } else {
                add(unassigned, "expense", amount);
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("departmentCode", r.get("department_code"));
                b.put("amount", amount);
                b.put("reason", deptId == null
                        ? "DEPARTMENT_NOT_FOUND"
                        : (mapped == null || mapped.isEmpty()
                        ? "NO_CENTER_FOR_DEPARTMENT" : "DEPARTMENT_HAS_MULTIPLE_CENTERS"));
                unassignedExpenses.add(b);
            }
        }

        // 4) 预算与实际：按 部门+科目 口径（仅 APPROVED），部门唯一绑定时归属中心
        for (Map<String, Object> r : jdbcTemplate.queryForList("""
                SELECT b.department_code, b.category, b.budget_amount, d.id AS department_id,
                       COALESCE((SELECT SUM(e.amount) FROM public.fin_expense e
                                 WHERE e.status = 'APPROVED'
                                   AND to_char(e.expense_date, 'YYYY-MM') = ?
                                   AND e.department_code = b.department_code
                                   AND e.category = b.category), 0) AS actual_amount
                FROM public.fin_budget b
                LEFT JOIN public.md_department d ON d.code = b.department_code
                WHERE to_char(b.period_month, 'YYYY-MM') = ?
                ORDER BY b.department_code, b.category
                """, month, month)) {
            Long deptId = longId(r.get("department_id"));
            List<Map<String, Object>> mapped = deptId == null ? null : centersByDept.get(deptId);
            BigDecimal budgetAmount = dec(r.get("budget_amount"));
            BigDecimal actualAmount = dec(r.get("actual_amount"));
            if (mapped != null && mapped.size() == 1) {
                add(mapped.get(0), "budget", budgetAmount);
                add(mapped.get(0), "actualBudget", actualAmount);
            } else {
                add(unassigned, "budget", budgetAmount);
                add(unassigned, "actualBudget", actualAmount);
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("departmentCode", r.get("department_code"));
                b.put("category", r.get("category"));
                b.put("budgetAmount", budgetAmount);
                b.put("actualAmount", actualAmount);
                b.put("reason", deptId == null
                        ? "DEPARTMENT_NOT_FOUND"
                        : (mapped == null || mapped.isEmpty()
                        ? "NO_CENTER_FOR_DEPARTMENT" : "DEPARTMENT_HAS_MULTIPLE_CENTERS"));
                unassignedBudgets.add(b);
            }
        }

        // 5) 应收余额：按发票 profit_center_id 归属，未收余额 = SUM(amount - paid_amount)（仅 amount > paid 的发票），
        //    再扣减已开具（ISSUED）贷项，余额下限 0。
        Map<Long, BigDecimal> arOpenByKey = new HashMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList("""
                SELECT i.profit_center_id, COALESCE(SUM(i.amount - i.paid_amount), 0) AS ar_open
                FROM public.fin_invoice i
                WHERE i.amount > i.paid_amount
                GROUP BY i.profit_center_id
                """)) {
            arOpenByKey.merge(longId(r.get("profit_center_id")), dec(r.get("ar_open")), BigDecimal::add);
        }
        Map<Long, BigDecimal> arCreditByKey = new HashMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList("""
                SELECT i.profit_center_id, COALESCE(SUM(c.amount), 0) AS open_credit_note
                FROM fin.credit_note c
                LEFT JOIN public.fin_invoice i ON i.id = c.invoice_id
                WHERE c.status = 'ISSUED'
                GROUP BY i.profit_center_id
                """)) {
            arCreditByKey.merge(longId(r.get("profit_center_id")), dec(r.get("open_credit_note")), BigDecimal::add);
        }
        Set<Long> arKeys = new LinkedHashSet<>();
        arKeys.addAll(arOpenByKey.keySet());
        arKeys.addAll(arCreditByKey.keySet());
        for (Long key : arKeys) {
            Map<String, Object> row = resolveCenter(byId, key, unassigned);
            BigDecimal net = arOpenByKey.getOrDefault(key, BigDecimal.ZERO)
                    .subtract(arCreditByKey.getOrDefault(key, BigDecimal.ZERO));
            if (net.signum() < 0) net = BigDecimal.ZERO;
            add(row, "ar", net);
        }

        // 6) 应付：fin.ap_payable 无部门/中心绑定字段（供应商、PO、GRN、仓库均无中心归属），
        //    未付余额全部计入未分配，不编造分摊。
        Map<String, Object> apStats = apSummary();
        add(unassigned, "ap", dec(apStats.get("unpaid")));

        List<Map<String, Object>> rows = new ArrayList<>(byId.values());
        rows.add(unassigned);
        for (Map<String, Object> row : rows) {
            BigDecimal invoiceRevenue = dec(row.get("invoiceRevenue"));
            BigDecimal creditNote = dec(row.get("creditNote"));
            BigDecimal revenue = invoiceRevenue.subtract(creditNote);
            BigDecimal cost = dec(row.get("cost"));
            BigDecimal grossProfit = revenue.subtract(cost);
            row.put("revenue", revenue);
            row.put("grossProfit", grossProfit);
            row.put("grossMargin", pct(grossProfit, revenue));
            BigDecimal budget = dec(row.get("budget"));
            BigDecimal actualBudget = dec(row.get("actualBudget"));
            row.put("budget", budget);
            row.put("actualBudget", actualBudget);
            row.put("actualBudgetExecution", budget.signum() == 0 ? null : pct(actualBudget, budget));
            row.put("expense", dec(row.get("expense")));
            row.put("ar", dec(row.get("ar")));
            row.put("ap", dec(row.get("ap")));
        }
        unassigned.put("expenseBreakdown", unassignedExpenses);
        unassigned.put("budgetBreakdown", unassignedBudgets);
        unassigned.put("apNote", "fin.ap_payable 无部门/成本中心/利润中心字段（供应商、采购单、GRN、仓库均未绑定中心），"
                + "全部应付未付计入未分配");

        List<Map<String, Object>> profitRows = rows.stream()
                .filter(r -> "PROFIT_CENTER".equals(r.get("centerType"))).toList();
        List<Map<String, Object>> costRows = rows.stream()
                .filter(r -> "COST_CENTER".equals(r.get("centerType"))).toList();
        Map<String, Object> profitSummary = centerSummary("PROFIT_CENTER", profitRows);
        Map<String, Object> costSummary = centerSummary("COST_CENTER", costRows);

        List<String> notes = List.of(
                "收入/成本/贷项按 public.fin_invoice.profit_center_id 直接匹配 fin.responsibility_center.id；未匹配（含 NULL/未知 ID）计入未分配。",
                "费用（仅 APPROVED）与预算按 fin_expense/fin_budget.department_code → md_department.id → "
                        + "fin.responsibility_center.department_id 归属；仅当部门唯一对应一个中心时归属，"
                        + "一部门多中心或部门未绑定中心时计入未分配并在 breakdown 列示。",
                "AR 为该中心名下全部未收发票余额（amount - paid_amount，仅未结清发票）扣减已开具（ISSUED）贷项后的净额，下限 0；"
                        + "AP 未付余额因 fin.ap_payable 无中心字段全部计入未分配。",
                "actualBudget 仅统计命中预算（部门+科目）的 APPROVED 费用；actualBudgetExecution 在预算为 0/无预算时为 null。"
        );
        return new CenterReport(rows, profitSummary, costSummary, unassigned, notes);
    }

    private Map<String, Object> newCenterRow(Long id, Object code, Object name, Object centerType, Object manager,
                                              Long departmentId, Object departmentCode, Object departmentName,
                                              Object status) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("code", code);
        row.put("name", name);
        row.put("centerType", centerType);
        row.put("type", centerType);
        row.put("manager", manager);
        row.put("departmentId", departmentId);
        row.put("departmentCode", departmentCode);
        row.put("departmentName", departmentName);
        row.put("department", departmentName);
        row.put("status", status);
        row.put("invoiceRevenue", BigDecimal.ZERO);
        row.put("creditNote", BigDecimal.ZERO);
        row.put("revenue", BigDecimal.ZERO);
        row.put("cost", BigDecimal.ZERO);
        row.put("grossProfit", BigDecimal.ZERO);
        row.put("grossMargin", BigDecimal.ZERO);
        row.put("invoiceCount", 0L);
        row.put("expense", BigDecimal.ZERO);
        row.put("ar", BigDecimal.ZERO);
        row.put("ap", BigDecimal.ZERO);
        row.put("budget", BigDecimal.ZERO);
        row.put("actualBudget", BigDecimal.ZERO);
        row.put("actualBudgetExecution", null);
        return row;
    }

    private Map<String, Object> resolveCenter(Map<Long, Map<String, Object>> byId, Object key,
                                              Map<String, Object> unassigned) {
        Long id = longId(key);
        Map<String, Object> row = id == null ? null : byId.get(id);
        return row == null ? unassigned : row;
    }

    private Map<String, Object> centerSummary(String centerType, List<Map<String, Object>> rows) {
        BigDecimal revenue = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal grossProfit = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        BigDecimal ar = BigDecimal.ZERO;
        BigDecimal ap = BigDecimal.ZERO;
        BigDecimal budget = BigDecimal.ZERO;
        BigDecimal actualBudget = BigDecimal.ZERO;
        long invoiceCount = 0L;
        List<Map<String, Object>> centers = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            revenue = revenue.add(dec(r.get("revenue")));
            cost = cost.add(dec(r.get("cost")));
            grossProfit = grossProfit.add(dec(r.get("grossProfit")));
            expense = expense.add(dec(r.get("expense")));
            ar = ar.add(dec(r.get("ar")));
            ap = ap.add(dec(r.get("ap")));
            budget = budget.add(dec(r.get("budget")));
            actualBudget = actualBudget.add(dec(r.get("actualBudget")));
            invoiceCount += longVal(r.get("invoiceCount"));
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", r.get("id"));
            c.put("code", r.get("code"));
            c.put("name", r.get("name"));
            c.put("type", r.get("type"));
            c.put("manager", r.get("manager"));
            c.put("departmentCode", r.get("departmentCode"));
            c.put("department", r.get("department"));
            c.put("revenue", dec(r.get("revenue")));
            c.put("cost", dec(r.get("cost")));
            c.put("grossProfit", dec(r.get("grossProfit")));
            c.put("grossMargin", dec(r.get("grossMargin")));
            c.put("expense", dec(r.get("expense")));
            c.put("ar", dec(r.get("ar")));
            c.put("ap", dec(r.get("ap")));
            c.put("budget", dec(r.get("budget")));
            c.put("actualBudget", dec(r.get("actualBudget")));
            c.put("actualBudgetExecution", r.get("actualBudgetExecution"));
            centers.add(c);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("centerType", centerType);
        summary.put("centerCount", rows.size());
        summary.put("invoiceCount", invoiceCount);
        summary.put("revenue", revenue);
        summary.put("cost", cost);
        summary.put("grossProfit", grossProfit);
        summary.put("grossMargin", pct(grossProfit, revenue));
        summary.put("expense", expense);
        summary.put("ar", ar);
        summary.put("ap", ap);
        summary.put("budget", budget);
        summary.put("actualBudget", actualBudget);
        summary.put("actualBudgetExecution", budget.signum() == 0 ? null : pct(actualBudget, budget));
        summary.put("centers", centers);
        return summary;
    }

    // ------------------------------------------------------------------ 应收 / 应付

    public Map<String, Object> arSummary(String month) {
        Map<String, Object> overall = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN i.amount > i.paid_amount THEN i.amount - i.paid_amount ELSE 0 END), 0) AS open_amount,
                       COALESCE(SUM(CASE WHEN i.amount > i.paid_amount AND i.due_date < CURRENT_DATE
                                         THEN i.amount - i.paid_amount ELSE 0 END), 0) AS overdue_amount,
                       COALESCE(SUM(CASE WHEN i.amount > i.paid_amount THEN 1 ELSE 0 END), 0) AS open_count,
                       COALESCE(SUM(CASE WHEN i.amount > i.paid_amount AND i.due_date < CURRENT_DATE
                                         THEN 1 ELSE 0 END), 0) AS overdue_count,
                       COUNT(*) AS invoice_count
                FROM public.fin_invoice i
                """);
        Map<String, Object> creditAll = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(c.amount), 0) AS credit_total, COUNT(*) AS credit_count
                FROM fin.credit_note c
                WHERE c.status = 'ISSUED'
                """);
        Map<String, Object> monthInvoice = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(i.amount), 0) AS revenue,
                       COALESCE(SUM(i.paid_amount), 0) AS collected,
                       COALESCE(SUM(i.amount - i.paid_amount), 0) AS open_amount
                FROM public.fin_invoice i
                WHERE to_char(i.issue_date, 'YYYY-MM') = ?
                """, month);
        Map<String, Object> monthCredit = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(c.amount), 0) AS credit_total
                FROM fin.credit_note c
                WHERE c.status = 'ISSUED' AND to_char(c.credit_date, 'YYYY-MM') = ?
                """, month);
        List<Map<String, Object>> aging = jdbcTemplate.queryForList("""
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

        BigDecimal openAmount = dec(overall.get("open_amount"));
        BigDecimal overdueAmount = dec(overall.get("overdue_amount"));
        BigDecimal creditTotal = dec(creditAll.get("credit_total"));
        BigDecimal netTotal = openAmount.subtract(creditTotal);
        if (netTotal.signum() < 0) netTotal = BigDecimal.ZERO;
        BigDecimal monthOpen = dec(monthInvoice.get("open_amount"));
        BigDecimal monthCreditTotal = dec(monthCredit.get("credit_total"));
        BigDecimal monthReceivable = monthOpen.subtract(monthCreditTotal);
        if (monthReceivable.signum() < 0) monthReceivable = BigDecimal.ZERO;
        BigDecimal monthInvoiceRevenue = dec(monthInvoice.get("revenue"));
        BigDecimal monthRevenue = monthInvoiceRevenue.subtract(monthCreditTotal);
        BigDecimal monthCollected = dec(monthInvoice.get("collected"));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", month);
        result.put("asOf", LocalDate.now().toString());
        result.put("total", netTotal);
        result.put("invoiceOpenAmount", openAmount);
        result.put("issuedCreditNoteTotal", creditTotal);
        result.put("issuedCreditNoteCount", longVal(creditAll.get("credit_count")));
        result.put("overdue", overdueAmount);
        result.put("overdueCount", longVal(overall.get("overdue_count")));
        result.put("openCount", longVal(overall.get("open_count")));
        result.put("invoiceCount", longVal(overall.get("invoice_count")));
        result.put("overdueRate", pct(overdueAmount, openAmount));
        result.put("monthInvoiceOpenAmount", monthOpen);
        result.put("monthCreditNoteTotal", monthCreditTotal);
        result.put("monthReceivable", monthReceivable);
        result.put("monthInvoiceRevenue", monthInvoiceRevenue);
        result.put("monthRevenue", monthRevenue);
        result.put("monthCollected", monthCollected);
        result.put("collectionRate", pct(monthCollected, monthRevenue));
        result.put("aging", aging);
        result.put("definition", "total = 全部未结清发票余额(amount-paid_amount) - 全部已开具贷项(ISSUED)，下限 0；"
                + "overdue = 到期日早于当日的未结清发票余额；aging 仅按发票未结余额分桶，不扣贷项；"
                + "monthRevenue 为当月发票收入扣减当月已开具贷项后的净额（与总览 revenue 一致），collectionRate = 当月回款 / monthRevenue。");
        return result;
    }

    public Map<String, Object> apSummary() {
        Map<String, Object> ap = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(a.amount), 0) AS total_amount,
                       COALESCE(SUM(a.paid_amount), 0) AS paid_amount,
                       COALESCE(SUM(CASE WHEN a.amount > a.paid_amount THEN a.amount - a.paid_amount ELSE 0 END), 0) AS unpaid_amount,
                       COALESCE(SUM(CASE WHEN a.due_date < CURRENT_DATE AND a.amount > a.paid_amount
                                         THEN a.amount - a.paid_amount ELSE 0 END), 0) AS overdue_amount,
                       COALESCE(SUM(CASE WHEN a.amount > a.paid_amount THEN 1 ELSE 0 END), 0) AS open_count,
                       COALESCE(SUM(CASE WHEN a.due_date < CURRENT_DATE AND a.amount > a.paid_amount
                                         THEN 1 ELSE 0 END), 0) AS overdue_count,
                       COUNT(*) AS payable_count,
                       MIN(CASE WHEN a.amount > a.paid_amount THEN a.due_date END) AS next_due_date
                FROM fin.ap_payable a
                """);
        BigDecimal total = dec(ap.get("total_amount"));
        BigDecimal paid = dec(ap.get("paid_amount"));
        BigDecimal unpaid = dec(ap.get("unpaid_amount"));
        BigDecimal overdue = dec(ap.get("overdue_amount"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("paid", paid);
        result.put("unpaid", unpaid);
        result.put("overdue", overdue);
        result.put("overdueRate", pct(overdue, unpaid));
        result.put("payableCount", longVal(ap.get("payable_count")));
        result.put("openCount", longVal(ap.get("open_count")));
        result.put("overdueCount", longVal(ap.get("overdue_count")));
        result.put("nextDueDate", ap.get("next_due_date"));
        result.put("asOf", LocalDate.now().toString());
        result.put("mappingNote", "fin.ap_payable 无部门/中心字段（供应商、采购单、GRN、仓库均未绑定中心），"
                + "在 byResponsibilityCenter 中全部未付金额计入未分配");
        return result;
    }

    // ------------------------------------------------------------------ 工资调整/支付批次

    public Map<String, Object> payrollSummary(String month) {
        Map<String, Object> adj = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS adjustment_count,
                       COALESCE(SUM(CASE WHEN a.status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE', 'PENDING_MANAGEMENT')
                                         THEN 1 ELSE 0 END), 0) AS pending_count,
                       COALESCE(SUM(CASE WHEN a.status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE')
                                         THEN 1 ELSE 0 END), 0) AS pending_finance_count,
                       COALESCE(SUM(CASE WHEN a.status = 'PENDING_MANAGEMENT' THEN 1 ELSE 0 END), 0) AS pending_management_count,
                       COALESCE(SUM(CASE WHEN a.status = 'APPROVED' THEN 1 ELSE 0 END), 0) AS approved_count,
                       COALESCE(SUM(CASE WHEN a.status = 'REJECTED' THEN 1 ELSE 0 END), 0) AS rejected_count,
                       COALESCE(SUM(CASE WHEN a.status = 'CANCELLED' THEN 1 ELSE 0 END), 0) AS cancelled_count,
                       COALESCE(SUM(CASE WHEN a.direction = 'DEDUCTION' THEN -a.amount ELSE a.amount END), 0) AS signed_total,
                       COALESCE(SUM(CASE WHEN a.status = 'APPROVED'
                                         THEN (CASE WHEN a.direction = 'DEDUCTION' THEN -a.amount ELSE a.amount END)
                                         ELSE 0 END), 0) AS approved_total
                FROM fin.payroll_adjustment a
                WHERE to_char(a.period_month, 'YYYY-MM') = ?
                """, month);
        Map<String, Object> candidates = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS candidate_count,
                       COALESCE(SUM(CASE WHEN a.direction = 'DEDUCTION' THEN -a.amount ELSE a.amount END), 0) AS candidate_amount
                FROM fin.payroll_adjustment a
                WHERE a.status = 'APPROVED'
                  AND to_char(a.period_month, 'YYYY-MM') = ?
                  AND NOT EXISTS (SELECT 1 FROM fin.payroll_batch_line l
                                  WHERE l.source_type = 'ADJUSTMENT' AND l.source_id = a.id)
                  AND NOT EXISTS (SELECT 1 FROM fin.payment_plan_line pl
                                  WHERE pl.payroll_adjustment_id = a.id)
                """, month);

        List<Map<String, Object>> batchRows = jdbcTemplate.queryForList("""
                SELECT b.id, b.batch_no, b.status, b.total_amount, b.line_count,
                       b.submitted_by, b.submitted_at, b.finance_approved_by, b.finance_approved_at,
                       b.dispatched_at, b.paid_at, b.created_at
                FROM fin.payroll_batch b
                WHERE to_char(b.period_month, 'YYYY-MM') = ?
                ORDER BY b.id DESC
                """, month);
        Map<String, Integer> countByStatus = new LinkedHashMap<>();
        Map<String, BigDecimal> amountByStatus = new LinkedHashMap<>();
        for (String s : BATCH_STATUSES) {
            countByStatus.put(s, 0);
            amountByStatus.put(s, BigDecimal.ZERO);
        }
        List<Map<String, Object>> batches = new ArrayList<>();
        BigDecimal batchTotal = BigDecimal.ZERO;
        BigDecimal paidAmount = BigDecimal.ZERO;
        BigDecimal inTransitAmount = BigDecimal.ZERO;
        BigDecimal pendingAmount = BigDecimal.ZERO;
        int pendingFinanceBatches = 0;
        for (Map<String, Object> r : batchRows) {
            String status = r.get("status") == null ? "" : String.valueOf(r.get("status")).toUpperCase();
            BigDecimal amount = dec(r.get("total_amount"));
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", r.get("id"));
            b.put("batchNo", r.get("batch_no"));
            b.put("status", status);
            b.put("totalAmount", amount);
            b.put("lineCount", longVal(r.get("line_count")));
            b.put("submittedBy", r.get("submitted_by"));
            b.put("submittedAt", r.get("submitted_at"));
            b.put("financeApprovedBy", r.get("finance_approved_by"));
            b.put("financeApprovedAt", r.get("finance_approved_at"));
            b.put("dispatchedAt", r.get("dispatched_at"));
            b.put("paidAt", r.get("paid_at"));
            b.put("createdAt", r.get("created_at"));
            batches.add(b);

            countByStatus.merge(status, 1, Integer::sum);
            amountByStatus.merge(status, amount, BigDecimal::add);
            batchTotal = batchTotal.add(amount);
            if ("PAID".equals(status)) paidAmount = paidAmount.add(amount);
            if (IN_TRANSIT_BATCH_STATUSES.contains(status)) inTransitAmount = inTransitAmount.add(amount);
            if (PENDING_BATCH_STATUSES.contains(status)) pendingAmount = pendingAmount.add(amount);
            if ("PENDING_FINANCE".equals(status)) pendingFinanceBatches++;
        }
        Map<String, Object> byStatus = new LinkedHashMap<>();
        for (String s : BATCH_STATUSES) {
            Map<String, Object> st = new LinkedHashMap<>();
            st.put("count", countByStatus.getOrDefault(s, 0));
            st.put("amount", amountByStatus.getOrDefault(s, BigDecimal.ZERO));
            byStatus.put(s, st);
        }
        Map<String, Object> batchSummary = new LinkedHashMap<>();
        batchSummary.put("count", batches.size());
        batchSummary.put("totalAmount", batchTotal);
        batchSummary.put("paidAmount", paidAmount);
        batchSummary.put("inTransitAmount", inTransitAmount);
        batchSummary.put("pendingAmount", pendingAmount);
        batchSummary.put("pendingFinanceCount", pendingFinanceBatches);
        batchSummary.put("byStatus", byStatus);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", month);
        result.put("adjustmentCount", longVal(adj.get("adjustment_count")));
        result.put("pendingApprovalCount", longVal(adj.get("pending_count")));
        result.put("pendingFinanceCount", longVal(adj.get("pending_finance_count")));
        result.put("pendingManagementCount", longVal(adj.get("pending_management_count")));
        result.put("approvedCount", longVal(adj.get("approved_count")));
        result.put("rejectedCount", longVal(adj.get("rejected_count")));
        result.put("cancelledCount", longVal(adj.get("cancelled_count")));
        result.put("adjustmentSignedTotal", dec(adj.get("signed_total")));
        result.put("approvedTotalAmount", dec(adj.get("approved_total")));
        result.put("approvedUnpaidCount", longVal(candidates.get("candidate_count")));
        result.put("approvedUnpaidAmount", dec(candidates.get("candidate_amount")));
        result.put("paymentBatchSummary", batchSummary);
        result.put("paymentBatches", batches);
        result.put("definition", "approvedUnpaidAmount 为 APPROVED 且尚未进入任何支付批次（或历史只读 payment_plan_line）的"
                + "调整单按方向汇总（扣款为负）；pendingApprovalCount 覆盖 DRAFT/PENDING/PENDING_FINANCE/PENDING_MANAGEMENT。");
        return result;
    }

    // ------------------------------------------------------------------ ToB 销售绩效

    public Map<String, Object> tobPerformance(String month) {
        Map<String, Object> perf = salesPerformanceService.overview(month, "ADMIN", null, null);
        List<Map<String, Object>> rows = new ArrayList<>();
        Object rawRows = perf == null ? null : perf.get("rows");
        if (rawRows instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> cast = (Map<String, Object>) m;
                    rows.add(cast);
                }
            }
        }
        BigDecimal totalSales = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        BigDecimal totalCollected = BigDecimal.ZERO;
        BigDecimal totalTarget = BigDecimal.ZERO;
        BigDecimal totalBonus = BigDecimal.ZERO;
        BigDecimal totalNetBonus = BigDecimal.ZERO;
        BigDecimal totalClawback = BigDecimal.ZERO;
        int eligibleCount = 0;
        int grossMarginPassCount = 0;
        int finalBonusCount = 0;
        Map<String, Integer> gradeCounts = new LinkedHashMap<>();
        Map<String, BigDecimal> gradeBonus = new LinkedHashMap<>();
        for (String g : GRADES) {
            gradeCounts.put(g, 0);
            gradeBonus.put(g, BigDecimal.ZERO);
        }
        for (Map<String, Object> row : rows) {
            totalSales = totalSales.add(dec(row.get("salesAmount")));
            totalCost = totalCost.add(dec(row.get("costAmount")));
            totalCollected = totalCollected.add(dec(row.get("collected")));
            totalTarget = totalTarget.add(dec(row.get("targetAmount")));
            BigDecimal bonus = dec(row.get("bonusAmount"));
            totalBonus = totalBonus.add(bonus);
            totalNetBonus = totalNetBonus.add(row.get("netAmount") == null ? bonus : dec(row.get("netAmount")));
            totalClawback = totalClawback.add(dec(row.get("clawbackAmount")));
            if (Boolean.TRUE.equals(row.get("eligible"))) eligibleCount++;
            if (Boolean.TRUE.equals(row.get("grossMarginPass"))) grossMarginPassCount++;
            if (Boolean.TRUE.equals(row.get("bonusFinal"))) finalBonusCount++;
            String grade = row.get("bonusGrade") == null ? "B" : String.valueOf(row.get("bonusGrade")).toUpperCase();
            gradeCounts.merge(grade, 1, Integer::sum);
            gradeBonus.merge(grade, bonus, BigDecimal::add);
        }
        BigDecimal grossProfit = totalSales.subtract(totalCost);

        Map<String, Object> returns = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS credit_count, COALESCE(SUM(c.amount), 0) AS credit_total
                FROM fin.credit_note c
                WHERE c.status = 'ISSUED' AND to_char(c.credit_date, 'YYYY-MM') = ?
                """, month);
        Map<String, Object> ledger = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS ledger_count, COALESCE(SUM(l.clawback_amount), 0) AS ledger_amount
                FROM perf.bonus_clawback_ledger l
                WHERE to_char(l.origin_period, 'YYYY-MM') = ? AND l.status NOT IN ('REVIEW','WAIVED')
                """, month);
        Map<String, Object> returnsMap = new LinkedHashMap<>();
        returnsMap.put("creditNoteCount", longVal(returns.get("credit_count")));
        returnsMap.put("creditNoteTotal", dec(returns.get("credit_total")));
        Map<String, Object> ledgerMap = new LinkedHashMap<>();
        ledgerMap.put("count", longVal(ledger.get("ledger_count")));
        ledgerMap.put("amount", dec(ledger.get("ledger_amount")));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("salesAmount", totalSales);
        summary.put("costAmount", totalCost);
        summary.put("grossProfit", grossProfit);
        summary.put("grossMargin", pct(grossProfit, totalSales));
        summary.put("collected", totalCollected);
        summary.put("collectionRate", pct(totalCollected, totalSales));
        summary.put("targetAmount", totalTarget);
        summary.put("achievementRate", pct(totalSales, totalTarget));
        summary.put("bonusAmount", totalBonus);
        summary.put("netBonusAmount", totalNetBonus);
        summary.put("clawbackAmount", totalClawback);
        summary.put("repCount", rows.size());
        summary.put("eligibleCount", eligibleCount);
        summary.put("grossMarginPassCount", grossMarginPassCount);
        summary.put("finalBonusCount", finalBonusCount);
        summary.put("trialBonusCount", rows.size() - finalBonusCount);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", perf == null ? month : perf.getOrDefault("month", month));
        result.put("source", "SalesPerformanceService(ADMIN 全量口径) + fin.credit_note + perf.bonus_clawback_ledger");
        result.put("summary", summary);
        result.put("gradeCounts", gradeCounts);
        result.put("gradeBonus", gradeBonus);
        result.put("returns", returnsMap);
        result.put("clawbackLedger", ledgerMap);
        result.put("rows", rows);
        result.put("clawbacks", perf == null ? List.of() : perf.getOrDefault("clawbacks", List.of()));
        if (perf != null) {
            result.put("scheme", perf.get("scheme"));
            result.put("rule", perf.get("rule"));
            result.put("bonusNote", perf.get("bonusNote"));
        }
        return result;
    }

    // ------------------------------------------------------------------ 工具

    private void add(Map<String, Object> row, String key, BigDecimal delta) {
        row.put(key, dec(row.get(key)).add(delta == null ? BigDecimal.ZERO : delta));
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }

    private long longVal(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return 0L;
        try {
            return Long.parseLong(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private Long longId(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return null;
        try {
            return Long.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }
}
