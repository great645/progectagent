package com.jiangwei.salesAgent.tool;

import com.jiangwei.salesAgent.security.UserContext;
import com.jiangwei.salesAgent.service.SalesInsightService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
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

    private static final Set<String> SALES_ROLES = Set.of("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");
    private static final Set<String> RANK_DIMENSIONS = Set.of("REGION", "REP", "PRODUCT");
    private static final Set<String> METRICS = Set.of("SALES", "ORDERS", "GROSS_MARGIN", "REFUND_RATE");
    private static final Set<String> CHART_TYPES = Set.of("LINE", "BAR", "PIE");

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
        String denied = denyReason();
        if (denied != null) return denied;
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(startDate);
            end = LocalDate.parse(endDate);
            if (start.isAfter(end)) return "参数错误：开始日期不能晚于结束日期。";
        } catch (Exception e) {
            return "参数错误：日期格式应为 yyyy-MM-dd。";
        }
        UserContext.UserInfo principal = UserContext.get();
        String scopedRegion = scopedRegionName(principal, regionName);
        Long scopedRepId = "SALES_DIRECTOR".equals(principal.role()) ? repId : null;
        try {
            var c = insightService.compareMetrics(start, end, scopedRegion, productName, scopedRepId);
            var m = c.current();
            var p = c.previous();
            return withHint(String.format("""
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
                            : pct(m.targetAchievement()) + "%（目标 " + money(m.targetAmount()) + "）"));
        } catch (Exception e) {
            log.warn("queryMetrics 失败", e);
            return "查询指标失败，请稍后重试。";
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
        String denied = denyReason();
        if (denied != null) return denied;
        String dim = dimension == null ? "" : dimension.trim().toUpperCase();
        if (!RANK_DIMENSIONS.contains(dim)) return "参数错误：dimension 必须是 REGION / REP / PRODUCT。";
        String metricValue = metric == null || metric.isBlank() ? "SALES" : metric.trim().toUpperCase();
        if (!METRICS.contains(metricValue)) {
            return "参数错误：metric 必须是 SALES / ORDERS / GROSS_MARGIN / REFUND_RATE。";
        }
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(startDate);
            end = LocalDate.parse(endDate);
            if (start.isAfter(end)) return "参数错误：开始日期不能晚于结束日期。";
        } catch (Exception e) {
            return "参数错误：日期格式应为 yyyy-MM-dd。";
        }
        UserContext.UserInfo principal = UserContext.get();
        String scopedRegion = scopedRegionName(principal, regionName);
        try {
            List<SalesInsightService.RankRow> rows = insightService.rank(
                    dim, metricValue, start, end,
                    scopedRegion, null, topN == null ? 5 : Math.max(1, Math.min(topN, 20)));
            if (rows.isEmpty()) return "当前条件下没有排名数据";
            StringBuilder sb = new StringBuilder("【" + dimensionLabel(dim) + "排名｜"
                    + metricLabel(metricValue) + "】" + startDate + " ~ " + endDate + "\n");
            int i = 1;
            for (SalesInsightService.RankRow r : rows) {
                sb.append(String.format("%d. %s：销售额 %s，订单 %d，毛利率 %s%%，退货率 %s%%%n",
                        i++, r.name(), money(r.salesAmount()), r.orders(),
                        pct(r.grossMargin()), pct(r.refundRate())));
            }
            return withHint(sb.toString());
        } catch (Exception e) {
            log.warn("rankSales 失败", e);
            return "排名查询失败，请稍后重试。";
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
        String denied = denyReason();
        if (denied != null) return denied;
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(startDate);
            end = LocalDate.parse(endDate);
            if (start.isAfter(end)) return "参数错误：开始日期不能晚于结束日期。";
        } catch (Exception e) {
            return "参数错误：日期格式应为 yyyy-MM-dd。";
        }
        String scopedRegion = scopedRegionName(UserContext.get(), regionName);
        try {
            List<SalesInsightService.TrendPoint> points = insightService.trend(
                    start, end, scopedRegion, productName, null);
            if (points.isEmpty()) return "当前条件下没有趋势数据";
            return withHint("【月度趋势】" + startDate + " ~ " + endDate + "\n" +
                    points.stream().map(p -> String.format(
                            "%s：销售额 %s，订单 %d，客单价 %s，毛利率 %s%%，退货率 %s%%",
                            p.month(), money(p.salesAmount()), p.orders(),
                            money(p.avgOrderValue()), pct(p.grossMargin()), pct(p.refundRate())))
                            .collect(Collectors.joining("\n")));
        } catch (Exception e) {
            log.warn("analyzeTrend 失败", e);
            return "趋势查询失败，请稍后重试。";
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
        String denied = denyReason();
        if (denied != null) return denied;
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(startDate);
            end = LocalDate.parse(endDate);
            if (start.isAfter(end)) return "参数错误：开始日期不能晚于结束日期。";
        } catch (Exception e) {
            return "参数错误：日期格式应为 yyyy-MM-dd。";
        }
        String scopedRegion = scopedRegionName(UserContext.get(), regionName);
        try {
            SalesInsightService.Diagnosis d = insightService.diagnose(
                    start, end, scopedRegion);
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
            return withHint(sb.toString());
        } catch (Exception e) {
            log.warn("diagnoseAnomaly 失败", e);
            return "异常诊断失败，请稍后重试。";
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
        String denied = denyReason();
        if (denied != null) return denied;
        String type = chartType == null ? "" : chartType.trim().toUpperCase();
        if (!CHART_TYPES.contains(type)) return "参数错误：chartType 必须是 LINE / BAR / PIE。";
        String dim = dimension == null ? "" : dimension.trim().toUpperCase();
        if (!dim.isEmpty() && !"MONTH".equals(dim) && !RANK_DIMENSIONS.contains(dim)) {
            return "参数错误：dimension 必须是 REGION / REP / PRODUCT / MONTH。";
        }
        String metricValue = metric == null || metric.isBlank() ? "SALES" : metric.trim().toUpperCase();
        if (!METRICS.contains(metricValue)) {
            return "参数错误：metric 必须是 SALES / ORDERS / GROSS_MARGIN / REFUND_RATE。";
        }
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(startDate);
            end = LocalDate.parse(endDate);
            if (start.isAfter(end)) return "参数错误：开始日期不能晚于结束日期。";
        } catch (Exception e) {
            return "参数错误：日期格式应为 yyyy-MM-dd。";
        }
        String scopedRegion = scopedRegionName(UserContext.get(), regionName);
        try {
            return insightService.chart(type, dim, metricValue,
                    start, end, scopedRegion, title);
        } catch (Exception e) {
            log.warn("generateSalesChart 失败", e);
            return "图表生成失败，请稍后重试。";
        }
    }

    /** 权限失败关闭：未知角色/缺失 repId 或 regionId 一律拒绝，避免查询层默认放开成全量。 */
    private String denyReason() {
        UserContext.UserInfo p = UserContext.get();
        if (p == null || p.userId() == null) return "无权查看销售数据：缺少登录身份。";
        if (p.role() == null || !SALES_ROLES.contains(p.role())) {
            return "无权查看销售数据：当前角色不在允许范围。";
        }
        if ("SALES_REP".equals(p.role()) && p.repId() == null) {
            return "无权查看销售数据：销售专员缺少本人销售员归属。";
        }
        if ("SALES_MANAGER".equals(p.role()) && p.regionId() == null) {
            return "无权查看销售数据：区域经理缺少大区归属。";
        }
        return null;
    }

    /** 仅销售总监可显式指定大区；经理/专员忽略入参，由查询层按会话归属范围过滤。 */
    private String scopedRegionName(UserContext.UserInfo p, String requested) {
        if (p != null && "SALES_DIRECTOR".equals(p.role())) {
            return requested;
        }
        return null;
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

    private String withHint(String result) {
        try {
            String hint = insightService.dataSourceHint();
            if (hint != null && !hint.isBlank()) {
                return result + "\n" + hint;
            }
        } catch (Exception ignored) {
            // 兼容旧 mock/非新事实层实现
        }
        return result;
    }
}
