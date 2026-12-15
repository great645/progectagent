package com.jiangwei.salesAgent.service;

import com.jiangwei.salesAgent.entity.Product;
import com.jiangwei.salesAgent.entity.SalesEvent;
import com.jiangwei.salesAgent.entity.SalesOrder;
import com.jiangwei.salesAgent.entity.SalesTarget;
import com.jiangwei.salesAgent.repository.ProductRepository;
import com.jiangwei.salesAgent.repository.SalesEventRepository;
import com.jiangwei.salesAgent.repository.SalesTargetRepository;
import com.jiangwei.salesAgent.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 销售洞察服务：六项指标、趋势、排名、异常归因和事件匹配。
 *
 * <p>所有取数都经过 {@link SalesQueryService} 的角色过滤，工具层不再自行拼接权限 SQL。</p>
 */
@Service
@RequiredArgsConstructor
public class SalesInsightService {

    private final SalesQueryService queryService;
    private final ProductRepository productRepository;
    private final SalesTargetRepository targetRepository;
    private final SalesEventRepository eventRepository;

    /** 将查询层最近一次新/旧事实源标记透传给销售问答工具。 */
    public String dataSourceHint() {
        return queryService.dataSourceHint();
    }

    // ==================== Records ====================

    public record Metrics(
            BigDecimal salesAmount,
            long completedOrders,
            BigDecimal avgOrderValue,
            BigDecimal grossMargin,
            BigDecimal refundRate,
            BigDecimal targetAmount,
            BigDecimal targetAchievement) {
    }

    public record Comparison(Metrics current, Metrics previous,
                             BigDecimal salesGrowth, BigDecimal orderGrowth) {
    }

    public record TrendPoint(String month, BigDecimal salesAmount, long orders,
                             BigDecimal avgOrderValue, BigDecimal grossMargin, BigDecimal refundRate) {
    }

    public record RankRow(String name, BigDecimal salesAmount, long orders,
                          BigDecimal grossMargin, BigDecimal refundRate) {
    }

    public record Diagnosis(String summary, List<String> findings,
                            List<String> contributions, List<String> events) {
    }

    // ==================== Public API ====================

    public Comparison compareMetrics(LocalDate start, LocalDate end,
                                      String regionName, String productName, Long repId) {
        List<SalesOrder> currentOrders = loadOrders(start, end, regionName, productName, repId);
        Metrics current = metrics(currentOrders, start, end, regionName, repId);

        long days = Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1);
        LocalDate previousEnd;
        LocalDate previousStart;
        // 整月对比按“上一个自然月”，其他区间按等长周期
        if (start.equals(start.withDayOfMonth(1)) && end.equals(end.withDayOfMonth(end.lengthOfMonth()))) {
            previousStart = start.minusMonths(1).withDayOfMonth(1);
            previousEnd = previousStart.withDayOfMonth(previousStart.lengthOfMonth());
        } else {
            previousEnd = start.minusDays(1);
            previousStart = previousEnd.minusDays(days - 1);
        }
        List<SalesOrder> previousOrders = loadOrders(previousStart, previousEnd, regionName, productName, repId);
        Metrics previous = metrics(previousOrders, previousStart, previousEnd, regionName, repId);

