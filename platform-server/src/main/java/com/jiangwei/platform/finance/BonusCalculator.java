package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/**
 * 唯一奖金计算器（D3）。
 * 配置来源：perf.bonus_rule（base_rate / collection_threshold / gross_margin_floor）与 perf.eval_scheme（方案快照）。
 * 月度：销售额 × base_rate × min(回款率/门槛, 1.2) × 评级系数；回款率低于门槛或毛利率低于门槛则为 0。
 * 年度：(年度销售额 × 0.2% + 年度毛利 × 1%) × 年度评级系数 × 在职月数 / 12。
 */
@Service
@RequiredArgsConstructor
public class BonusCalculator {

    public static final List<String> GRADES = List.of("S", "A", "B", "C", "D");
    public static final BigDecimal ANNUAL_SALES_RATE = new BigDecimal("0.0020");
    public static final BigDecimal ANNUAL_PROFIT_RATE = new BigDecimal("0.0100");
    public static final BigDecimal MAX_COLLECTION_FACTOR = new BigDecimal("1.2");
    private static final BigDecimal DEFAULT_BASE_RATE = new BigDecimal("0.0050");
    private static final BigDecimal DEFAULT_THRESHOLD = new BigDecimal("80");
    private static final BigDecimal DEFAULT_FLOOR = new BigDecimal("30");

    private final JdbcTemplate jdbcTemplate;

    public record Rule(Long id, String name, BigDecimal baseRate, BigDecimal collectionThreshold,
                       BigDecimal grossMarginFloor, BigDecimal teamRate) {
    }

    public record Scheme(Long id, String name, BigDecimal salesWeight, BigDecimal collectionWeight,
                         BigDecimal profitWeight, BigDecimal complianceWeight) {
    }

    public record MonthlyResult(BigDecimal salesAmount, BigDecimal collectedAmount, BigDecimal costAmount,
                                BigDecimal collectionRate, BigDecimal grossMargin, String grade, String gradeSource,
                                BigDecimal baseRate, BigDecimal collectionFactor, BigDecimal gradeFactor,
                                BigDecimal bonusAmount, boolean grossMarginPass, boolean eligible,
                                Long ruleId, Long schemeId, BigDecimal threshold, BigDecimal floor) {
    }

    public record AnnualResult(BigDecimal salesAmount, BigDecimal grossProfit, String grade,
                               BigDecimal gradeFactor, BigDecimal salesRate, BigDecimal profitRate,
                               int months, BigDecimal amount, Long ruleId, Long schemeId) {
    }

