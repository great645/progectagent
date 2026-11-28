package com.jiangwei.platform.enterprise;

import com.jiangwei.platform.enterprise.EnterpriseDashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 经管 Agent 的跨域工具：财务、供应链、管理层、主数据。
 * 与销售工具分开注册，避免非销售角色误调销售数据。
 */
@Component
@RequiredArgsConstructor
public class EnterpriseInsightTool {

    private final EnterpriseDashboardService service;

    @Tool(description = """
            查询财务中心概览：开票收入、已回款、应收账款、逾期金额、回款率、费用、预算执行、毛利率。
            适用于财务分析、应收账款、回款、预算、费用结构等问题。
            """)
    public String queryFinanceOverview() {
        Map<String, Object> data = service.financeOverview();
        Map<?, ?> m = (Map<?, ?>) data.get("metrics");
        List<?> aging = (List<?>) data.get("aging");
        return "【财务概览】\n" +
                "- 开票收入：" + money(m.get("revenue")) + "\n" +
                "- 已回款：" + money(m.get("collected")) + "，回款率 " + pct(m.get("collectionRate")) + "%\n" +
                "- 应收账款：" + money(m.get("receivable")) + "，逾期 " + money(m.get("overdueAmount")) + "\n" +
                "- 费用：" + money(m.get("expense")) + "，预算执行 " + pct(m.get("budgetExecution")) + "%\n" +
                "- 毛利率：" + pct(m.get("grossMargin")) + "%\n" +
                "- 账龄：" + agingText(aging) + "\n" +
                "口径：开票收入为 2026 年累计；应收账款 = 开票金额 - 已回款。";
    }

    @Tool(description = """
            查询供应链中心概览：库存价值、近效期批次、低库存药品、在途采购订单、供应商评分。
            适用于库存、批次、效期、采购、供应商、仓库等问题。
            """)
    public String querySupplyChainOverview() {
        Map<String, Object> data = service.supplyOverview();
        Map<?, ?> m = (Map<?, ?>) data.get("metrics");
        List<?> lowStock = (List<?>) data.get("lowStock");
        StringBuilder low = new StringBuilder();
        for (Object o : lowStock) {
            Map<?, ?> x = (Map<?, ?>) o;
            low.append(x.get("drugName")).append("(").append(x.get("quantity")).append(")、");
        }
        return "【供应链概览】\n" +
                "- 库存价值：" + money(m.get("inventoryValue")) + "\n" +
                "- 近效期批次：" + m.get("nearExpiryCount") + " 批，价值 " + money(m.get("nearExpiryValue")) + "\n" +
                "- 低库存药品：" + m.get("lowStockCount") + " 个" + (low.isEmpty() ? "" : "：" + low) + "\n" +
                "- 在途采购订单：" + m.get("openPurchaseOrders") + " 单\n" +
                "- 供应商平均评分：" + m.get("supplierRating") + "\n" +
                "提示：效期按 2026-11-28 计算，90 天内到期的批次需要优先处理。";
    }

    @Tool(description = """
            查询管理层经营总览：公司收入、应收、5 月销售目标达成、库存、近效期、待审批和风险清单。
            适用于管理层看经营、风险、审批、跨部门决策等问题。
            """)
    public String queryManagementOverview() {
        Map<String, Object> data = service.managementOverview();
        Map<?, ?> m = (Map<?, ?>) data.get("metrics");
        List<?> risks = (List<?>) data.get("risks");
        StringBuilder sb = new StringBuilder("【公司经营总览】\n");
        sb.append("- 开票收入：").append(money(m.get("revenue"))).append("\n");
        sb.append("- 应收账款：").append(money(m.get("receivable")))
                .append("，逾期 ").append(money(m.get("overdueAmount"))).append("\n");
        sb.append("- 5 月销售额：").append(money(m.get("maySales")))
                .append(" / 目标 ").append(money(m.get("mayTarget")))
                .append("，达成率 ").append(pct(m.get("achievement"))).append("%\n");
        sb.append("- 库存价值：").append(money(m.get("inventoryValue")))
                .append("，近效期 ").append(m.get("nearExpiryCount")).append(" 批\n");
        sb.append("- 待审批：").append(m.get("pendingApprovals")).append(" 项\n");
        sb.append("【风险】\n");
        for (Object o : risks) {
            Map<?, ?> r = (Map<?, ?>) o;
            sb.append("- [").append(r.get("level")).append("] ")
                    .append(r.get("title")).append("：").append(r.get("detail")).append("\n");
        }
        return sb.toString();
    }

    @Tool(description = """
            查询主数据统计：药品、客户、供应商、仓库、部门数量和数据质量。
            适用于主数据、数据治理、客户/药品档案数量等问题。
            """)
    public String queryMasterDataSummary() {
        Map<String, Object> data = service.masterDataSummary();
        Map<?, ?> counts = (Map<?, ?>) data.get("counts");
        return "【主数据概况】\n" +
                "- 药品：" + counts.get("drugs") + " 个\n" +
                "- 客户：" + counts.get("customers") + " 个\n" +
                "- 供应商：" + counts.get("suppliers") + " 个\n" +
                "- 仓库：" + counts.get("warehouses") + " 个\n" +
                "- 部门：" + counts.get("departments") + " 个\n" +
                "- 数据质量：" + data.get("qualityScore") + "%\n" +
                "主数据口径：药品来自 sales.product，客户/供应商/仓库/部门来自 public.md_* 表。";
    }

    private static String agingText(List<?> aging) {
        StringBuilder sb = new StringBuilder();
        for (Object o : aging) {
            Map<?, ?> x = (Map<?, ?>) o;
            if (x.get("amount") instanceof Number n && n.doubleValue() > 0) {
                sb.append(x.get("bucket")).append(" ").append(money(n)).append("；");
            }
        }
        return sb.isEmpty() ? "无未回款" : sb.toString();
    }

    private static String money(Object v) {
        if (v == null) return "¥0";
        return "¥" + new java.math.BigDecimal(v.toString()).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static String pct(Object v) {
        if (v == null) return "0.00";
        return new java.math.BigDecimal(v.toString()).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
