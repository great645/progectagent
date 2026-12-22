package com.jiangwei.platform.salesperformance;

import com.jiangwei.platform.finance.BonusCalculator;
import com.jiangwei.platform.finance.PeriodSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ToB 销售绩效：目标、销售额、毛利、回款、退货、评分、评级和奖金。
 * 奖金与评级口径统一走 finance.BonusCalculator + perf.rating_adjustment（目标期间及之前最新 APPROVED），
 * 已生成月份读取 perf.monthly_bonus 快照作为“最终”，未生成按统一公式给出“试算”。
 */
@Service
@RequiredArgsConstructor
public class SalesPerformanceService {

    private final JdbcTemplate jdbcTemplate;
    private final BonusCalculator bonusCalculator;

    public Map<String, Object> overview(String month) {
        return overview(month, "ADMIN", null, null);
    }

    /**
     * 销售绩效按角色数据范围：SALES_REP 本人、SALES_MANAGER 本大区、
     * SALES_DIRECTOR/MANAGEMENT/ADMIN 全量。AI 工具与 REST 共用同一范围。
     */
    public Map<String, Object> overview(String month, String role, Long scopeRepId, Long scopeRegionId) {
        String m = resolveMonth(month);
        String normalizedRole = role == null ? "" : role.trim().toUpperCase();
        if(("SALES_MANAGER".equals(normalizedRole) && scopeRegionId==null)
                || ("SALES_REP".equals(normalizedRole) && scopeRepId==null))
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN,"销售数据范围缺失，请核对岗位和区域");
        BonusCalculator.Rule rule = bonusCalculator.loadActiveRule();
        BonusCalculator.Scheme scheme = bonusCalculator.loadActiveScheme();
        Map<String, Object> schemeMap = new LinkedHashMap<>();
        schemeMap.put("id", scheme.id());
        schemeMap.put("name", scheme.name());
        schemeMap.put("sales_weight", scheme.salesWeight());
        schemeMap.put("collection_weight", scheme.collectionWeight());
        schemeMap.put("profit_weight", scheme.profitWeight());
        schemeMap.put("compliance_weight", scheme.complianceWeight());
        Map<String, Object> ruleMap = new LinkedHashMap<>();
        ruleMap.put("id", rule.id());
        ruleMap.put("name", rule.name());
        ruleMap.put("base_rate", rule.baseRate());
        ruleMap.put("collection_threshold", rule.collectionThreshold());
        ruleMap.put("gross_margin_floor", rule.grossMarginFloor());
        ruleMap.put("team_rate", rule.teamRate());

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

        // 已批准评级：目标期间及之前最新 APPROVED（与 BonusWorkflowService 一致）
        Map<Long, String> approvedGrades = approvedGradesAsOf(YearMonth.parse(m).atEndOfMonth().toString());
        // 已生成月度奖金快照（事实表），与绩效奖金页保持同 rep/月一致
        Map<Long, Map<String, Object>> persisted = persistedMonthly(m);

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal totalSales = BigDecimal.ZERO;
        BigDecimal totalTarget = BigDecimal.ZERO;
        BigDecimal totalBonus = BigDecimal.ZERO;
        int finalCount = 0;
        int trialCount = 0;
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
            BigDecimal compliance = scheme.complianceWeight() == null ? BigDecimal.ZERO : scheme.complianceWeight();
            BigDecimal score = salesScore.multiply(dec(scheme.salesWeight())).divide(BigDecimal.valueOf(100))
                    .add(collectionScore.multiply(dec(scheme.collectionWeight())).divide(BigDecimal.valueOf(100)))
                    .add(profitScore.multiply(dec(scheme.profitWeight())).divide(BigDecimal.valueOf(100)))
                    .add(compliance);
            score = score.setScale(1, RoundingMode.HALF_UP);
            String performanceGrade = grade(score);

            String approvedGrade = approvedGrades.getOrDefault(repId, "B");
            BonusCalculator.MonthlyResult trial = bonusCalculator.calculateMonthly(
                    rule, sales, collected, cost, approvedGrade);
            Map<String, Object> p = persisted.get(repId);

