package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import com.jiangwei.platform.audit.AuditLogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 绩效奖金：
 * 月度奖金 = 销售额 × 0.5% × 回款系数 × 评级系数
 * 年终奖 = (年度销售额 × 0.2% + 年度毛利 × 1%) × 年度评级系数 × 在职月数/12
 * 评级调整：部门主管 → 财务主管；年终奖：部门主管 → 财务主管 → 管理层。
 */
@Service
@RequiredArgsConstructor
public class BonusWorkflowService {

    private static final BigDecimal BASE_RATE = new BigDecimal("0.0050");
    private static final BigDecimal ANNUAL_SALES_RATE = new BigDecimal("0.0020");
    private static final BigDecimal ANNUAL_PROFIT_RATE = new BigDecimal("0.0100");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public Map<String, Object> overview(String month, int year) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", month);
        result.put("year", year);
        result.put("monthly", monthlyRows(month));
        result.put("annual", annualRows(year));
        result.put("ratings", ratings());
        result.put("annualRows", annualBonusRows(year));
        result.put("departmentBonus", departmentBonus(month));
        result.put("departmentFormula", "部门奖金 = 岗位绩效基数 × 部门 KPI 系数；适用于财务、供应链、研发、管理层等非销售部门");
        result.put("formula", Map.of(
                "monthly", "月度奖金 = 销售额 × 0.5% × 回款系数 × 评级系数（回款率<80%时回款系数=0；≥80%时=min(1.2,回款率/80%)）",
                "annual", "年终奖 =（年度销售额 × 0.2% + 年度毛利 × 1%）× 年度评级系数 × 在职月数 ÷ 12",
                "gradeFactor", "S=1.2，A=1.1，B=1.0，C=0.8，D=0.5"
        ));
        return result;
    }

    public List<Map<String, Object>> monthlyRows(String month) {
        List<Map<String, Object>> facts = jdbcTemplate.queryForList("""
                SELECT i.rep_id, u.display_name AS rep_name, r.name AS region_name,
                       SUM(i.amount) sales_amount, SUM(i.cost_amount) cost_amount,
                       SUM(i.paid_amount) collected
                FROM public.fin_invoice i
                LEFT JOIN public.sys_user u ON u.id = i.rep_id
                LEFT JOIN sales.sales_region r ON r.id = i.region_id
                WHERE to_char(i.issue_date, 'YYYY-MM') = ? AND i.rep_id IS NOT NULL
                GROUP BY i.rep_id, u.display_name, r.name
                ORDER BY sales_amount DESC
                """, month);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> f : facts) {
            BigDecimal sales = dec(f.get("sales_amount"));
            BigDecimal collected = dec(f.get("collected"));
            BigDecimal cost = dec(f.get("cost_amount"));
            long repId = ((Number) f.get("rep_id")).longValue();
            String grade = latestGrade(repId);
            BigDecimal collectionRate = pct(collected, sales);
            BigDecimal grossMargin = pct(sales.subtract(cost), sales);
            BigDecimal collectionFactor = collectionRate.compareTo(BigDecimal.valueOf(80)) < 0
                    ? BigDecimal.ZERO : min(collectionRate.divide(BigDecimal.valueOf(80), 4, RoundingMode.HALF_UP), BigDecimal.valueOf(1.2));
            BigDecimal gradeFactor = gradeFactor(grade);
            BigDecimal bonus = sales.multiply(BASE_RATE).multiply(collectionFactor).multiply(gradeFactor)
                    .setScale(2, RoundingMode.HALF_UP);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repId", repId);
            row.put("repName", f.get("rep_name"));
            row.put("regionName", f.get("region_name"));
            row.put("salesAmount", sales);
            row.put("collectionRate", collectionRate);
            row.put("grossMargin", grossMargin);
            row.put("grade", grade);
            row.put("baseRate", BASE_RATE);
            row.put("collectionFactor", collectionFactor);
            row.put("gradeFactor", gradeFactor);
            row.put("bonusAmount", bonus);
            rows.add(row);
        }
        return rows;
    }

    public List<Map<String, Object>> annualRows(int year) {
        List<Map<String, Object>> facts = jdbcTemplate.queryForList("""
                SELECT i.rep_id, u.display_name AS rep_name,
                       SUM(i.amount) sales_amount, SUM(i.cost_amount) cost_amount
                FROM public.fin_invoice i
                LEFT JOIN public.sys_user u ON u.id = i.rep_id
                WHERE to_char(i.issue_date, 'YYYY') = ? AND i.rep_id IS NOT NULL
                GROUP BY i.rep_id, u.display_name
                ORDER BY sales_amount DESC
                """, String.valueOf(year));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> f : facts) {
            BigDecimal sales = dec(f.get("sales_amount"));
            BigDecimal cost = dec(f.get("cost_amount"));
            BigDecimal gross = sales.subtract(cost);
            long repId = ((Number) f.get("rep_id")).longValue();
            String grade = latestGrade(repId);
            BigDecimal amount = sales.multiply(ANNUAL_SALES_RATE).add(gross.multiply(ANNUAL_PROFIT_RATE))
                    .multiply(gradeFactor(grade)).setScale(2, RoundingMode.HALF_UP);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repId", repId);
            row.put("repName", f.get("rep_name"));
            row.put("salesAmount", sales);
            row.put("grossProfit", gross);
            row.put("annualGrade", grade);
            row.put("months", 12);
            row.put("amount", amount);
            rows.add(row);
        }
        return rows;
    }

    public List<Map<String, Object>> annualBonusRows(int year) {
        return jdbcTemplate.queryForList("""
                SELECT a.*, u.display_name AS rep_name
                FROM perf.annual_bonus a LEFT JOIN public.sys_user u ON u.id = a.rep_id
                WHERE a.year = ? ORDER BY a.id DESC
                """, year);
    }

    public List<Map<String, Object>> ratings() {
        return jdbcTemplate.queryForList("""
                SELECT r.*, u.display_name AS rep_name
                FROM perf.rating_adjustment r LEFT JOIN public.sys_user u ON u.id = r.rep_id
                ORDER BY r.id DESC
                """);
    }

    public List<Map<String, Object>> departmentBonus(String month) {
        return jdbcTemplate.queryForList("""
                SELECT * FROM perf.department_bonus
                WHERE to_char(period_month, 'YYYY-MM') = ?
                ORDER BY id
                """, month);
    }

    @Transactional
    public Map<String, Object> createRating(Map<String, Object> body) {
        String period = String.valueOf(body.getOrDefault("periodMonth", "2026-11"));
        jdbcTemplate.update("""
                INSERT INTO perf.rating_adjustment (rep_id, period_month, old_grade, new_grade, reason, status)
                VALUES (?, ?::date, ?, ?, ?, 'PENDING_DEPT')
                """, num(body.get("repId")), period + "-01", body.getOrDefault("oldGrade", ""),
                body.getOrDefault("newGrade", "B"), body.getOrDefault("reason", ""));
        return Map.of("status", "PENDING_DEPT");
    }

    public Map<String, Object> approveRating(long id, String stage) {
        if ("DEPT".equalsIgnoreCase(stage)) {
            jdbcTemplate.update("""
                    UPDATE perf.rating_adjustment
                    SET status = 'PENDING_FINANCE', dept_approved_by = 'dept', dept_approved_at = now()
                    WHERE id = ? AND status = 'PENDING_DEPT'
                    """, id);
            auditLogService.log("RATING_DEPT_APPROVE", "perf.rating_adjustment", id, "部门主管通过绩效评级调整");
            return Map.of("id", id, "status", "PENDING_FINANCE");
        }
        jdbcTemplate.update("""
                UPDATE perf.rating_adjustment
                SET status = 'APPROVED', finance_approved_by = 'finance', finance_approved_at = now()
                WHERE id = ? AND status = 'PENDING_FINANCE'
                """, id);
        auditLogService.log("RATING_FINANCE_APPROVE", "perf.rating_adjustment", id, "财务主管批准绩效评级调整");
        return Map.of("id", id, "status", "APPROVED");
    }

    @Transactional
    public Map<String, Object> generateMonthly(String month) {
        List<Map<String, Object>> rows = monthlyRows(month);
        jdbcTemplate.update("DELETE FROM perf.monthly_bonus WHERE to_char(period_month,'YYYY-MM') = ?", month);
        for (Map<String, Object> r : rows) {
            jdbcTemplate.update("""
                    INSERT INTO perf.monthly_bonus
                    (period_month, rep_id, sales_amount, collection_rate, gross_margin, grade,
                     base_rate, collection_factor, grade_factor, bonus_amount)
                    VALUES (?::date, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, month + "-01", r.get("repId"), r.get("salesAmount"), r.get("collectionRate"),
                    r.get("grossMargin"), r.get("grade"), r.get("baseRate"), r.get("collectionFactor"),
                    r.get("gradeFactor"), r.get("bonusAmount"));
        }
        auditLogService.log("BONUS_MONTHLY_GENERATE", "perf.monthly_bonus", month,
                "生成 " + month + " 月度奖金 " + rows.size() + " 条");
        return Map.of("generated", rows.size(), "month", month);
    }
    @Transactional
    public Map<String, Object> generateAnnual(int year) {
        List<Map<String, Object>> rows = annualRows(year);
        jdbcTemplate.update("DELETE FROM perf.annual_bonus WHERE year = ?", year);
        for (Map<String, Object> r : rows) {
            jdbcTemplate.update("""
                    INSERT INTO perf.annual_bonus
                    (year, rep_id, sales_amount, gross_profit, annual_grade, months, amount, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING_DEPT')
                    """, year, r.get("repId"), r.get("salesAmount"), r.get("grossProfit"),
                    r.get("annualGrade"), 12, r.get("amount"));
        }
        auditLogService.log("BONUS_ANNUAL_GENERATE", "perf.annual_bonus", year,
                "生成 " + year + " 年终奖 " + rows.size() + " 条");
        return Map.of("generated", rows.size(), "year", year);
    }

    public Map<String, Object> approveAnnual(long id, String stage) {
        if ("DEPT".equalsIgnoreCase(stage)) {
            jdbcTemplate.update("""
                    UPDATE perf.annual_bonus SET dept_status = 'APPROVED', status = 'PENDING_FINANCE',
                           dept_approved_by = '部门主管', dept_approved_at = now()
                    WHERE id = ? AND status = 'PENDING_DEPT'
                    """, id);
            return Map.of("id", id, "status", "PENDING_FINANCE");
        }
        if ("FINANCE".equalsIgnoreCase(stage)) {
            jdbcTemplate.update("""
                    UPDATE perf.annual_bonus SET finance_status = 'APPROVED', status = 'PENDING_MANAGEMENT',
                           finance_approved_by = '财务主管', finance_approved_at = now()
                    WHERE id = ? AND status = 'PENDING_FINANCE'
                    """, id);
            return Map.of("id", id, "status", "PENDING_MANAGEMENT");
        }
        jdbcTemplate.update("""
                UPDATE perf.annual_bonus SET management_status = 'APPROVED', status = 'APPROVED',
                       management_approved_by = '管理层', management_approved_at = now()
                WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                """, id);
        auditLogService.log("ANNUAL_BONUS_APPROVE", "perf.annual_bonus", id, "管理层批准年终奖");
        return Map.of("id", id, "status", "APPROVED");
    }

    private String latestGrade(long repId) {
        List<String> grades = jdbcTemplate.queryForList("""
                SELECT new_grade FROM perf.rating_adjustment
                WHERE rep_id = ? AND status = 'APPROVED'
                ORDER BY period_month DESC, id DESC LIMIT 1
                """, String.class, repId);
        return grades.isEmpty() ? "B" : grades.get(0);
    }

    private BigDecimal gradeFactor(String grade) {
        return switch (grade) {
            case "S" -> new BigDecimal("1.20");
            case "A" -> new BigDecimal("1.10");
            case "B" -> BigDecimal.ONE;
            case "C" -> new BigDecimal("0.80");
            default -> new BigDecimal("0.50");
        };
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

    private Long num(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : Long.valueOf(String.valueOf(o));
    }
}
