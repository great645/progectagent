package com.jiangwei.platform.finance;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BonusCalculatorTest {

    private final BonusCalculator calculator = new BonusCalculator(null);
    private final BonusCalculator.Rule rule = new BonusCalculator.Rule(
            1L, "test", new BigDecimal("0.0050"), new BigDecimal("80"),
            new BigDecimal("30"), new BigDecimal("0.0010"));
    private final BonusCalculator.Scheme scheme = new BonusCalculator.Scheme(
            1L, "scheme", new BigDecimal("40"), new BigDecimal("30"),
            new BigDecimal("20"), new BigDecimal("10"));

    @Test
    void monthlyFormulaUsesBaseRateCollectionFactorAndGradeFactor() {
        BonusCalculator.MonthlyResult r = calculator.calculateMonthly(rule,
                new BigDecimal("100000"), new BigDecimal("100000"), new BigDecimal("60000"), "a");
        assertEquals("A", r.grade());
        assertDecimal("100.00", r.collectionRate());
        assertDecimal("1.2000", r.collectionFactor());
        assertDecimal("1.10", r.gradeFactor());
        // 100000 * 0.005 * 1.2 * 1.1 = 660.00
        assertEquals(new BigDecimal("660.00"), r.bonusAmount());
        assertTrue(r.grossMarginPass());
        assertTrue(r.eligible());

        BonusCalculator.MonthlyResult b = calculator.calculateMonthly(rule,
                new BigDecimal("100000"), new BigDecimal("100000"), new BigDecimal("60000"), "B");
        assertEquals(new BigDecimal("600.00"), b.bonusAmount());
    }

    @Test
    void monthlyCollectionBelowThresholdIsZero() {
        BonusCalculator.MonthlyResult r = calculator.calculateMonthly(rule,
                new BigDecimal("100000"), new BigDecimal("79000"), new BigDecimal("50000"), "A");
        assertEquals(new BigDecimal("79.00"), r.collectionRate());
        assertDecimal("0.0000", r.collectionFactor());
        assertEquals(new BigDecimal("0.00"), r.bonusAmount());
        assertFalse(r.eligible());
    }

    @Test
    void monthlyCollectionFactorIsCappedAt120Percent() {
        BonusCalculator.MonthlyResult r = calculator.calculateMonthly(rule,
                new BigDecimal("100000"), new BigDecimal("150000"), new BigDecimal("50000"), "A");
        assertDecimal("1.2000", r.collectionFactor());
        assertEquals(new BigDecimal("660.00"), r.bonusAmount());
    }

    @Test
    void monthlyGrossMarginBelowsFloorIsZero() {
        BonusCalculator.MonthlyResult r = calculator.calculateMonthly(rule,
                new BigDecimal("100000"), new BigDecimal("100000"), new BigDecimal("80000"), "A");
        assertEquals(new BigDecimal("20.00"), r.grossMargin());
        assertFalse(r.grossMarginPass());
        assertEquals(new BigDecimal("0.00"), r.bonusAmount());
    }

    @Test
    void gradeFactorsAndInvalidGradeFallback() {
        assertEquals(new BigDecimal("1.20"), BonusCalculator.gradeFactor("S"));
        assertEquals(new BigDecimal("1.10"), BonusCalculator.gradeFactor("a"));
        assertDecimal("1.00", BonusCalculator.gradeFactor("B"));
        assertEquals(new BigDecimal("0.80"), BonusCalculator.gradeFactor("C"));
        assertEquals(new BigDecimal("0.50"), BonusCalculator.gradeFactor("D"));
        // 非法评级不按 D 处理，归一为默认 B
        assertEquals("B", BonusCalculator.gradeOrFallback("X"));
        assertEquals("A", BonusCalculator.normalizeGrade(" a "));
    }

    @Test
    void annualFormulaUsesTenureMonthsAndClampsNegative() {
        BonusCalculator.AnnualResult full = calculator.calculateAnnual(rule, scheme,
                new BigDecimal("1000000"), new BigDecimal("300000"), "A", 12);
        // (1000000*0.002 + 300000*0.01) * 1.1 = 5500.00
        assertEquals(new BigDecimal("5500.00"), full.amount());
        BonusCalculator.AnnualResult half = calculator.calculateAnnual(rule, scheme,
                new BigDecimal("1000000"), new BigDecimal("300000"), "A", 6);
        assertEquals(new BigDecimal("2750.00"), half.amount());
        BonusCalculator.AnnualResult none = calculator.calculateAnnual(rule, scheme,
                new BigDecimal("1000000"), new BigDecimal("300000"), "A", 0);
        assertEquals(new BigDecimal("0.00"), none.amount());
        BonusCalculator.AnnualResult loss = calculator.calculateAnnual(rule, scheme,
                new BigDecimal("100000"), new BigDecimal("-900000"), "B", 12);
        assertEquals(new BigDecimal("0.00"), loss.amount());
    }

    @Test
    void clawbackDeductionCapsAtBonus() {
        BigDecimal[] applied = BonusCalculator.applyClawback(new BigDecimal("884.37"), new BigDecimal("120"));
        assertEquals(new BigDecimal("120.00"), applied[0]);
        assertEquals(new BigDecimal("764.37"), applied[1]);

        BigDecimal[] capped = BonusCalculator.applyClawback(new BigDecimal("100"), new BigDecimal("500"));
        assertEquals(new BigDecimal("100.00"), capped[0]);
        assertEquals(new BigDecimal("0.00"), capped[1]);
    }

    private void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual),
                "expected " + expected + " but was " + actual);
    }
}
