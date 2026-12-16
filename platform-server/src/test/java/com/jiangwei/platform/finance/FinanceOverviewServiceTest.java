package com.jiangwei.platform.finance;

import com.jiangwei.platform.salesperformance.SalesPerformanceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("FinanceOverviewService 财务总览 v2 聚合（责任中心/AR/AP/预算/工资/ToB绩效）")
class FinanceOverviewServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private SalesPerformanceService salesPerformanceService;
    @InjectMocks
    private FinanceOverviewService service;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static Map<String, Object> center(long id, String code, String name, String type, String manager,
                                               long deptId, String deptCode, String deptName) {
        return row("id", id, "code", code, "name", name, "center_type", type, "manager", manager,
                "department_id", deptId, "status", "ACTIVE",
                "department_code", deptCode, "department_name", deptName);
    }

    private static void assertAmount(String expected, Object actual) {
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual),
                () -> "expected " + expected + " but was " + actual);
    }

    @Test
    void centerReportAttributesByProfitCenterAndDepartmentAndKeepsUnassigned() {
        when(jdbcTemplate.queryForList(contains("FROM fin.responsibility_center rc")))
                .thenReturn(List.of(
                        center(1L, "CC-FIN", "财务共享中心", "COST_CENTER", "陈静", 1L, "FIN", "财务中心"),
                        center(2L, "PC-EAST", "华东销售利润中心", "PROFIT_CENTER", "李明", 2L, "SLS", "销售中心"),
                        center(3L, "PC-SOUTH", "华南销售利润中心", "PROFIT_CENTER", "陈强", 2L, "SLS", "销售中心"),
                        center(4L, "PC-NORTH", "华北销售利润中心", "PROFIT_CENTER", "孙磊", 2L, "SLS", "销售中心")));
        // 收入/成本：中心 1/2 有映射，NULL 与未知 99 均未分配
        when(jdbcTemplate.queryForList(contains("COALESCE(SUM(i.cost_amount), 0) AS cost"), any(Object[].class)))
                .thenReturn(List.of(
                        row("profit_center_id", 1L, "revenue", bd("300"), "cost", bd("180"), "invoice_count", 2L),
                        row("profit_center_id", 2L, "revenue", bd("200"), "cost", bd("120"), "invoice_count", 1L),
                        row("profit_center_id", null, "revenue", bd("50"), "cost", bd("30"), "invoice_count", 1L),
                        row("profit_center_id", 99L, "revenue", bd("10"), "cost", bd("5"), "invoice_count", 1L)));
        // 当月贷项：中心 1 与未分配
        when(jdbcTemplate.queryForList(contains("to_char(c.credit_date, 'YYYY-MM') = ?"), any(Object[].class)))
                .thenReturn(List.of(
                        row("profit_center_id", 1L, "period_credit_note", bd("20")),
                        row("profit_center_id", null, "period_credit_note", bd("5"))));
        // APPROVED 费用：FIN 唯一映射 CC-FIN；SLS 一部门三中心→未分配；SCM 无中心；RND 无部门
        when(jdbcTemplate.queryForList(contains("GROUP BY e.department_code, d.id"), any(Object[].class)))
                .thenReturn(List.of(
                        row("department_code", "FIN", "department_id", 1L, "amount", bd("100"), "expense_count", 1L),
                        row("department_code", "SLS", "department_id", 2L, "amount", bd("60"), "expense_count", 1L),
                        row("department_code", "SCM", "department_id", 3L, "amount", bd("40"), "expense_count", 1L),
                        row("department_code", "RND", "department_id", null, "amount", bd("10"), "expense_count", 1L)));
        // 预算：FIN 唯一映射；SLS 多中心、SCM 无中心→未分配
        when(jdbcTemplate.queryForList(contains("FROM public.fin_budget b"), any(Object[].class)))
                .thenReturn(List.of(
                        row("department_code", "FIN", "category", "OFFICE", "budget_amount", bd("150"),
                                "department_id", 1L, "actual_amount", bd("100")),
                        row("department_code", "SLS", "category", "TRAVEL", "budget_amount", bd("80"),
                                "department_id", 2L, "actual_amount", bd("30")),
                        row("department_code", "SCM", "category", "LOGISTICS", "budget_amount", bd("70"),
                                "department_id", 3L, "actual_amount", bd("20"))));
        when(jdbcTemplate.queryForList(contains("AS ar_open")))
                .thenReturn(List.of(
                        row("profit_center_id", 1L, "ar_open", bd("500")),
                        row("profit_center_id", 2L, "ar_open", bd("300")),
                        row("profit_center_id", null, "ar_open", bd("100")),
                        row("profit_center_id", 99L, "ar_open", bd("50"))));
        when(jdbcTemplate.queryForList(contains("AS open_credit_note")))
                .thenReturn(List.of(
                        row("profit_center_id", 1L, "open_credit_note", bd("50")),
                        row("profit_center_id", null, "open_credit_note", bd("10"))));
        // AP 无中心字段：全部未付计入未分配
        when(jdbcTemplate.queryForMap(contains("FROM fin.ap_payable a")))
                .thenReturn(row("total_amount", bd("1000"), "paid_amount", bd("100"), "unpaid_amount", bd("900"),
                        "overdue_amount", bd("800"), "open_count", 3L, "overdue_count", 2L,
                        "payable_count", 3L, "next_due_date", null));

        FinanceOverviewService.CenterReport report = service.centerReport("2026-11");

        assertEquals(5, report.byResponsibilityCenter().size());
        Map<String, Map<String, Object>> byCode = report.byResponsibilityCenter().stream()
                .collect(Collectors.toMap(r -> String.valueOf(r.get("code")), Function.identity()));

        Map<String, Object> cost = byCode.get("CC-FIN");
        assertEquals("COST_CENTER", cost.get("centerType"));
        assertEquals("COST_CENTER", cost.get("type"));
        assertEquals("陈静", cost.get("manager"));
        assertEquals("FIN", cost.get("departmentCode"));
        assertEquals("财务中心", cost.get("department"));
        assertAmount("300", cost.get("invoiceRevenue"));
        assertAmount("20", cost.get("creditNote"));
        assertAmount("280", cost.get("revenue"));
        assertAmount("180", cost.get("cost"));
        assertAmount("100", cost.get("grossProfit"));
        assertAmount("35.71", cost.get("grossMargin"));
        assertAmount("100", cost.get("expense"));
        assertAmount("150", cost.get("budget"));
        assertAmount("100", cost.get("actualBudget"));
        assertAmount("66.67", cost.get("actualBudgetExecution"));
        assertAmount("450", cost.get("ar"));
        assertAmount("0", cost.get("ap"));
        assertEquals(2L, cost.get("invoiceCount"));

        Map<String, Object> profit = byCode.get("PC-EAST");
        assertAmount("200", profit.get("revenue"));
        assertAmount("120", profit.get("cost"));
        assertAmount("80", profit.get("grossProfit"));
        assertAmount("40.00", profit.get("grossMargin"));
        // SLS 部门对应 3 个利润中心：费用/预算不编造分摊，进入未分配
        assertAmount("0", profit.get("expense"));
        assertAmount("0", profit.get("budget"));
        assertAmount("0", profit.get("actualBudget"));
        assertNull(profit.get("actualBudgetExecution"));
        assertAmount("300", profit.get("ar"));
        assertAmount("0", profit.get("ap"));

        Map<String, Object> unassigned = byCode.get("UNASSIGNED");
        assertNotNull(unassigned);
        assertAmount("60", unassigned.get("invoiceRevenue"));
        assertAmount("5", unassigned.get("creditNote"));
        assertAmount("55", unassigned.get("revenue"));
        assertAmount("35", unassigned.get("cost"));
        assertAmount("20", unassigned.get("grossProfit"));
        assertAmount("110", unassigned.get("expense"));
        assertAmount("150", unassigned.get("budget"));
        assertAmount("50", unassigned.get("actualBudget"));
        assertAmount("33.33", unassigned.get("actualBudgetExecution"));
        assertAmount("140", unassigned.get("ar"));
        assertAmount("900", unassigned.get("ap"));
        assertEquals(3, ((List<?>) unassigned.get("expenseBreakdown")).size());
        assertEquals(2, ((List<?>) unassigned.get("budgetBreakdown")).size());
        assertTrue(String.valueOf(unassigned.get("apNote")).contains("未分配"));

        // 利润中心汇总：3 个利润中心，合计收入 200 / 应收 300；不含未分配
        Map<String, Object> profitSummary = report.profitCenterSummary();
        assertEquals("PROFIT_CENTER", profitSummary.get("centerType"));
        assertEquals(3, profitSummary.get("centerCount"));
        assertAmount("200", profitSummary.get("revenue"));
        assertAmount("120", profitSummary.get("cost"));
        assertAmount("80", profitSummary.get("grossProfit"));
        assertAmount("40.00", profitSummary.get("grossMargin"));
        assertAmount("0", profitSummary.get("expense"));
        assertAmount("300", profitSummary.get("ar"));
        assertAmount("0", profitSummary.get("budget"));
        assertNull(profitSummary.get("actualBudgetExecution"));
        assertEquals(3, ((List<?>) profitSummary.get("centers")).size());

        // 成本中心汇总：仅 CC-FIN
        Map<String, Object> costSummary = report.costCenterSummary();
        assertEquals("COST_CENTER", costSummary.get("centerType"));
        assertEquals(1, costSummary.get("centerCount"));
        assertAmount("280", costSummary.get("revenue"));
        assertAmount("100", costSummary.get("grossProfit"));
        assertAmount("100", costSummary.get("expense"));
        assertAmount("450", costSummary.get("ar"));
        assertAmount("150", costSummary.get("budget"));
        assertAmount("100", costSummary.get("actualBudget"));
        assertAmount("66.67", costSummary.get("actualBudgetExecution"));
        assertEquals(1, ((List<?>) costSummary.get("centers")).size());

        assertEquals(4, report.notes().size());
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("profit_center_id")));
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("未分配")));
    }

    @Test
    void arSummaryAggregatesOpenOverdueAgingAndMonthlyCollection() {
        when(jdbcTemplate.queryForMap(contains("AS overdue_amount")))
                .thenReturn(row("open_amount", bd("1000"), "overdue_amount", bd("400"),
                        "open_count", 4L, "overdue_count", 2L, "invoice_count", 10L));
        when(jdbcTemplate.queryForMap(contains("COUNT(*) AS credit_count")))
                .thenReturn(row("credit_total", bd("50"), "credit_count", 2L));
        when(jdbcTemplate.queryForMap(contains("to_char(i.issue_date, 'YYYY-MM') = ?"), any(Object[].class)))
                .thenReturn(row("revenue", bd("800"), "collected", bd("600"), "open_amount", bd("200")));
        when(jdbcTemplate.queryForMap(contains("to_char(c.credit_date, 'YYYY-MM') = ?"), any(Object[].class)))
                .thenReturn(row("credit_total", bd("30")));
        when(jdbcTemplate.queryForList(contains("SELECT bucket, COUNT(*) AS cnt")))
                .thenReturn(List.of(
                        row("bucket", "未到期", "cnt", 2L, "amount", bd("300")),
                        row("bucket", "1-30天", "cnt", 1L, "amount", bd("200"))));

        Map<String, Object> ar = service.arSummary("2026-11");

        assertEquals("2026-11", ar.get("month"));
        assertAmount("950", ar.get("total"));
        assertAmount("1000", ar.get("invoiceOpenAmount"));
        assertAmount("50", ar.get("issuedCreditNoteTotal"));
        assertEquals(2L, ar.get("issuedCreditNoteCount"));
        assertAmount("400", ar.get("overdue"));
        assertEquals(2L, ar.get("overdueCount"));
        assertEquals(4L, ar.get("openCount"));
        assertAmount("40.00", ar.get("overdueRate"));
        assertAmount("200", ar.get("monthInvoiceOpenAmount"));
        assertAmount("30", ar.get("monthCreditNoteTotal"));
        assertAmount("170", ar.get("monthReceivable"));
        assertAmount("800", ar.get("monthInvoiceRevenue"));
        // 当月净收入 = 发票收入 800 - 贷项 30 = 770，与总览 revenue 口径一致
        assertAmount("770", ar.get("monthRevenue"));
        assertAmount("600", ar.get("monthCollected"));
        assertAmount("77.92", ar.get("collectionRate"));
        assertEquals(2, ((List<?>) ar.get("aging")).size());
        assertNotNull(ar.get("asOf"));
        assertTrue(String.valueOf(ar.get("definition")).contains("ISSUED"));
    }

    @Test
    void apSummaryAggregatesPaidUnpaidOverdueAndNextDueDate() {
        when(jdbcTemplate.queryForMap(contains("FROM fin.ap_payable a")))
                .thenReturn(row("total_amount", bd("1000"), "paid_amount", bd("100"), "unpaid_amount", bd("900"),
                        "overdue_amount", bd("800"), "open_count", 3L, "overdue_count", 2L,
                        "payable_count", 4L, "next_due_date", "2026-10-20"));

        Map<String, Object> ap = service.apSummary();

        assertAmount("1000", ap.get("total"));
        assertAmount("100", ap.get("paid"));
        assertAmount("900", ap.get("unpaid"));
        assertAmount("800", ap.get("overdue"));
        assertAmount("88.89", ap.get("overdueRate"));
        assertEquals(4L, ap.get("payableCount"));
        assertEquals(3L, ap.get("openCount"));
        assertEquals(2L, ap.get("overdueCount"));
        assertEquals("2026-10-20", ap.get("nextDueDate"));
        assertTrue(String.valueOf(ap.get("mappingNote")).contains("未分配"));
    }

    @Test
    void payrollSummaryAggregatesAdjustmentsUnpaidCandidatesAndBatches() {
        when(jdbcTemplate.queryForMap(contains("AS adjustment_count"), any(Object[].class)))
                .thenReturn(row("adjustment_count", 4L, "pending_count", 2L, "pending_finance_count", 1L,
                        "pending_management_count", 1L, "approved_count", 1L, "rejected_count", 1L,
                        "cancelled_count", 0L, "signed_total", bd("900"), "approved_total", bd("600")));
        when(jdbcTemplate.queryForMap(contains("AS candidate_count"), any(Object[].class)))
                .thenReturn(row("candidate_count", 1L, "candidate_amount", bd("600")));
        when(jdbcTemplate.queryForList(contains("FROM fin.payroll_batch b"), any(Object[].class)))
                .thenReturn(List.of(
                        row("id", 2L, "batch_no", "PAYB-202611-000002", "status", "PENDING_FINANCE",
                                "total_amount", bd("120"), "line_count", 1L,
                                "submitted_by", "陈静", "created_at", null),
                        row("id", 1L, "batch_no", "PAYB-202611-000001", "status", "PAID",
                                "total_amount", bd("200"), "line_count", 1L,
                                "finance_approved_by", "陈静", "paid_at", null)));

        Map<String, Object> payroll = service.payrollSummary("2026-11");

        assertEquals("2026-11", payroll.get("month"));
        assertEquals(4L, payroll.get("adjustmentCount"));
        assertEquals(2L, payroll.get("pendingApprovalCount"));
        assertEquals(1L, payroll.get("pendingFinanceCount"));
        assertEquals(1L, payroll.get("pendingManagementCount"));
        assertEquals(1L, payroll.get("approvedCount"));
        assertEquals(1L, payroll.get("rejectedCount"));
        assertEquals(0L, payroll.get("cancelledCount"));
        assertAmount("900", payroll.get("adjustmentSignedTotal"));
        assertAmount("600", payroll.get("approvedTotalAmount"));
        assertEquals(1L, payroll.get("approvedUnpaidCount"));
        assertAmount("600", payroll.get("approvedUnpaidAmount"));
        List<?> batches = (List<?>) payroll.get("paymentBatches");
        assertEquals(2, batches.size());
        Map<?, ?> first = (Map<?, ?>) batches.get(0);
        assertEquals("PAYB-202611-000002", first.get("batchNo"));
        assertAmount("120", first.get("totalAmount"));
        Map<?, ?> batchSummary = (Map<?, ?>) payroll.get("paymentBatchSummary");
        assertEquals(2, batchSummary.get("count"));
        assertAmount("320", batchSummary.get("totalAmount"));
        assertAmount("200", batchSummary.get("paidAmount"));
        assertAmount("120", batchSummary.get("inTransitAmount"));
        assertAmount("120", batchSummary.get("pendingAmount"));
        assertEquals(1, batchSummary.get("pendingFinanceCount"));
        Map<?, ?> byStatus = (Map<?, ?>) batchSummary.get("byStatus");
        assertEquals(1, ((Map<?, ?>) byStatus.get("PAID")).get("count"));
        assertAmount("200", ((Map<?, ?>) byStatus.get("PAID")).get("amount"));
        assertEquals(1, ((Map<?, ?>) byStatus.get("PENDING_FINANCE")).get("count"));
        assertEquals(0, ((Map<?, ?>) byStatus.get("DRAFT")).get("count"));
        assertNotNull(byStatus.get("FAILED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void tobPerformanceAggregatesSalesCollectionMarginReturnsGradesAndBonus() {
        Map<String, Object> perf = new LinkedHashMap<>();
        perf.put("month", "2026-11");
        perf.put("rows", List.of(
                row("repId", 8L, "repName", "张磊", "salesAmount", bd("1000"), "costAmount", bd("600"),
                        "collected", bd("800"), "targetAmount", bd("800"), "bonusAmount", bd("50"),
                        "netAmount", bd("45"), "clawbackAmount", bd("5"), "bonusFinal", true,
                        "eligible", true, "grossMarginPass", true, "bonusGrade", "A"),
                row("repId", 9L, "repName", "李四", "salesAmount", bd("500"), "costAmount", bd("400"),
                        "collected", bd("250"), "targetAmount", bd("500"), "bonusAmount", bd("0"),
                        "netAmount", bd("0"), "clawbackAmount", bd("0"), "bonusFinal", false,
                        "eligible", false, "grossMarginPass", false, "bonusGrade", "B")));
        perf.put("clawbacks", List.of(row("id", 1L, "clawback_amount", bd("5"))));
        perf.put("scheme", row("id", 1L));
        perf.put("rule", row("id", 1L));
        perf.put("bonusNote", "note");
        when(salesPerformanceService.overview("2026-11", "ADMIN", null, null)).thenReturn(perf);
        when(jdbcTemplate.queryForMap(contains("FROM fin.credit_note c"), any(Object[].class)))
                .thenReturn(row("credit_count", 2L, "credit_total", bd("120")));
        when(jdbcTemplate.queryForMap(contains("FROM perf.bonus_clawback_ledger l"), any(Object[].class)))
                .thenReturn(row("ledger_count", 1L, "ledger_amount", bd("5")));

        Map<String, Object> result = service.tobPerformance("2026-11");

        Map<String, Object> summary = (Map<String, Object>) result.get("summary");
        assertAmount("1500", summary.get("salesAmount"));
        assertAmount("1000", summary.get("costAmount"));
        assertAmount("500", summary.get("grossProfit"));
        assertAmount("33.33", summary.get("grossMargin"));
        assertAmount("1050", summary.get("collected"));
        assertAmount("70.00", summary.get("collectionRate"));
        assertAmount("1300", summary.get("targetAmount"));
        assertAmount("115.38", summary.get("achievementRate"));
        assertAmount("50", summary.get("bonusAmount"));
        assertAmount("45", summary.get("netBonusAmount"));
        assertAmount("5", summary.get("clawbackAmount"));
        assertEquals(2, summary.get("repCount"));
        assertEquals(1, summary.get("eligibleCount"));
        assertEquals(1, summary.get("grossMarginPassCount"));
        assertEquals(1, summary.get("finalBonusCount"));
        assertEquals(1, summary.get("trialBonusCount"));

        Map<String, Integer> gradeCounts = (Map<String, Integer>) result.get("gradeCounts");
        assertEquals(0, gradeCounts.get("S"));
        assertEquals(1, gradeCounts.get("A"));
        assertEquals(1, gradeCounts.get("B"));
        assertEquals(0, gradeCounts.get("C"));
        assertEquals(0, gradeCounts.get("D"));
        Map<String, BigDecimal> gradeBonus = (Map<String, BigDecimal>) result.get("gradeBonus");
        assertAmount("50", gradeBonus.get("A"));
        assertAmount("0", gradeBonus.get("B"));

        Map<String, Object> returns = (Map<String, Object>) result.get("returns");
        assertEquals(2L, returns.get("creditNoteCount"));
        assertAmount("120", returns.get("creditNoteTotal"));
        Map<String, Object> ledger = (Map<String, Object>) result.get("clawbackLedger");
        assertEquals(1L, ledger.get("count"));
        assertAmount("5", ledger.get("amount"));
        assertEquals(2, ((List<?>) result.get("rows")).size());
        assertEquals(1, ((List<?>) result.get("clawbacks")).size());
        assertEquals("note", result.get("bonusNote"));
        assertTrue(String.valueOf(result.get("source")).contains("SalesPerformanceService"));
        assertEquals("2026-11", result.get("month"));
    }
}
