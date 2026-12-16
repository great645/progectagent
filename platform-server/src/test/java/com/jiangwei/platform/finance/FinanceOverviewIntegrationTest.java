package com.jiangwei.platform.finance;

import com.jiangwei.platform.PlatformApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 财务总览 v2 只读集成校验：真实 PostgreSQL/Flyway 库上验证聚合 SQL 可执行且与既有损益口径勾稽。
 * 不依赖固定演示金额，只断言结构与勾稽关系。
 */
@SpringBootTest(classes = PlatformApplication.class)
@DisplayName("财务总览 v2 真实库聚合勾稽")
class FinanceOverviewIntegrationTest {

    @Autowired
    private FinanceService financeService;

    @Test
    @SuppressWarnings("unchecked")
    void overviewV2AggregatesReconcileWithPnlAndExposeAllSections() {
        Map<String, Object> data = financeService.overview("2026-11");

        assertThat(data.get("month")).isEqualTo("2026-11");
        // 既有字段仍在
        assertThat(data).containsKeys("revenue", "cost", "grossProfit", "netProfit", "receivable",
                "overdue", "budgetExecutions", "invoices", "payrollAdjustments", "paymentPlans", "apPayables");

        // 责任中心：每个中心 + 未分配
        List<Map<String, Object>> centers = (List<Map<String, Object>>) data.get("byResponsibilityCenter");
        assertThat(centers).isNotEmpty();
        Map<String, Object> unassigned = centers.stream()
                .filter(r -> "UNASSIGNED".equals(r.get("code"))).findFirst().orElseThrow();
        assertThat(unassigned.get("apNote")).isNotNull();

        BigDecimal centerRevenue = centers.stream().map(r -> dec(r.get("revenue")))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal centerCost = centers.stream().map(r -> dec(r.get("cost")))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal centerExpense = centers.stream().map(r -> dec(r.get("expense")))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(centerRevenue).isEqualByComparingTo(dec(data.get("revenue")));
        assertThat(centerCost).isEqualByComparingTo(dec(data.get("cost")));
        assertThat(centerExpense).isEqualByComparingTo(dec(data.get("approvedExpenseTotal")));

        Map<String, Object> profitSummary = (Map<String, Object>) data.get("profitCenterSummary");
        Map<String, Object> costSummary = (Map<String, Object>) data.get("costCenterSummary");
        long profitRows = centers.stream().filter(r -> "PROFIT_CENTER".equals(r.get("centerType"))).count();
        long costRows = centers.stream().filter(r -> "COST_CENTER".equals(r.get("centerType"))).count();
        assertThat(((Number) profitSummary.get("centerCount")).longValue()).isEqualTo(profitRows);
        assertThat(((Number) costSummary.get("centerCount")).longValue()).isEqualTo(costRows);
        assertThat(dec(profitSummary.get("revenue")))
                .isEqualByComparingTo(centers.stream().filter(r -> "PROFIT_CENTER".equals(r.get("centerType")))
                        .map(r -> dec(r.get("revenue"))).reduce(BigDecimal.ZERO, BigDecimal::add));

        // AR / AP
        Map<String, Object> ar = (Map<String, Object>) data.get("arSummary");
        assertThat(ar).containsKeys("total", "overdue", "aging", "overdueCount", "openCount",
                "monthReceivable", "collectionRate");
        assertThat(ar.get("asOf")).isNotNull();
        assertThat(ar.get("aging")).isInstanceOf(List.class);
        Map<String, Object> ap = (Map<String, Object>) data.get("apSummary");
        assertThat(ap).containsKeys("total", "paid", "unpaid", "overdue", "payableCount", "nextDueDate");
        assertThat(dec(unassigned.get("ap"))).isEqualByComparingTo(dec(ap.get("unpaid")));

        // 工资调整 / 支付批次
        Map<String, Object> payroll = (Map<String, Object>) data.get("payrollSummary");
        assertThat(payroll).containsKeys("adjustmentCount", "pendingApprovalCount", "approvedUnpaidCount",
                "approvedUnpaidAmount", "paymentBatchSummary", "paymentBatches");
        Map<String, Object> batchSummary = (Map<String, Object>) payroll.get("paymentBatchSummary");
        assertThat(((Number) batchSummary.get("count")).intValue())
                .isEqualTo(((List<?>) payroll.get("paymentBatches")).size());
        assertThat(batchSummary.get("byStatus")).isNotNull();

        // ToB 销售绩效汇总
        Map<String, Object> tob = (Map<String, Object>) data.get("tobPerformance");
        assertThat(tob).containsKeys("summary", "gradeCounts", "returns", "clawbackLedger", "rows");
        Map<String, Object> tobSummary = (Map<String, Object>) tob.get("summary");
        assertThat(((Number) tobSummary.get("repCount")).intValue())
                .isEqualTo(((List<?>) tob.get("rows")).size());

        // 单独只读接口复用同一聚合
        Map<String, Object> separate = financeService.tobPerformance("2026-11");
        assertThat(((Number) ((Map<String, Object>) separate.get("summary")).get("repCount")).intValue())
                .isEqualTo(((List<?>) separate.get("rows")).size());
    }

    private static BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