            BigDecimal bonusAmount;
            String bonusGrade;
            String bonusSource;
            String bonusStatus;
            String gradeSource;
            boolean bonusFinal;
            BigDecimal trialBonus = trial.bonusAmount();
            BigDecimal clawbackAmount = BigDecimal.ZERO;
            BigDecimal netAmount;
            if (p != null) {
                bonusAmount = dec(p.get("bonus_amount"));
                bonusGrade = p.get("grade") == null
                        ? BonusCalculator.gradeOrFallback(approvedGrade)
                        : BonusCalculator.gradeOrFallback(String.valueOf(p.get("grade")));
                bonusSource = "PERSISTED";
                bonusStatus = p.get("status") == null ? "GENERATED" : String.valueOf(p.get("status"));
                gradeSource = "PERSISTED_SNAPSHOT";
                bonusFinal = true;
                clawbackAmount = dec(p.get("clawback_amount"));
                netAmount = p.get("net_amount") == null ? bonusAmount : dec(p.get("net_amount"));
                finalCount++;
            } else {
                bonusAmount = trial.bonusAmount();
                bonusGrade = trial.grade();
                bonusSource = "TRIAL";
                bonusStatus = "NOT_GENERATED";
                gradeSource = "APPROVED_RATING";
                bonusFinal = false;
                netAmount = trial.bonusAmount();
                trialCount++;
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repId", repId);
            row.put("repName", t.get("rep_name"));
            row.put("regionId", t.get("region_id"));
            row.put("regionName", t.get("region_name"));
            row.put("salesAmount", sales);
            // Independent comparison by credit issue month. Never overwrite grade, payout or original invoice.
            var credits=jdbcTemplate.queryForList("""
                SELECT c.credit_note_no,c.amount,i.invoice_no,r.return_no FROM fin.credit_note c
                JOIN public.fin_invoice i ON i.id=c.invoice_id
                LEFT JOIN sc.return_order r ON r.id=c.return_order_id
                WHERE i.rep_id=? AND c.status='ISSUED' AND to_char(c.credit_date,'YYYY-MM')=? ORDER BY c.id
                """,repId,m);
            BigDecimal creditTotal=credits.stream().map(c->dec(c.get("amount"))).reduce(BigDecimal.ZERO,BigDecimal::add);
            row.put("creditDetails",credits);
            row.put("creditTotal",creditTotal);
            row.put("netSalesComparison",sales.subtract(creditTotal));
            row.put("targetAmount", target);
            row.put("achievementRate", achievement);
            row.put("costAmount", cost);
            row.put("grossMargin", grossMargin);
            row.put("collected", collected);
            row.put("collectionRate", collectionRate);
            row.put("invoiceCount", fact.get("invoice_count"));
            row.put("score", score);
            // grade 为奖金评级（已批准评级/快照），scoreGrade 为绩效评分派生等级，二者分开列示
            row.put("grade", bonusGrade);
            row.put("bonusGrade", bonusGrade);
            row.put("gradeSource", gradeSource);
            row.put("scoreGrade", performanceGrade);
            row.put("bonusAmount", bonusAmount);
            row.put("bonusFinal", bonusFinal);
            row.put("bonusSource", bonusSource);
            row.put("bonusStatus", bonusStatus);
            row.put("trialBonusAmount", trialBonus);
            row.put("clawbackAmount", clawbackAmount);
            row.put("netAmount", netAmount);
            row.put("baseRate", trial.baseRate());
            row.put("collectionFactor", trial.collectionFactor());
            row.put("gradeFactor", BonusCalculator.gradeFactor(bonusGrade));
            row.put("grossMarginPass", trial.grossMarginPass());
            row.put("eligible", trial.eligible());
            rows.add(row);

            totalSales = totalSales.add(sales);
            totalTarget = totalTarget.add(target);
            totalBonus = totalBonus.add(bonusAmount);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("scheme", schemeMap);
        result.put("rule", ruleMap);
        result.put("rows", rows);
        result.put("bonusNote", "奖金口径与绩效奖金页一致：已生成月份读取 perf.monthly_bonus 持久化快照（最终）；"
                + "未生成月份按 BonusCalculator 使用 perf.bonus_rule/eval_scheme 与目标期间及之前最新已批准评级试算。");
        result.put("summary", Map.of(
                "salesAmount", totalSales,
                "targetAmount", totalTarget,
                "achievementRate", pct(totalSales, totalTarget),
                "bonusAmount", totalBonus,
                "finalBonusCount", finalCount,
                "trialBonusCount", trialCount,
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

    private Map<Long, String> approvedGradesAsOf(String asOfMonthEnd) {
        Map<Long, String> map = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT rep_id, new_grade FROM perf.rating_adjustment
                WHERE status = 'APPROVED' AND period_month <= ?::date
                ORDER BY period_month, id
                """, asOfMonthEnd);
        for (Map<String, Object> r : rows) {
            map.put(((Number) r.get("rep_id")).longValue(),
                    BonusCalculator.gradeOrFallback(String.valueOf(r.get("new_grade"))));
        }
        return map;
    }

    private Map<Long, Map<String, Object>> persistedMonthly(String month) {
        Map<Long, Map<String, Object>> map = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT rep_id, bonus_amount, net_amount, grade, status, clawback_amount
                FROM perf.monthly_bonus WHERE to_char(period_month, 'YYYY-MM') = ?
                """, month);
        for (Map<String, Object> r : rows) {
            map.put(((Number) r.get("rep_id")).longValue(), r);
        }
        return map;
    }

    private String resolveMonth(String month) {
        if (month != null && !month.isBlank()) return PeriodSupport.requireMonth(month);
        String current = PeriodSupport.currentMonth();
        if (monthHasInvoices(current)) return current;
        if (!current.equals(PeriodSupport.DEMO_MONTH) && monthHasInvoices(PeriodSupport.DEMO_MONTH)) {
            return PeriodSupport.DEMO_MONTH;
        }
        return current;
    }

    private boolean monthHasInvoices(String month) {
        Long c = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY-MM') = ?
                """, Long.class, month);
        return c != null && c > 0;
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