        return new Comparison(current, previous,
                queryService.calcGrowthRate(current.salesAmount(), previous.salesAmount()),
                queryService.calcGrowthRate(BigDecimal.valueOf(current.completedOrders()),
                        BigDecimal.valueOf(previous.completedOrders())));
    }

    public List<TrendPoint> trend(LocalDate start, LocalDate end,
                                  String regionName, String productName, Long repId) {
        List<SalesOrder> orders = loadOrders(start, end, regionName, productName, repId);
        Map<YearMonth, List<SalesOrder>> grouped = orders.stream()
                .filter(o -> "COMPLETED".equals(o.getStatus()) || "REFUNDED".equals(o.getStatus()))
                .collect(Collectors.groupingBy(o -> YearMonth.from(o.getOrderDate())));

        return grouped.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> {
                    Metrics m = coreMetrics(e.getValue());
                    return new TrendPoint(e.getKey().toString(), m.salesAmount(), m.completedOrders(),
                            m.avgOrderValue(), m.grossMargin(), m.refundRate());
                })
                .toList();
    }

    public List<RankRow> rank(String dimension, String metric, LocalDate start, LocalDate end,
                              String regionName, String productName, int topN) {
        List<SalesOrder> orders = loadOrders(start, end, regionName, productName, null);
        Map<Long, Product> products = productMap();

        Function<SalesOrder, String> keyFn = switch (dimension == null ? "" : dimension.toUpperCase(Locale.ROOT)) {
            case "REGION" -> o -> queryService.getRegionName(o.getRegionId());
            case "REP" -> o -> queryService.getRepName(o.getRepId());
            case "PRODUCT" -> o -> products.containsKey(o.getProductId())
                    ? products.get(o.getProductId()).getName()
                    : "产品#" + o.getProductId();
            default -> o -> "全部";
        };

        Map<String, List<SalesOrder>> grouped = orders.stream()
                .filter(o -> "COMPLETED".equals(o.getStatus()) || "REFUNDED".equals(o.getStatus()))
                .collect(Collectors.groupingBy(keyFn));

        Comparator<RankRow> comparator = switch (metric == null ? "SALES" : metric.toUpperCase(Locale.ROOT)) {
            case "ORDERS" -> Comparator.comparingLong(RankRow::orders).reversed();
            case "GROSS_MARGIN" -> Comparator.comparing(RankRow::grossMargin).reversed();
            case "REFUND_RATE" -> Comparator.comparing(RankRow::refundRate).reversed();
            default -> Comparator.comparing(RankRow::salesAmount).reversed();
        };

        return grouped.entrySet().stream()
                .map(e -> {
                    Metrics m = coreMetrics(e.getValue());
                    return new RankRow(e.getKey(), m.salesAmount(), m.completedOrders(),
                            m.grossMargin(), m.refundRate());
                })
                .sorted(comparator)
                .limit(Math.max(1, Math.min(topN, 20)))
                .toList();
    }

    public Diagnosis diagnose(LocalDate start, LocalDate end, String regionName) {
        Comparison comparison = compareMetrics(start, end, regionName, null, null);
        Metrics current = comparison.current();
        Metrics previous = comparison.previous();
        List<String> findings = new ArrayList<>();

        if (comparison.salesGrowth().compareTo(BigDecimal.valueOf(-10)) <= 0) {
            findings.add(String.format("业绩下滑：销售额 %s → %s，变化 %s%%",
                    money(previous.salesAmount()), money(current.salesAmount()), pct(comparison.salesGrowth())));
        }
        if (current.refundRate().compareTo(BigDecimal.valueOf(10)) > 0) {
            findings.add(String.format("退货异常：退货率 %s%%，高于 10%% 阈值", pct(current.refundRate())));
        }
        if (current.grossMargin().compareTo(previous.grossMargin().subtract(BigDecimal.valueOf(3))) < 0) {
            findings.add(String.format("毛利下滑：毛利率 %s%% → %s%%",
                    pct(previous.grossMargin()), pct(current.grossMargin())));
        }
        if (current.targetAchievement() != null
                && current.targetAchievement().compareTo(BigDecimal.valueOf(90)) < 0) {
            findings.add(String.format("目标缺口：目标达成率仅 %s%%（目标 %s）",
                    pct(current.targetAchievement()), money(current.targetAmount())));
        }

        List<SalesOrder> currentOrders = loadOrders(start, end, regionName, null, null);
        List<SalesOrder> previousOrders = loadOrders(start.minusDays(
                java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1), start.minusDays(1), regionName, null, null);

        List<String> contributions = contribution(start, end, regionName, currentOrders, previousOrders);
        List<String> events = matchingEvents(start, end, regionName);
        if (findings.isEmpty()) {
            findings.add("未发现超过阈值的业绩下滑、退货或毛利异常");
        }

        String summary = String.format("周期 %s ~ %s：销售额 %s，订单 %d，客单价 %s，毛利率 %s%%，退货率 %s%%%s",
                start, end, money(current.salesAmount()), current.completedOrders(),
                money(current.avgOrderValue()), pct(current.grossMargin()), pct(current.refundRate()),
                current.targetAchievement() == null ? "" : "，目标达成率 " + pct(current.targetAchievement()) + "%");

        return new Diagnosis(summary, findings, contributions, events);
    }

    public String chart(String chartType, String dimension, String metric,
                        LocalDate start, LocalDate end, String regionName, String title) {
        String type = chartType == null ? "LINE" : chartType.toUpperCase(Locale.ROOT);
        List<String> x = new ArrayList<>();
        List<Number> values = new ArrayList<>();

        if ("LINE".equals(type)) {
            for (TrendPoint p : trend(start, end, regionName, null, null)) {
                x.add(p.month());
                values.add(metricValue(metric, p.salesAmount(), p.orders(), p.grossMargin(), p.refundRate()));
            }
        } else {
            for (RankRow r : rank(dimension, metric, start, end, regionName, null, 10)) {
                x.add(r.name());
                values.add(metricValue(metric, r.salesAmount(), r.orders(), r.grossMargin(), r.refundRate()));
            }
        }

        if (x.isEmpty()) return "所选周期没有可展示的数据";

        Map<String, Object> series = new LinkedHashMap<>();
        series.put("type", "LINE".equals(type) ? "line" : ("PIE".equals(type) ? "pie" : "bar"));
        series.put("data", "PIE".equals(type)
                ? java.util.stream.IntStream.range(0, x.size())
                    .mapToObj(i -> Map.of("name", x.get(i), "value", values.get(i))).toList()
                : values);
        series.put("name", metricLabel(metric));
        if (!"PIE".equals(type)) series.put("smooth", true);

        Map<String, Object> option = new LinkedHashMap<>();
        option.put("title", Map.of("text", title == null || title.isBlank() ? "销售分析图表" : title));
        option.put("tooltip", Map.of("trigger", "PIE".equals(type) ? "item" : "axis"));
        if (!"PIE".equals(type)) {
            option.put("xAxis", Map.of("type", "category", "data", x));
            option.put("yAxis", Map.of("type", "value"));
        }
        option.put("series", List.of(series));

        try {
            return "CHART_JSON:" + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(option);
        } catch (Exception e) {
            return "图表生成失败";
        }
    }

    // ==================== Internal ====================

    private List<SalesOrder> loadOrders(LocalDate start, LocalDate end,
                                        String regionName, String productName, Long repId) {
        Long regionId = null;
        if (regionName != null && !regionName.isBlank()) {
            regionId = queryService.getRegionIdByName(regionName.trim());
            if (regionId == null) return List.of();
        }
        List<SalesOrder> orders = queryService.queryOrders(repId, regionId, start, end);
        if (productName != null && !productName.isBlank()) {
            Set<Long> ids = productMap().values().stream()
                    .filter(p -> p.getName().toLowerCase(Locale.ROOT)
                            .contains(productName.toLowerCase(Locale.ROOT)))
                    .map(Product::getId)
                    .collect(Collectors.toSet());
            orders = orders.stream().filter(o -> ids.contains(o.getProductId())).toList();
        }
        return orders;
    }

    private Metrics metrics(List<SalesOrder> orders, LocalDate start, LocalDate end,
                            String regionName, Long repId) {
        Metrics core = coreMetrics(orders);
        BigDecimal target = targetAmount(start, end, regionName, repId);
        BigDecimal achievement = target != null && target.compareTo(BigDecimal.ZERO) > 0
                ? core.salesAmount().divide(target, 4, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                : null;
        return new Metrics(core.salesAmount(), core.completedOrders(), core.avgOrderValue(),
                core.grossMargin(), core.refundRate(), target, achievement);
    }

    private Metrics coreMetrics(List<SalesOrder> all) {
        List<SalesOrder> completed = all.stream()
                .filter(o -> "COMPLETED".equals(o.getStatus())).toList();
        long refunded = all.stream().filter(o -> "REFUNDED".equals(o.getStatus())).count();
        long valid = completed.size() + refunded;

        BigDecimal sales = completed.stream().map(SalesOrder::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal profit = completed.stream().map(SalesOrder::getProfit)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal aov = completed.isEmpty() ? BigDecimal.ZERO
                : sales.divide(BigDecimal.valueOf(completed.size()), 2, RoundingMode.HALF_UP);
        BigDecimal margin = sales.compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO
                : profit.divide(sales, 4, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal refundRate = valid == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(refunded).divide(BigDecimal.valueOf(valid), 4, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP);

        return new Metrics(sales, completed.size(), aov, margin, refundRate, null, null);
    }

    private BigDecimal targetAmount(LocalDate start, LocalDate end, String regionName, Long repId) {
        UserContext.UserInfo u = UserContext.get();
        if (u != null && "SALES_REP".equals(u.role())) {
            return null; // 目标按大区维护，专员不直接计算目标达成率
        }
        Long regionId = null;
        if (u != null && "SALES_MANAGER".equals(u.role())) {
            // 区域经理目标固定按本人所属大区，不接受外部传入的大区名覆盖
            regionId = u.regionId();
            if (regionId == null) return null;
        } else if (regionName != null && !regionName.isBlank()) {
            regionId = queryService.getRegionIdByName(regionName.trim());
        }
        BigDecimal planTarget = queryService.queryTargetAmount(start, end, regionId);
        if (planTarget != null) {
            return planTarget;
        }
        List<SalesTarget> targets = targetRepository.findByTargetMonthBetween(
                start.withDayOfMonth(1), end.withDayOfMonth(1));
        if (regionId != null) {
            final Long filter = regionId;
            targets = targets.stream().filter(t -> filter.equals(t.getRegionId())).toList();
        }
        if (targets.isEmpty()) return null;
        return targets.stream().map(SalesTarget::getTargetAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private List<String> contribution(LocalDate start, LocalDate end, String regionName,
                                      List<SalesOrder> current, List<SalesOrder> previous) {
        String dimension = (regionName == null || regionName.isBlank()) ? "REGION" : "PRODUCT";
        boolean byRegion = "REGION".equals(dimension);
        Map<Long, Product> products = productMap();

        Function<SalesOrder, String> keyFn = byRegion
                ? o -> queryService.getRegionName(o.getRegionId())
                : o -> products.containsKey(o.getProductId())
                    ? products.get(o.getProductId()).getName()
                    : "产品#" + o.getProductId();

        Map<String, BigDecimal> currentMap = current.stream()
                .filter(o -> "COMPLETED".equals(o.getStatus()))
                .collect(Collectors.groupingBy(keyFn,
                        Collectors.reducing(BigDecimal.ZERO, SalesOrder::getAmount, BigDecimal::add)));
        Map<String, BigDecimal> previousMap = previous.stream()
                .filter(o -> "COMPLETED".equals(o.getStatus()))
                .collect(Collectors.groupingBy(keyFn,
                        Collectors.reducing(BigDecimal.ZERO, SalesOrder::getAmount, BigDecimal::add)));

        return currentMap.keySet().stream()
                .map(k -> {
                    BigDecimal cur = currentMap.getOrDefault(k, BigDecimal.ZERO);
                    BigDecimal prev = previousMap.getOrDefault(k, BigDecimal.ZERO);
                    return Map.entry(k, cur.subtract(prev));
                })
                .sorted(Map.Entry.comparingByValue())
                .limit(3)
                .map(e -> String.format("%s：%s → %s（%s）", e.getKey(),
                        money(previousMap.getOrDefault(e.getKey(), BigDecimal.ZERO)),
                        money(currentMap.getOrDefault(e.getKey(), BigDecimal.ZERO)),
                        signedMoney(e.getValue())))
                .toList();
    }

    private List<String> matchingEvents(LocalDate start, LocalDate end, String regionName) {
        UserContext.UserInfo u = UserContext.get();
        Long regionId;
        if (u != null && "SALES_REP".equals(u.role())) {
            regionId = u.regionId();
        } else if (u != null && "SALES_MANAGER".equals(u.role())) {
            regionId = u.regionId();
        } else {
            regionId = (regionName == null || regionName.isBlank())
                    ? null : queryService.getRegionIdByName(regionName.trim());
        }
        if ((u != null && !"SALES_DIRECTOR".equals(u.role()) && regionId == null)) {
            return List.of();
        }
        final Long scopedRegionId = regionId;
        return eventRepository.findOverlapping(start, end).stream()
                .filter(e -> e.getRegionId() == null || scopedRegionId == null || e.getRegionId().equals(scopedRegionId))
                .map(e -> String.format("%s [%s] %s ~ %s：%s", e.getTitle(), e.getEventType(),
                        e.getStartDate(), e.getEndDate(), e.getDescription()))
                .toList();
    }

    private Map<Long, Product> productMap() {
        return productRepository.findAll().stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private Number metricValue(String metric, BigDecimal sales, long orders,
                               BigDecimal margin, BigDecimal refundRate) {
        String m = metric == null ? "SALES" : metric.toUpperCase(Locale.ROOT);
        return switch (m) {
            case "ORDERS" -> orders;
            case "GROSS_MARGIN" -> margin.doubleValue();
            case "REFUND_RATE" -> refundRate.doubleValue();
            default -> sales;
        };
    }

    private String metricLabel(String metric) {
        String m = metric == null ? "SALES" : metric.toUpperCase(Locale.ROOT);
        return switch (m) {
            case "ORDERS" -> "订单量";
            case "GROSS_MARGIN" -> "毛利率（%）";
            case "REFUND_RATE" -> "退货率（%）";
            default -> "销售额（元）";
        };
    }

    private static BigDecimal pct(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String money(BigDecimal value) {
        return "¥" + (value == null ? "0" : value.setScale(2, RoundingMode.HALF_UP).toPlainString());
    }

    private static String signedMoney(BigDecimal value) {
        String prefix = value.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "";
        return prefix + money(value);
    }
}
