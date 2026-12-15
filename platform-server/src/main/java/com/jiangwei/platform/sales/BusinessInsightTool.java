package com.jiangwei.platform.sales;

import com.jiangwei.platform.finance.FinanceService;
import com.jiangwei.platform.org.OrgService;
import com.jiangwei.platform.salesperformance.SalesPerformanceService;
import com.jiangwei.platform.supplychain.SupplyChainService;
import com.jiangwei.salesAgent.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 跨域经营工具：财务、销售绩效、供应链、组织。权限在工具内部按 UserContext 角色判断，
 * 不依赖模型“自觉”遵守。
 */
@Component
@RequiredArgsConstructor
public class BusinessInsightTool {

    private final FinanceService financeService;
    private final SalesPerformanceService salesPerformanceService;
    private final SupplyChainService supplyChainService;
    private final OrgService orgService;

    @Tool(description = "查询财务中心摘要：营收、成本、毛利、费用、净利、应收、回款率、预算执行。仅财务/管理层/管理员可用。")
    public String queryFinanceSummary(
            @ToolParam(description = "月份 YYYY-MM，默认 2026-11", required = false) String month) {
        if (!hasAny("FINANCE", "MANAGEMENT", "ADMIN")) {
            return "无权查看财务数据：当前角色不是财务/管理层/管理员。";
        }
        String normalizedMonth = normalizeMonth(month);
        if (normalizedMonth == INVALID_MONTH) {
            return "参数错误：月份格式应为 YYYY-MM，例如 2026-11。";
        }
        Map<String, Object> d;
        try {
            d = financeService.overview(normalizedMonth);
        } catch (Exception e) {
            return "查询财务数据失败，请稍后重试。";
        }
        return "【财务中心 " + d.get("month") + "】\n" +
                "营收：" + d.get("revenue") + "，成本：" + d.get("cost") + "，毛利：" + d.get("grossProfit") + "\n" +
                "毛利率：" + d.get("grossMargin") + "%，费用：" + d.get("expenseTotal") + "，净利：" + d.get("netProfit") + "\n" +
                "应收：" + d.get("receivable") + "，逾期：" + d.get("overdue") + "，回款率：" + d.get("collectionRate") + "%\n" +
                "预算执行：" + d.get("budgetExecution") + "%";
    }

    @Tool(description = "查询 ToB 销售绩效：销售额、目标、达成率、回款率、毛利率、评分、评级、奖金试算。销售角色只能看授权数据，管理层/管理员可看全部。")
    public String querySalesPerformance(
            @ToolParam(description = "月份 YYYY-MM，默认 2026-11", required = false) String month) {
        if (!hasAny("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR", "MANAGEMENT", "ADMIN")) {
            return "无权查看销售绩效：当前角色不是销售/管理层/管理员。";
        }
        UserContext.UserInfo principal = UserContext.get();
        if (principal == null) return "缺少用户身份，无法查看销售绩效。";
        if ("SALES_REP".equals(principal.role()) && principal.repId() == null) {
            return "无权查看销售绩效：销售专员缺少本人销售员归属，拒绝访问全量数据。";
        }
        if ("SALES_MANAGER".equals(principal.role()) && principal.regionId() == null) {
            return "无权查看销售绩效：区域经理缺少大区归属，拒绝访问全量数据。";
        }
        String normalizedMonth = normalizeMonth(month);
        if (normalizedMonth == INVALID_MONTH) {
            return "参数错误：月份格式应为 YYYY-MM，例如 2026-11。";
        }
        Map<String, Object> d;
        try {
            d = salesPerformanceService.overview(normalizedMonth, principal.role(),
                    principal.repId(), principal.regionId());
        } catch (Exception e) {
            return "查询销售绩效失败，请稍后重试。";
        }
        return "【销售绩效 " + d.get("month") + "】" + d.get("summary") + "\n" +
                "明细已按评分排序，可在销售绩效页面查看；奖金为试算值，审批后进入财务工资调整。";
    }

    @Tool(description = "查询供应链摘要：库存价值、近效期批次、低库存、未结采购单、过期资质、补货建议和召回任务。仅供应链/管理层/管理员可用。")
    public String querySupplyChainSummary() {
        if (!hasAny("SUPPLY_CHAIN", "MANAGEMENT", "ADMIN")) {
            return "无权查看供应链数据：当前角色不是供应链/管理层/管理员。";
        }
        Map<String, Object> d;
        try {
            d = supplyChainService.overview();
        } catch (Exception e) {
            return "查询供应链数据失败，请稍后重试。";
        }
        return "【供应链】\n" +
                "库存价值：" + d.get("inventoryValue") + "，近效期批次：" + d.get("nearExpiryCount") + "\n" +
                "低库存产品：" + d.get("lowStockCount") + "，未结采购单：" + d.get("openPoCount") + "\n" +
                "过期资质：" + d.get("expiredQualificationCount") + "，供应商均分：" + d.get("supplierAvgScore") + "\n" +
                "补货建议：" + ((java.util.List<?>) d.get("replenishment")).size() + " 条，召回任务：" +
                ((java.util.List<?>) d.get("recalls")).size() + " 条。";
    }

    @Tool(description = "查询组织与员工摘要：公司、大区、部门、岗位、职称、员工数量。全员可读受限组织信息。")
    public String queryOrganizationSummary() {
        if (!hasAny("ADMIN", "MANAGEMENT", "FINANCE", "SUPPLY_CHAIN", "SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR", "MEMBER")) {
            return "无权查看组织数据。";
        }
        Map<String, Object> d;
        try {
            d = orgService.overview();
        } catch (Exception e) {
            return "查询组织数据失败，请稍后重试。";
        }
        return "【组织】" + d.get("counts");
    }

    private static final String INVALID_MONTH = "__INVALID__";

    private String normalizeMonth(String month) {
        if (month == null || month.isBlank()) return null;
        String trimmed = month.trim();
        if (!trimmed.matches("^\\d{4}-(0[1-9]|1[0-2])$")) return INVALID_MONTH;
        return trimmed;
    }

    private boolean hasAny(String... roles) {
        UserContext.UserInfo principal = UserContext.get();
        if (principal == null || principal.role() == null) return false;
        for (String role : roles) {
            if (role.equals(principal.role())) return true;
        }
        return false;
    }
}
