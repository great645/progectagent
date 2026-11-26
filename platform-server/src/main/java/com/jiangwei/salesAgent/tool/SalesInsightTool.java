package com.jiangwei.salesAgent.tool;

import com.jiangwei.salesAgent.service.SalesInsightService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 新版销售分析工具：围绕六项指标、趋势、排名、异常归因和图表设计。
 *
 * <p>与旧工具相比：
 * 1. 指标口径统一为销售额、订单量、客单价、毛利率、退货率、目标达成率；
 * 2. 支持区域、产品、销售员三种维度；
 * 3. 诊断输出包含贡献度分解和事件知识库匹配；
 * 4. 工具只取数，不修改数据；权限由 SalesQueryService 统一过滤。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SalesInsightTool {

    private final SalesInsightService insightService;

    @Tool(description = """
            查询指定周期的六项核心指标，并自动与上一个等长周期对比。
            六项指标：销售额、订单量、客单价、毛利率、退货率、目标达成率。
            适用于：本月/某月经营情况、销售额多少、订单量、客单价、毛利率、退货率、目标完成率、
            同比环比概览、某大区或某产品的整体表现。
            日期格式 yyyy-MM-dd，包含首尾两天。
            """)
    public String queryMetrics(
            @ToolParam(description = "开始日期，yyyy-MM-dd") String startDate,
            @ToolParam(description = "结束日期，yyyy-MM-dd") String endDate,
            @ToolParam(description = "大区名称，如 华东区；不传则按当前用户权限范围", required = false) String regionName,
            @ToolParam(description = "产品名称关键字，如 手机；不传则不按产品过滤", required = false) String productName,
            @ToolParam(description = "销售员ID；仅区域经理/总监可指定，专员会被强制为本人", required = false) Long repId) {
        try {
            LocalDate start = LocalDate.parse(startDate);
            LocalDate end = LocalDate.parse(endDate);
            var c = insightService.compareMetrics(start, end, regionName, productName, repId);
            var m = c.current();
            var p = c.previous();
            return String.format("""
                    【六项指标】%s ~ %s%s%s
                    - 销售额：%s（上期 %s，变化 %s%%）
                    - 订单量：%d 单（上期 %d 单，变化 %s%%）
                    - 客单价：%s
                    - 毛利率：%s%%
                    - 退货率：%s%%
                    - 目标达成率：%s
                    口径：销售额/毛利只统计 COMPLETED；退货率 = REFUNDED / (COMPLETED + REFUNDED)。
                    """,
                    start, end,
                    regionName == null || regionName.isBlank() ? "" : "，" + regionName,
                    productName == null || productName.isBlank() ? "" : "，" + productName,
                    money(m.salesAmount()), money(p.salesAmount()), pct(c.salesGrowth()),
                    m.completedOrders(), p.completedOrders(), pct(c.orderGrowth()),
                    money(m.avgOrderValue()), pct(m.grossMargin()), pct(m.refundRate()),
                    m.targetAchievement() == null ? "N/A（目标按大区维护）"
                            : pct(m.targetAchievement()) + "%（目标 " + money(m.targetAmount()) + "）");
        } catch (Exception e) {
            log.warn("queryMetrics 失败", e);
            return "查询指标失败：" + e.getMessage();
        }
    }

    @Tool(description = """
            按大区、销售员或产品做排名。适用于：Top N、哪个大区最好、销售冠军、
            畅销/滞销产品、区域对比、销售员业绩排名。
            dimension 取值：REGION / REP / PRODUCT；metric 取值：SALES / ORDERS / GROSS_MARGIN / REFUND_RATE。
            """)
    public String rankSales(
            @ToolParam(description = "排名维度：REGION / REP / PRODUCT") String dimension,
            @ToolParam(description = "排序指标：SALES / ORDERS / GROSS_MARGIN / REFUND_RATE", required = false) String metric,
            @ToolParam(description = "开始日期，yyyy-MM-dd") String startDate,
            @ToolParam(description = "结束日期，yyyy-MM-dd") String endDate,
            @ToolParam(description = "大区名称；不传则按权限范围", required = false) String regionName,
            @ToolParam(description = "返回前 N 名，默认 5，最大 20", required = false) Integer topN) {
        try {
            List<SalesInsightService.RankRow> rows = insightService.rank(
                    dimension, metric, LocalDate.parse(startDate), LocalDate.parse(endDate),
                    regionName, null, topN == null ? 5 : topN);
            if (rows.isEmpty()) return "当前条件下没有排名数据";
            StringBuilder sb = new StringBuilder("【" + dimensionLabel(dimension) + "排名｜"
                    + metricLabel(metric) + "】" + startDate + " ~ " + endDate + "\n");
            int i = 1;
            for (SalesInsightService.RankRow r : rows) {
                sb.append(String.format("%d. %s：销售额 %s，订单 %d，毛利率 %s%%，退货率 %s%%%n",
                        i++, r.name(), money(r.salesAmount()), r.orders(),
                        pct(r.grossMargin()), pct(r.refundRate())));
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("rankSales 失败", e);
            return "排名查询失败：" + e.getMessage();
        }
    }

    @Tool(description = """
            查询按月粒度的销售趋势。适用于：近几个月趋势、月度变化、画趋势图前的数据。
            返回每月销售额、订单量、客单价、毛利率、退货率。
            """)
    public String analyzeTrend(
            @ToolParam(description = "开始日期，yyyy-MM-dd") String startDate,
            @ToolParam(description = "结束日期，yyyy-MM-dd") String endDate,
            @ToolParam(description = "大区名称；不传则按权限范围", required = false) String regionName,
            @ToolParam(description = "产品名称关键字；不传则全部产品", required = false) String productName) {
        try {
            List<SalesInsightService.TrendPoint> points = insightService.trend(
                    LocalDate.parse(startDate), LocalDate.parse(endDate), regionName, productName, null);
            if (points.isEmpty()) return "当前条件下没有趋势数据";
            return "【月度趋势】" + startDate + " ~ " + endDate + "\n" +
                    points.stream().map(p -> String.format(
                            "%s：销售额 %s，订单 %d，客单价 %s，毛利率 %s%%，退货率 %s%%",
                            p.month(), money(p.salesAmount()), p.orders(),
                            money(p.avgOrderValue()), pct(p.grossMargin()), pct(p.refundRate())))
                            .collect(Collectors.joining("\n"));
        } catch (Exception e) {
            log.warn("analyzeTrend 失败", e);
            return "趋势查询失败：" + e.getMessage();
        }
    }

    @Tool(description = """
            诊断指定周期的销售异常并做归因。适用于：为什么下滑、异常分析、退货异常、滞销、
            目标没完成、哪个区域/产品拖累。
            输出包括：指标异常、贡献度分解、匹配到的促销/节假日/调价/断供/政策事件。
            结论必须区分“外部事件扰动”和“真实经营异常”。
            """)
    public String diagnoseAnomaly(
            @ToolParam(description = "开始日期，yyyy-MM-dd") String startDate,
            @ToolParam(description = "结束日期，yyyy-MM-dd") String endDate,
            @ToolParam(description = "大区名称；不传则按权限范围", required = false) String regionName) {
        try {
            SalesInsightService.Diagnosis d = insightService.diagnose(
                    LocalDate.parse(startDate), LocalDate.parse(endDate), regionName);
            StringBuilder sb = new StringBuilder();
            sb.append("【诊断摘要】").append(d.summary()).append("\n");
            sb.append("【异常发现】\n");
            d.findings().forEach(f -> sb.append("- ").append(f).append("\n"));
            if (!d.contributions().isEmpty()) {
                sb.append("【贡献度分解】\n");
                d.contributions().forEach(c -> sb.append("- ").append(c).append("\n"));
            }
            if (!d.events().isEmpty()) {
                sb.append("【事件知识库匹配】\n");
                d.events().forEach(e -> sb.append("- ").append(e).append("\n"));
                sb.append("判断提示：命中事件只能标记为“外部扰动候选”，仍需结合贡献度和文档证据确认。\n");
            } else {
                sb.append("【事件知识库匹配】未匹配到已知事件，按真实经营异常继续下钻。\n");
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("diagnoseAnomaly 失败", e);
            return "异常诊断失败：" + e.getMessage();
        }
    }

    @Tool(description = """
            生成 ECharts 图表数据。适用于：画图、柱状图、折线图、饼图、趋势图、排名图。
            chartType：LINE / BAR / PIE；dimension：REGION / REP / PRODUCT（LINE 可忽略）；
            metric：SALES / ORDERS / GROSS_MARGIN / REFUND_RATE。
            返回 CHART_JSON:...，前端会自动渲染；不要在回答里重复 JSON。
            """)
    public String generateSalesChart(
            @ToolParam(description = "图表类型：LINE / BAR / PIE") String chartType,
            @ToolParam(description = "维度：REGION / REP / PRODUCT；折线图可传 MONTH", required = false) String dimension,
            @ToolParam(description = "指标：SALES / ORDERS / GROSS_MARGIN / REFUND_RATE", required = false) String metric,
            @ToolParam(description = "开始日期，yyyy-MM-dd") String startDate,
            @ToolParam(description = "结束日期，yyyy-MM-dd") String endDate,
            @ToolParam(description = "大区名称；不传则按权限范围", required = false) String regionName,
            @ToolParam(description = "图表标题", required = false) String title) {
        try {
            return insightService.chart(chartType, dimension, metric,
                    LocalDate.parse(startDate), LocalDate.parse(endDate), regionName, title);
        } catch (Exception e) {
            log.warn("generateSalesChart 失败", e);
            return "图表生成失败：" + e.getMessage();
        }
    }

    private static String dimensionLabel(String dimension) {
        return switch (dimension == null ? "" : dimension.toUpperCase()) {
            case "REGION" -> "大区";
            case "REP" -> "销售员";
            case "PRODUCT" -> "产品";
            default -> "对象";
        };
    }

    private static String metricLabel(String metric) {
        return switch (metric == null ? "SALES" : metric.toUpperCase()) {
            case "ORDERS" -> "订单量";
            case "GROSS_MARGIN" -> "毛利率";
            case "REFUND_RATE" -> "退货率";
            default -> "销售额";
        };
    }

    private static String pct(java.math.BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String money(java.math.BigDecimal value) {
        return "¥" + (value == null ? "0.00"
                : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
    }
}