    public Rule loadActiveRule() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, base_rate, collection_threshold, gross_margin_floor, team_rate
                FROM perf.bonus_rule WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1
                """);
        if (rows.isEmpty()) {
            return new Rule(null, "默认规则", DEFAULT_BASE_RATE, DEFAULT_THRESHOLD, DEFAULT_FLOOR,
                    new BigDecimal("0.0010"));
        }
        Map<String, Object> r = rows.get(0);
        return new Rule(longVal(r.get("id")), str(r.get("name")),
                decOr(r.get("base_rate"), DEFAULT_BASE_RATE),
                decOr(r.get("collection_threshold"), DEFAULT_THRESHOLD),
                decOr(r.get("gross_margin_floor"), DEFAULT_FLOOR),
                decOr(r.get("team_rate"), new BigDecimal("0.0010")));
    }

    public Scheme loadActiveScheme() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, sales_weight, collection_weight, profit_weight, compliance_weight
                FROM perf.eval_scheme WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1
                """);
        if (rows.isEmpty()) {
            return new Scheme(null, "默认方案", new BigDecimal("40"), new BigDecimal("30"),
                    new BigDecimal("20"), new BigDecimal("10"));
        }
        Map<String, Object> r = rows.get(0);
        return new Scheme(longVal(r.get("id")), str(r.get("name")),
                dec(r.get("sales_weight")), dec(r.get("collection_weight")),
                dec(r.get("profit_weight")), dec(r.get("compliance_weight")));
    }

    public MonthlyResult calculateMonthly(Rule rule, BigDecimal sales, BigDecimal collected,
                                          BigDecimal cost, String grade) {
        BigDecimal safeSales = sales == null ? BigDecimal.ZERO : sales;
        BigDecimal safeCollected = collected == null ? BigDecimal.ZERO : collected;
        BigDecimal safeCost = cost == null ? BigDecimal.ZERO : cost;
        String normalized = gradeOrFallback(grade);
        String source = normalizeGrade(grade) == null ? "DEFAULT_B" : "SNAPSHOT";
        BigDecimal baseRate = rule == null || rule.baseRate() == null ? DEFAULT_BASE_RATE : rule.baseRate();
        BigDecimal threshold = rule == null || rule.collectionThreshold() == null
                ? DEFAULT_THRESHOLD : rule.collectionThreshold();
        BigDecimal floor = rule == null || rule.grossMarginFloor() == null ? DEFAULT_FLOOR : rule.grossMarginFloor();
        BigDecimal collectionRate = pct(safeCollected, safeSales);
        BigDecimal grossMargin = pct(safeSales.subtract(safeCost), safeSales);
        BigDecimal collectionFactor;
        if (safeSales.signum() <= 0 || threshold.signum() <= 0
                || collectionRate.compareTo(threshold) < 0) {
            collectionFactor = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        } else {
            collectionFactor = collectionRate.divide(threshold, 4, RoundingMode.HALF_UP)
                    .min(MAX_COLLECTION_FACTOR);
        }
        BigDecimal gradeFactor = gradeFactor(normalized);
        boolean grossPass = safeSales.signum() > 0 && grossMargin.compareTo(floor) >= 0;
        boolean eligible = safeSales.signum() > 0 && grossPass && collectionFactor.signum() > 0;
        BigDecimal bonus = eligible
                ? safeSales.multiply(baseRate).multiply(collectionFactor).multiply(gradeFactor)
                .setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        return new MonthlyResult(safeSales, safeCollected, safeCost, collectionRate, grossMargin, normalized,
                source, baseRate, collectionFactor, gradeFactor, bonus, grossPass, eligible,
                rule == null ? null : rule.id(), null, threshold, floor);
    }

    public AnnualResult calculateAnnual(Rule rule, Scheme scheme, BigDecimal sales, BigDecimal grossProfit,
                                        String grade, int months) {
        BigDecimal safeSales = sales == null ? BigDecimal.ZERO : sales;
        BigDecimal safeProfit = grossProfit == null ? BigDecimal.ZERO : grossProfit;
        String normalized = gradeOrFallback(grade);
        BigDecimal factor = gradeFactor(normalized);
        int clampedMonths = Math.max(0, Math.min(12, months));
        BigDecimal raw = safeSales.multiply(ANNUAL_SALES_RATE)
                .add(safeProfit.multiply(ANNUAL_PROFIT_RATE))
                .multiply(factor)
                .multiply(BigDecimal.valueOf(clampedMonths))
                .divide(BigDecimal.valueOf(12), 6, RoundingMode.HALF_UP);
        if (raw.signum() < 0) raw = BigDecimal.ZERO;
        BigDecimal amount = raw.setScale(2, RoundingMode.HALF_UP);
        return new AnnualResult(safeSales, safeProfit, normalized, factor, ANNUAL_SALES_RATE, ANNUAL_PROFIT_RATE,
                clampedMonths, amount, rule == null ? null : rule.id(), scheme == null ? null : scheme.id());
    }

    public static String normalizeGrade(String raw) {
        if (raw == null) return null;
        String g = raw.trim().toUpperCase();
        return GRADES.contains(g) ? g : null;
    }

    public static String gradeOrFallback(String raw) {
        String g = normalizeGrade(raw);
        return g == null ? "B" : g;
    }

    public static BigDecimal gradeFactor(String grade) {
        return switch (gradeOrFallback(grade)) {
            case "S" -> new BigDecimal("1.20");
            case "A" -> new BigDecimal("1.10");
            case "B" -> BigDecimal.ONE;
            case "C" -> new BigDecimal("0.80");
            default -> new BigDecimal("0.50");
        };
    }

    /** 追回抵扣：净额 = max(0, 应发 - 可抵扣追回)，返回 [扣除额, 净额]。 */
    public static BigDecimal[] applyClawback(BigDecimal bonus, BigDecimal clawback) {
        BigDecimal safeBonus = bonus == null ? BigDecimal.ZERO : bonus.max(BigDecimal.ZERO);
        BigDecimal safeClawback = clawback == null ? BigDecimal.ZERO : clawback.max(BigDecimal.ZERO);
        BigDecimal deducted = safeClawback.min(safeBonus).setScale(2, RoundingMode.HALF_UP);
        BigDecimal net = safeBonus.subtract(deducted).setScale(2, RoundingMode.HALF_UP);
        return new BigDecimal[]{deducted, net};
    }

    private BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        return a.multiply(BigDecimal.valueOf(100)).divide(b, 2, RoundingMode.HALF_UP);
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }

    private BigDecimal decOr(Object o, BigDecimal fallback) {
        if (o == null) return fallback;
        try {
            return new BigDecimal(String.valueOf(o));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private Long longVal(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
