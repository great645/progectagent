package com.jiangwei.platform.salesperformance;

import com.jiangwei.platform.finance.BonusCalculator;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SalesPerformanceServiceTest {

    private final BonusCalculator.Rule rule = new BonusCalculator.Rule(
            1L, "回款/毛利驱动奖金规则", new BigDecimal("0.0050"), new BigDecimal("80"),
            new BigDecimal("30"), new BigDecimal("0.0010"));
    private final BonusCalculator.Scheme scheme = new BonusCalculator.Scheme(
            1L, "2026 年 ToB 销售绩效方案", new BigDecimal("40"), new BigDecimal("30"),
            new BigDecimal("20"), new BigDecimal("10"));

    private BonusCalculator.MonthlyResult result(String grade, String bonus) {
        return new BonusCalculator.MonthlyResult(
                new BigDecimal("133995"), new BigDecimal("133995"), new BigDecimal("50490"),
                new BigDecimal("100.00"), new BigDecimal("62.32"), grade, "SNAPSHOT",
                new BigDecimal("0.0050"), new BigDecimal("1.2000"), new BigDecimal("1.10"),
                new BigDecimal(bonus), true, true, 1L, 1L,
                new BigDecimal("80"), new BigDecimal("30"));
    }

    private Map<String, Object> target() {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("rep_id", 8L);
        t.put("region_id", 3L);
        t.put("target_revenue", new BigDecimal("120000"));
        t.put("rep_name", "张磊");
        t.put("region_name", "华北区");
        return t;
    }

    private Map<String, Object> fact() {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("sales_amount", new BigDecimal("133995.00"));
        f.put("cost_amount", new BigDecimal("50490.00"));
        f.put("collected", new BigDecimal("133995.00"));
        f.put("invoice_count", 2L);
        return f;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> setup(BonusCalculator calc, JdbcTemplate jdbc, Map<String, Object> persistedRow) {
        when(calc.loadActiveRule()).thenReturn(rule);
        when(calc.loadActiveScheme()).thenReturn(scheme);
        when(jdbc.queryForList(contains("FROM perf.sales_target_plan"), any(Object[].class)))
                .thenReturn(List.of(target()));
        Map<String, Object> rating = new LinkedHashMap<>();
        rating.put("rep_id", 8L);
        rating.put("new_grade", "A");
        when(jdbc.queryForList(contains("FROM perf.rating_adjustment"), any(Object[].class)))
                .thenReturn(List.of(rating));
        when(jdbc.queryForList(contains("FROM perf.monthly_bonus"), any(Object[].class)))
                .thenReturn(persistedRow == null ? List.of() : List.of(persistedRow));
        when(jdbc.queryForMap(contains("FROM public.fin_invoice"), any(Object[].class))).thenReturn(fact());
        when(jdbc.queryForList(contains("FROM perf.bonus_clawback_ledger"), any(Object[].class)))
                .thenReturn(List.of());
        Map<String, Object> row = new SalesPerformanceService(jdbc, calc)
                .overview("2026-11", "ADMIN", null, null);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) row.get("rows");
        return rows.get(0);
    }

    @Test
    void trialBonusUsesApprovedRatingAndBonusCalculatorSameAsBonusPage() {
        BonusCalculator calc = mock(BonusCalculator.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(calc.calculateMonthly(eq(rule), any(BigDecimal.class), any(BigDecimal.class),
                any(BigDecimal.class), eq("A"))).thenReturn(result("A", "884.37"));

        Map<String, Object> row = setup(calc, jdbc, null);
        assertEquals("A", row.get("grade"));
        assertEquals("A", row.get("bonusGrade"));
        assertEquals(new BigDecimal("884.37"), row.get("bonusAmount"));
        assertEquals(new BigDecimal("884.37"), row.get("trialBonusAmount"));
        assertFalse((Boolean) row.get("bonusFinal"));
        assertEquals("TRIAL", row.get("bonusSource"));
        assertEquals("NOT_GENERATED", row.get("bonusStatus"));
        assertEquals("APPROVED_RATING", row.get("gradeSource"));
        assertTrue(row.get("scoreGrade") != null);
    }

    @Test
    void persistedSnapshotWinsOverLiveTrial() {
        BonusCalculator calc = mock(BonusCalculator.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(calc.calculateMonthly(eq(rule), any(BigDecimal.class), any(BigDecimal.class),
                any(BigDecimal.class), eq("A"))).thenReturn(result("A", "900.00"));
        Map<String, Object> persisted = new LinkedHashMap<>();
        persisted.put("rep_id", 8L);
        persisted.put("bonus_amount", new BigDecimal("884.37"));
        persisted.put("net_amount", new BigDecimal("764.37"));
        persisted.put("grade", "A");
        persisted.put("status", "PENDING_PAYROLL");
        persisted.put("clawback_amount", new BigDecimal("120.00"));

        Map<String, Object> row = setup(calc, jdbc, persisted);
        assertEquals(new BigDecimal("884.37"), row.get("bonusAmount"));
        assertEquals(new BigDecimal("900.00"), row.get("trialBonusAmount"));
        assertEquals(true, row.get("bonusFinal"));
        assertEquals("PERSISTED", row.get("bonusSource"));
        assertEquals("PENDING_PAYROLL", row.get("bonusStatus"));
        assertEquals(new BigDecimal("764.37"), row.get("netAmount"));
        assertEquals(new BigDecimal("120.00"), row.get("clawbackAmount"));
    }
}
