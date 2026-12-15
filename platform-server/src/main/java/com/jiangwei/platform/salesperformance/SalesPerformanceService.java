package com.jiangwei.platform.salesperformance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ToB 销售绩效：目标、销售额、毛利、回款、退货、评分、评级和奖金试算。
 * P0 以财务开票与回款为主口径，避免销售自己报数。
 */
@Service
@RequiredArgsConstructor
public class SalesPerformanceService {

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> overview(String month) {
        return overview(month, "ADMIN", null, null);
    }

    /**
     * 销售绩效按角色数据范围：SALES_REP 本人、SALES_MANAGER 本大区、
     * SALES_DIRECTOR/MANAGEMENT/ADMIN 全量。AI 工具与 REST 共用同一范围。
     */
    public Map<String, Object> overview(String month, String role, Long scopeRepId, Long scopeRegionId) {
        String m = month == null || month.isBlank() ? "2026-11" : month;
        String normalizedRole = role == null ? "" : role.trim().toUpperCase();
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> scheme = jdbcTemplate.queryForMap("""
                SELECT sales_weight, collection_weight, profit_weight, compliance_weight
                FROM perf.eval_scheme WHERE status = 'ACTIVE' ORDER BY id LIMIT 1
                """);
        Map<String, Object> rule = jdbcTemplate.queryForMap("""
                SELECT id, name, base_rate, collection_threshold, gross_margin_floor, team_rate
                FROM perf.bonus_rule WHERE status = 'ACTIVE' ORDER BY id LIMIT 1
                """);

        String targetSql = """
                SELECT t.rep_id, t.region_id, t.target_revenue, t.target_profit, t.target_collection,
                       u.display_name AS rep_name, r.name AS region_name
                FROM perf.sales_target_plan t
                LEFT JOIN public.sys_user u ON u.id = t.rep_id
                LEFT JOIN sales.sales_region r ON r.id = t.region_id
                WHERE to_char(t.period_month, 'YYYY-MM') = ?
                """;
        List<Object> targetParams = new ArrayList<>();
        targetParams.add(m);
        if ("SALES_REP".equals(normalizedRole) && scopeRepId != null) {
            targetSql += " AND t.rep_id = ?";
            targetParams.add(scopeRepId);
        } else if (("SALES_MANAGER".equals(normalizedRole) || "SALES_DIRECTOR".equals(normalizedRole))
                && scopeRegionId != null) {
            targetSql += " AND t.region_id = ?";
            targetParams.add(scopeRegionId);
        }
        targetSql += " ORDER BY t.region_id, t.rep_id";
        List<Map<String, Object>> targets = jdbcTemplate.queryForList(targetSql, targetParams.toArray());

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal totalSales = BigDecimal.ZERO;
        BigDecimal totalTarget = BigDecimal.ZERO;
        BigDecimal totalBonus = BigDecimal.ZERO;
        for (Map<String, Object> t : targets) {
            long repId = ((Number) t.get("rep_id")).longValue();
            Map<String, Object> fact = jdbcTemplate.queryForMap("""
                    SELECT COALESCE(SUM(amount), 0) AS sales_amount,
                           COALESCE(SUM(cost_amount), 0) AS cost_amount,
                           COALESCE(SUM(paid_amount), 0) AS collected,
                           COUNT(*) AS invoice_count
                    FROM public.fin_invoice
                    WHERE rep_id = ? AND to_char(issue_date, 'YYYY-MM') = ?
                    """, repId, m);
            BigDecimal sales = dec(fact.get("sales_amount"));
            BigDecimal cost = dec(fact.get("cost_amount"));
            BigDecimal collected = dec(fact.get("collected"));
            BigDecimal target = dec(t.get("target_revenue"));
            BigDecimal achievement = pct(sales, target);
            BigDecimal collectionRate = pct(collected, sales);
            BigDecimal grossMargin = pct(sales.subtract(cost), sales);

            BigDecimal salesScore = min(achievement, BigDecimal.valueOf(120));
            BigDecimal collectionScore = min(collectionRate, BigDecimal.valueOf(120));
            BigDecimal profitScore = min(grossMargin.multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(40), 2, RoundingMode.HALF_UP), BigDecimal.valueOf(120));
            BigDecimal score = salesScore.multiply(dec(scheme.get("sales_weight"))).divide(BigDecimal.valueOf(100))
                    .add(collectionScore.multiply(dec(scheme.get("collection_weight"))).divide(BigDecimal.valueOf(100)))
                    .add(profitScore.multiply(dec(scheme.get("profit_weight"))).divide(BigDecimal.valueOf(100)))
                    .add(dec(scheme.get("compliance_weight")));
            score = score.setScale(1, RoundingMode.HALF_UP);
            String grade = grade(score);

            BigDecimal bonus = BigDecimal.ZERO;
            if (collectionRate.compareTo(dec(rule.get("collection_threshold"))) >= 0
                    && grossMargin.compareTo(dec(rule.get("gross_margin_floor"))) >= 0) {
                BigDecimal gradeFactor = switch (grade) {
                    case "S" -> BigDecimal.valueOf(1.2);
                    case "A" -> BigDecimal.valueOf(1.1);
                    case "B" -> BigDecimal.ONE;
                    case "C" -> BigDecimal.valueOf(0.8);
                    default -> BigDecimal.valueOf(0.5);
                };
                bonus = sales.multiply(dec(rule.get("base_rate"))).multiply(gradeFactor)
                        .setScale(2, RoundingMode.HALF_UP);
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repId", repId);
            row.put("repName", t.get("rep_name"));
            row.put("regionId", t.get("region_id"));
            row.put("regionName", t.get("region_name"));
            row.put("salesAmount", sales);
            row.put("targetAmount", target);
            row.put("achievementRate", achievement);
            row.put("costAmount", cost);
            row.put("grossMargin", grossMargin);
            row.put("collected", collected);
            row.put("collectionRate", collectionRate);
            row.put("invoiceCount", fact.get("invoice_count"));
            row.put("score", score);
            row.put("grade", grade);
            row.put("bonusAmount", bonus);
            rows.add(row);

            totalSales = totalSales.add(sales);
            totalTarget = totalTarget.add(target);
            totalBonus = totalBonus.add(bonus);
        }

        result.put("month", m);
        result.put("scheme", scheme);
        result.put("rule", rule);
        result.put("rows", rows);
        result.put("summary", Map.of(
                "salesAmount", totalSales,
                "targetAmount", totalTarget,
                "achievementRate", pct(totalSales, totalTarget),
                "bonusAmount", totalBonus,
                "repCount", rows.size()
        ));
        List<Map<String, Object>> clawbacks = jdbcTemplate.queryForList("""
                SELECT id, rep_id, origin_period, clawback_amount, reason, status
                FROM perf.bonus_clawback_ledger ORDER BY id DESC LIMIT 20
                """);
        if ("SALES_REP".equals(normalizedRole) && scopeRepId != null) {
            clawbacks = clawbacks.stream().filter(c -> c.get("rep_id") != null
                    && ((Number) c.get("rep_id")).longValue() == scopeRepId).toList();
        } else if (("SALES_MANAGER".equals(normalizedRole) || "SALES_DIRECTOR".equals(normalizedRole))
                && scopeRegionId != null) {
            java.util.Set<Long> visibleReps = targets.stream().map(t -> ((Number) t.get("rep_id")).longValue())
                    .collect(java.util.stream.Collectors.toSet());
            clawbacks = clawbacks.stream().filter(c -> c.get("rep_id") != null
                    && visibleReps.contains(((Number) c.get("rep_id")).longValue())).toList();
        }
        result.put("clawbacks", clawbacks);
        return result;
    }

    private String grade(BigDecimal score) {
        if (score.compareTo(BigDecimal.valueOf(95)) >= 0) return "S";
        if (score.compareTo(BigDecimal.valueOf(85)) >= 0) return "A";
        if (score.compareTo(BigDecimal.valueOf(75)) >= 0) return "B";
        if (score.compareTo(BigDecimal.valueOf(60)) >= 0) return "C";
        return "D";
    }

    private BigDecimal min(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }

    private BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }
}
