package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 绩效奖金（WP1.5）：唯一计算器 BonusCalculator；perf.monthly_bonus/annual_bonus 为持久化事实表；
 * 评级按目标期间及之前最新 APPROVED 记录，生成时快照；已审批/已支付记录不删除不重算。
 */
@Service
@RequiredArgsConstructor
public class BonusWorkflowService {

    private static final String PENDING_DEPT = "PENDING_DEPT";
    private static final String PENDING_FINANCE = "PENDING_FINANCE";
    private static final String PENDING_MANAGEMENT = "PENDING_MANAGEMENT";
    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final BonusCalculator calculator;
    private final PayrollWorkflowService payrollWorkflowService;
    private final FinExpenseService finExpenseService;

    // ------------------------------------------------------------------ 期间

    public String resolveMonth(String month) {
        if (month != null && !month.isBlank()) return PeriodSupport.requireMonth(month);
        String current = PeriodSupport.currentMonth();
        if (monthHasInvoices(current)) return current;
        String demo = PeriodSupport.DEMO_MONTH;
        if (!current.equals(demo) && monthHasInvoices(demo)) return demo;
        return current;
    }

    public int resolveYear(Integer year) {
        if (year != null) return PeriodSupport.requireYear(year);
        int current = PeriodSupport.currentYear();
        if (yearHasInvoices(current)) return current;
        if (current != PeriodSupport.DEMO_YEAR && yearHasInvoices(PeriodSupport.DEMO_YEAR)) {
            return PeriodSupport.DEMO_YEAR;
        }
        return current;
    }

    private boolean monthHasInvoices(String month) {
        Long c = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY-MM') = ?
                """, Long.class, month);
        return c != null && c > 0;
    }

    private boolean yearHasInvoices(int year) {
        Long c = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.fin_invoice WHERE to_char(issue_date, 'YYYY') = ?
                """, Long.class, String.valueOf(year));
        return c != null && c > 0;
    }

    // ------------------------------------------------------------------ 页面数据

    public Map<String, Object> overview(String month, int year) {
        return overview(month, year, null, null);
    }

    public Map<String, Object> overview(String month, int year, Long scopeRepId) {
        return overview(month, year, scopeRepId, null);
    }

    /**
     * 奖金数据范围：SALES_REP 本人（repId）、SALES_MANAGER 本大区（regionId）、
     * SALES_DIRECTOR/FINANCE/MANAGEMENT/ADMIN 全量（两者均为 null）。
     */
    public Map<String, Object> overview(String month, int year, Long scopeRepId, Long scopeRegionId) {
        String requestedMonth = month;
        Integer requestedYear = year <= 0 ? null : year;
        String m = resolveMonth(month);
        int y = resolveYear(requestedYear);
        BonusCalculator.Rule rule = calculator.loadActiveRule();
        BonusCalculator.Scheme scheme = calculator.loadActiveScheme();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("year", y);
        result.put("demoFallback", (requestedMonth == null || requestedMonth.isBlank()) && !m.equals(PeriodSupport.currentMonth()));
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("repId", scopeRepId);
        scope.put("regionId", scopeRegionId);
        scope.put("mode", scopeRepId != null ? "SELF" : (scopeRegionId != null ? "REGION" : "ALL"));
        result.put("scope", scope);
        result.put("monthly", monthlyRows(m, scopeRepId, scopeRegionId));
        result.put("annual", annualRows(y, scopeRepId, scopeRegionId));
        result.put("ratings", ratings(scopeRepId, scopeRegionId));
        result.put("annualRows", annualBonusRows(y, scopeRepId, scopeRegionId));
        // 部门奖金为非销售部门数据，销售受限范围不返回
        result.put("departmentBonus",
                scopeRepId == null && scopeRegionId == null ? departmentBonus(m) : List.of());
        result.put("departmentFormula", "部门奖金 = 岗位绩效基数 × 部门 KPI 系数 × KPI 得分/100；适用于财务、供应链、研发、管理层等非销售部门");
        result.put("clawbackLedger", clawbackLedger(scopeRepId, scopeRegionId));
        Map<String, Object> ruleMap = new LinkedHashMap<>();
        ruleMap.put("id", rule.id());
        ruleMap.put("name", rule.name());
        ruleMap.put("baseRate", rule.baseRate());
        ruleMap.put("collectionThreshold", rule.collectionThreshold());
        ruleMap.put("grossMarginFloor", rule.grossMarginFloor());
        ruleMap.put("teamRate", rule.teamRate());
        result.put("rule", ruleMap);
        Map<String, Object> schemeMap = new LinkedHashMap<>();
        schemeMap.put("id", scheme.id());
        schemeMap.put("name", scheme.name());
        schemeMap.put("salesWeight", scheme.salesWeight());
        schemeMap.put("collectionWeight", scheme.collectionWeight());
        schemeMap.put("profitWeight", scheme.profitWeight());
        schemeMap.put("complianceWeight", scheme.complianceWeight());
        result.put("scheme", schemeMap);
        result.put("formula", Map.of(
                "monthly", "月度奖金 = 销售额 × base_rate(" + rule.baseRate() + ") × 回款系数 × 评级系数；回款率 < "
                        + rule.collectionThreshold() + "% 时回款系数=0，否则 min(回款率/" + rule.collectionThreshold()
                        + "%, 1.2)；毛利率 < " + rule.grossMarginFloor() + "% 不发；评级取目标期间及之前最新已批准调整",
                "annual", "年终奖 =（年度销售额 × 0.2% + 年度毛利 × 1%）× 年度评级系数 × 在职月数 ÷ 12；年度评级取该年度内最新已批准调整，无则取年度末前最新已批准调整",
                "gradeFactor", "S=1.2，A=1.1，B=1.0，C=0.8，D=0.5"
        ));
        return result;
    }

    public List<Map<String, Object>> monthlyRows(String month) {
        return monthlyRows(month, null, null);
    }

    public List<Map<String, Object>> monthlyRows(String month, Long scopeRepId) {
        return monthlyRows(month, scopeRepId, null);
    }

    public List<Map<String, Object>> monthlyRows(String month, Long scopeRepId, Long scopeRegionId) {
        String m = resolveMonth(month);
        BonusCalculator.Rule rule = calculator.loadActiveRule();
        BonusCalculator.Scheme scheme = calculator.loadActiveScheme();
        LocalDate monthStart = LocalDate.parse(m + "-01");
        LocalDate monthEnd = YearMonth.parse(m).atEndOfMonth();
        Map<Long, String> grades = approvedGradesAsOf(monthEnd);

        List<Object> args = new ArrayList<>();
        args.add(m);
        String factSql = """
                SELECT i.rep_id, u.display_name AS rep_name, r.name AS region_name,
                       SUM(i.amount) sales_amount, SUM(i.cost_amount) cost_amount,
                       SUM(i.paid_amount) collected
                FROM public.fin_invoice i
                LEFT JOIN public.sys_user u ON u.id = i.rep_id
                LEFT JOIN sales.sales_region r ON r.id = i.region_id
                WHERE to_char(i.issue_date, 'YYYY-MM') = ? AND i.rep_id IS NOT NULL
                """ + repScopeSql("i.rep_id", scopeRepId, scopeRegionId) + """
                GROUP BY i.rep_id, u.display_name, r.name
                ORDER BY sales_amount DESC
                """;
        addScopeArgs(args, scopeRepId, scopeRegionId);
        List<Map<String, Object>> facts = jdbcTemplate.queryForList(factSql, args.toArray());

        List<Object> pArgs = new ArrayList<>();
        pArgs.add(m);
        String persistedSql = """
                SELECT b.*, u.display_name AS rep_name, r.name AS region_name
                FROM perf.monthly_bonus b
                LEFT JOIN public.sys_user u ON u.id = b.rep_id
                LEFT JOIN sales.sales_region r ON r.id = u.region_id
                WHERE to_char(b.period_month, 'YYYY-MM') = ?
                """ + repScopeSql("b.rep_id", scopeRepId, scopeRegionId) + " ORDER BY b.id";
        addScopeArgs(pArgs, scopeRepId, scopeRegionId);
        List<Map<String, Object>> persistedRows = jdbcTemplate.queryForList(persistedSql, pArgs.toArray());
        Map<Long, Map<String, Object>> persisted = new LinkedHashMap<>();
        for (Map<String, Object> p : persistedRows) {
            persisted.put(((Number) p.get("rep_id")).longValue(), p);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (Map<String, Object> f : facts) {
            long repId = ((Number) f.get("rep_id")).longValue();
            seen.add(repId);
            BigDecimal sales = dec(f.get("sales_amount"));
            BigDecimal collected = dec(f.get("collected"));
            BigDecimal cost = dec(f.get("cost_amount"));
            String gradeAsOf = grades.getOrDefault(repId, "B");
            BonusCalculator.MonthlyResult trial = calculator.calculateMonthly(rule, sales, collected, cost, gradeAsOf);
            Map<String, Object> p = persisted.get(repId);
            Map<String, Object> row;
            if (p != null) {
                row = persistedMonthlyRow(p, trial, f.get("rep_name"), f.get("region_name"));
            } else {
                row = trialMonthlyRow(repId, f.get("rep_name"), f.get("region_name"), trial, scheme);
            }
            rows.add(row);
        }
        for (Map.Entry<Long, Map<String, Object>> e : persisted.entrySet()) {
            if (seen.contains(e.getKey())) continue;
            Map<String, Object> p = e.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repId", e.getKey());
            row.put("repName", p.get("rep_name"));
            row.put("regionName", p.get("region_name"));
            row.put("salesAmount", dec(p.get("sales_amount")));
            row.put("collectionRate", dec(p.get("collection_rate")));
            row.put("grossMargin", dec(p.get("gross_margin")));
            row.put("grade", p.get("grade"));
            row.put("baseRate", p.get("base_rate"));
            row.put("collectionFactor", p.get("collection_factor"));
            row.put("gradeFactor", p.get("grade_factor"));
            row.put("bonusAmount", dec(p.get("bonus_amount")));
            row.put("clawbackAmount", dec(p.get("clawback_amount")));
            row.put("netAmount", p.get("net_amount") == null ? dec(p.get("bonus_amount")) : dec(p.get("net_amount")));
            row.put("status", p.get("status"));
            row.put("generated", true);
            row.put("source", "PERSISTED");
            row.put("payrollAdjustmentId", p.get("payroll_adjustment_id"));
            rows.add(row);
        }
        return rows;
    }

    private Map<String, Object> persistedMonthlyRow(Map<String, Object> p, BonusCalculator.MonthlyResult trial,
                                                    Object fallbackName, Object fallbackRegion) {
        Map<String, Object> row = new LinkedHashMap<>();
        long repId = ((Number) p.get("rep_id")).longValue();
        row.put("repId", repId);
        row.put("repName", p.get("rep_name") != null ? p.get("rep_name") : fallbackName);
        row.put("regionName", p.get("region_name") != null ? p.get("region_name") : fallbackRegion);
        row.put("salesAmount", dec(p.get("sales_amount")));
        row.put("collectionRate", dec(p.get("collection_rate")));
        row.put("grossMargin", dec(p.get("gross_margin")));
        row.put("grade", p.get("grade"));
        row.put("baseRate", p.get("base_rate"));
        row.put("collectionFactor", p.get("collection_factor"));
        row.put("gradeFactor", p.get("grade_factor"));
        row.put("bonusAmount", dec(p.get("bonus_amount")));
        row.put("clawbackAmount", dec(p.get("clawback_amount")));
        row.put("netAmount", p.get("net_amount") == null ? dec(p.get("bonus_amount")) : dec(p.get("net_amount")));
        row.put("status", p.get("status"));
        row.put("generated", true);
        row.put("source", "PERSISTED");
        row.put("payrollAdjustmentId", p.get("payroll_adjustment_id"));
        // 已生成记录只读快照；trial 仅作为参考字段返回，不覆盖主金额
        if (trial != null) row.put("trialBonusAmount", trial.bonusAmount());
        return row;
    }

    private Map<String, Object> trialMonthlyRow(long repId, Object repName, Object regionName,
                                                BonusCalculator.MonthlyResult trial,
                                                BonusCalculator.Scheme scheme) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("repId", repId);
        row.put("repName", repName);
        row.put("regionName", regionName);
        row.put("salesAmount", trial.salesAmount());
        row.put("collectionRate", trial.collectionRate());
        row.put("grossMargin", trial.grossMargin());
        row.put("grade", trial.grade());
        row.put("baseRate", trial.baseRate());
        row.put("collectionFactor", trial.collectionFactor());
        row.put("gradeFactor", trial.gradeFactor());
        row.put("bonusAmount", trial.bonusAmount());
        row.put("clawbackAmount", BigDecimal.ZERO);
        row.put("netAmount", trial.bonusAmount());
        row.put("status", "NOT_GENERATED");
        row.put("generated", false);
        row.put("source", "TRIAL");
        row.put("trialBonusAmount", trial.bonusAmount());
        row.put("grossMarginPass", trial.grossMarginPass());
        row.put("eligible", trial.eligible());
        row.put("ruleId", trial.ruleId());
        row.put("schemeId", scheme.id());
        return row;
    }

    public List<Map<String, Object>> annualRows(int year) {
        return annualRows(year, null, null);
    }

    public List<Map<String, Object>> annualRows(int year, Long scopeRepId) {
        return annualRows(year, scopeRepId, null);
    }

    public List<Map<String, Object>> annualRows(int year, Long scopeRepId, Long scopeRegionId) {
        int y = resolveYear(year);
        BonusCalculator.Rule rule = calculator.loadActiveRule();
        BonusCalculator.Scheme scheme = calculator.loadActiveScheme();
        Map<Long, String> yearGrades = approvedGradesInYear(y);
        Map<Long, String> fallbackGrades = approvedGradesAsOf(LocalDate.of(y, 12, 31));

        List<Object> args = new ArrayList<>();
        args.add(String.valueOf(y));
        String factSql = """
                SELECT i.rep_id, u.display_name AS rep_name,
                       SUM(i.amount) sales_amount, SUM(i.cost_amount) cost_amount
                FROM public.fin_invoice i
                LEFT JOIN public.sys_user u ON u.id = i.rep_id
                WHERE to_char(i.issue_date, 'YYYY') = ? AND i.rep_id IS NOT NULL
                """ + repScopeSql("i.rep_id", scopeRepId, scopeRegionId) + """
                GROUP BY i.rep_id, u.display_name
                ORDER BY sales_amount DESC
                """;
        addScopeArgs(args, scopeRepId, scopeRegionId);
        List<Map<String, Object>> facts = jdbcTemplate.queryForList(factSql, args.toArray());

        List<Object> pArgs = new ArrayList<>();
        pArgs.add(y);
        String persistedSql = """
                SELECT a.*, u.display_name AS rep_name
                FROM perf.annual_bonus a LEFT JOIN public.sys_user u ON u.id = a.rep_id
                WHERE a.year = ?
                """ + repScopeSql("a.rep_id", scopeRepId, scopeRegionId) + " ORDER BY a.id DESC";
        addScopeArgs(pArgs, scopeRepId, scopeRegionId);
        List<Map<String, Object>> persistedRows = jdbcTemplate.queryForList(persistedSql, pArgs.toArray());
        Map<Long, Map<String, Object>> persisted = new LinkedHashMap<>();
        for (Map<String, Object> p : persistedRows) {
            persisted.put(((Number) p.get("rep_id")).longValue(), p);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (Map<String, Object> f : facts) {
            long repId = ((Number) f.get("rep_id")).longValue();
            seen.add(repId);
            BigDecimal sales = dec(f.get("sales_amount"));
            BigDecimal gross = sales.subtract(dec(f.get("cost_amount")));
            String grade = yearGrades.getOrDefault(repId, fallbackGrades.getOrDefault(repId, "B"));
            int[] tenure = monthsInService(repId, y);
            BonusCalculator.AnnualResult trial = calculator.calculateAnnual(rule, scheme, sales, gross, grade, tenure[0]);
            Map<String, Object> p = persisted.get(repId);
            Map<String, Object> row;
            if (p != null) {
                row = new LinkedHashMap<>();
                row.put("repId", repId);
                row.put("repName", p.get("rep_name") != null ? p.get("rep_name") : f.get("rep_name"));
                row.put("salesAmount", dec(p.get("sales_amount")));
                row.put("grossProfit", dec(p.get("gross_profit")));
                row.put("annualGrade", p.get("annual_grade"));
                row.put("gradeFactor", BonusCalculator.gradeFactor(String.valueOf(p.get("annual_grade"))));
                row.put("months", p.get("months"));
                row.put("salesRate", p.get("sales_rate"));
                row.put("profitRate", p.get("profit_rate"));
                row.put("amount", dec(p.get("amount")));
                row.put("clawbackAmount", dec(p.get("clawback_amount")));
                row.put("netAmount", p.get("net_amount") == null ? dec(p.get("amount")) : dec(p.get("net_amount")));
                row.put("status", p.get("status"));
                row.put("generated", true);
                row.put("source", "PERSISTED");
                row.put("trialAmount", trial.amount());
                row.put("employeeMatched", tenure[1] == 1);
            } else {
                row = new LinkedHashMap<>();
                row.put("repId", repId);
                row.put("repName", f.get("rep_name"));
                row.put("salesAmount", trial.salesAmount());
                row.put("grossProfit", trial.grossProfit());
                row.put("annualGrade", trial.grade());
                row.put("gradeFactor", trial.gradeFactor());
                row.put("months", trial.months());
                row.put("salesRate", trial.salesRate());
                row.put("profitRate", trial.profitRate());
                row.put("amount", trial.amount());
                row.put("clawbackAmount", BigDecimal.ZERO);
                row.put("netAmount", trial.amount());
                row.put("status", "NOT_GENERATED");
                row.put("generated", false);
                row.put("source", "TRIAL");
                row.put("trialAmount", trial.amount());
                row.put("employeeMatched", tenure[1] == 1);
            }
            rows.add(row);
        }
        for (Map.Entry<Long, Map<String, Object>> e : persisted.entrySet()) {
            if (seen.contains(e.getKey())) continue;
            Map<String, Object> p = e.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repId", e.getKey());
            row.put("repName", p.get("rep_name"));
            row.put("salesAmount", dec(p.get("sales_amount")));
            row.put("grossProfit", dec(p.get("gross_profit")));
            row.put("annualGrade", p.get("annual_grade"));
            row.put("months", p.get("months"));
            row.put("amount", dec(p.get("amount")));
            row.put("clawbackAmount", dec(p.get("clawback_amount")));
            row.put("netAmount", p.get("net_amount") == null ? dec(p.get("amount")) : dec(p.get("net_amount")));
            row.put("status", p.get("status"));
            row.put("generated", true);
            row.put("source", "PERSISTED");
            rows.add(row);
        }
        return rows;
    }

    public List<Map<String, Object>> annualBonusRows(int year) {
        return annualBonusRows(year, null, null);
    }

    public List<Map<String, Object>> annualBonusRows(int year, Long scopeRepId) {
        return annualBonusRows(year, scopeRepId, null);
    }

    public List<Map<String, Object>> annualBonusRows(int year, Long scopeRepId, Long scopeRegionId) {
        List<Object> args = new ArrayList<>();
        args.add(year);
        String sql = """
                SELECT a.*, u.display_name AS rep_name
                FROM perf.annual_bonus a LEFT JOIN public.sys_user u ON u.id = a.rep_id
                WHERE a.year = ?
                """ + repScopeSql("a.rep_id", scopeRepId, scopeRegionId) + " ORDER BY a.id DESC";
        addScopeArgs(args, scopeRepId, scopeRegionId);
        return jdbcTemplate.queryForList(sql, args.toArray());
    }

    public List<Map<String, Object>> ratings() {
        return ratings(null, null);
    }

    public List<Map<String, Object>> ratings(Long scopeRepId) {
        return ratings(scopeRepId, null);
    }

    public List<Map<String, Object>> ratings(Long scopeRepId, Long scopeRegionId) {
        List<Object> args = new ArrayList<>();
        String sql = """
                SELECT r.*, u.display_name AS rep_name, cu.display_name AS created_by_name
                FROM perf.rating_adjustment r
                LEFT JOIN public.sys_user u ON u.id = r.rep_id
                LEFT JOIN public.sys_user cu ON cu.id = r.created_by_user_id
                WHERE 1 = 1
                """ + repScopeSql("r.rep_id", scopeRepId, scopeRegionId) + " ORDER BY r.id DESC";
        addScopeArgs(args, scopeRepId, scopeRegionId);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, args.toArray());
        List<Map<String, Object>> enriched = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            enriched.add(enrichRating(row));
        }
        return enriched;
    }

    /**
     * 评级调整展示审批链：部门/大区负责人（rep 所属部门负责人）→ 财务主管；
     * 禁止申请人本人审批自己的申请（dept/finance 节点均返回 409）。
     */
    private Map<String, Object> enrichRating(Map<String, Object> source) {
        Map<String, Object> row = new LinkedHashMap<>(source);
        Long repId = ApprovalChainLookup.asLong(row.get("rep_id"));
        ApprovalChainLookup.Approver dept = ApprovalChainLookup.deptApproverForRep(jdbcTemplate, repId);
        ApprovalChainLookup.Approver finance = ApprovalChainLookup.financeManager(jdbcTemplate);
        String deptApproverName = firstNonBlank(dept.name(), row.get("dept_approved_by"), "部门/大区负责人");
        String financeApproverName = firstNonBlank(finance.name(), row.get("finance_approved_by"), "财务主管");
        String createdByName = firstNonBlank(row.get("created_by_name"), row.get("created_by"),
                row.get("created_by_name"), "");
        row.put("createdByName", createdByName);
        row.put("deptApproverName", deptApproverName);
        row.put("financeApproverName", financeApproverName);
        row.put("deptApprovedBy", row.get("dept_approved_by"));
        row.put("deptApprovedAt", row.get("dept_approved_at"));
        row.put("financeApprovedBy", row.get("finance_approved_by"));
        row.put("financeApprovedAt", row.get("finance_approved_at"));
        String status = str(row.get("status"));
        row.put("statusLabel", ratingStatusLabel(status));

        CurrentActor.Actor actor = CurrentActor.current();
        Long actorEmployeeId = ApprovalChainLookup.byUserId(jdbcTemplate, actor.userId()).employeeId();
        Long createdByUserId = ApprovalChainLookup.asLong(row.get("created_by_user_id"));
        boolean selfCreated = actor.userId() != null && createdByUserId != null
                && actor.userId().equals(createdByUserId);
        boolean admin = actor.hasRole("ADMIN");
        List<Map<String, Object>> steps = new ArrayList<>();
        Map<String, Object> deptStep = ratingStep(1, "部门/大区负责人", deptApproverName,
                row.get("dept_approved_by"), row.get("dept_approved_at"), null, false, deptApproverName);
        Map<String, Object> financeStep = ratingStep(2, "财务主管", financeApproverName,
                row.get("finance_approved_by"), row.get("finance_approved_at"), null, false, financeApproverName);
        boolean deptPending = "PENDING_DEPT".equals(status) || "PENDING_DEPT_MANAGER".equals(status);
        boolean financePending = "PENDING_FINANCE".equals(status);
        if (deptPending) {
            deptStep.put("status", "PENDING");
            deptStep.put("statusLabel", "待审批");
            deptStep.put("current", true);
            deptStep.put("canAct", !selfCreated && (admin
                    || (dept.employeeId() != null && dept.employeeId().equals(actorEmployeeId))));
        } else if (financePending) {
            financeStep.put("status", "PENDING");
            financeStep.put("statusLabel", "待审批");
            financeStep.put("current", true);
            financeStep.put("canAct", !selfCreated && (admin || actor.hasRole("FINANCE")));
        }
        if (REJECTED.equals(status)) {
            Map<String, Object> target = "APPROVED".equals(deptStep.get("status")) ? financeStep : deptStep;
            target.put("status", "REJECTED");
            target.put("statusLabel", "已驳回");
            target.put("decidedAt", row.get("rejected_at"));
            target.put("comment", row.get("reject_reason"));
            target.put("decidedBy", row.get("rejected_by"));
        }
        if (APPROVED.equals(status)) {
            if (!"APPROVED".equals(deptStep.get("status"))) {
                deptStep.put("status", "APPROVED");
                deptStep.put("statusLabel", "已通过");
            }
        }
        steps.add(deptStep);
        steps.add(financeStep);
        row.put("steps", steps);
        Map<String, Object> current = null;
        for (Map<String, Object> step : steps) {
            if (Boolean.TRUE.equals(step.get("current"))) {
                current = step;
                break;
            }
        }
        row.put("currentStepLabel", current != null ? current.get("roleLabel") : ratingStatusLabel(status));
        row.put("currentApproverName", current != null ? current.get("approverName") : "");
        row.put("canApprove", steps.stream().anyMatch(s -> Boolean.TRUE.equals(s.get("canAct"))));
        return row;
    }

    private Map<String, Object> ratingStep(int stepNo, String roleLabel, String approverName,
                                           Object approvedBy, Object approvedAt, Object rejectedBy,
                                           boolean current, String expected) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("stepNo", stepNo);
        step.put("roleLabel", roleLabel);
        step.put("approverName", approverName);
        boolean approved = (approvedAt != null && !String.valueOf(approvedAt).isBlank())
                || (approvedBy != null && !String.valueOf(approvedBy).isBlank());
        step.put("status", approved ? "APPROVED" : "PENDING");
        step.put("statusLabel", approved ? "已通过" : "待审批");
        step.put("decidedAt", approvedAt);
        step.put("decidedBy", approvedBy);
        step.put("comment", null);
        step.put("current", current);
        step.put("expected", expected);
        step.put("canAct", false);
        return step;
    }

    private String ratingStatusLabel(String status) {
        if (status == null) return "未知";
        return switch (status) {
            case "PENDING_DEPT", "PENDING_DEPT_MANAGER", "PENDING_FINANCE" -> "审批中";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "CANCELLED" -> "已取消";
            default -> status;
        };
    }

    private String firstNonBlank(Object... values) {
        for (Object v : values) {
            if (v != null && !String.valueOf(v).isBlank()) {
                return String.valueOf(v);
            }
        }
        return "";
    }

    public List<Map<String, Object>> departmentBonus(String month) {
        String m = resolveMonth(month);
        return jdbcTemplate.queryForList("""
                SELECT * FROM perf.department_bonus
                WHERE to_char(period_month, 'YYYY-MM') = ?
                ORDER BY id
                """, m);
    }

    public List<Map<String, Object>> clawbackLedger(Long scopeRepId) {
        return clawbackLedger(scopeRepId, null);
    }

    public List<Map<String, Object>> clawbackLedger(Long scopeRepId, Long scopeRegionId) {
        List<Object> args = new ArrayList<>();
        String sql = """
                SELECT * FROM perf.bonus_clawback_ledger WHERE 1 = 1
                """ + repScopeSql("rep_id", scopeRepId, scopeRegionId) + " ORDER BY id DESC";
        addScopeArgs(args, scopeRepId, scopeRegionId);
        return jdbcTemplate.queryForList(sql, args.toArray());
    }

    /** SALES_MANAGER 会话未带 regionId 时按账号/员工档案解析本大区，失败则由调用方 fail-closed。 */
    public Long resolveRegionId(Long userId) {
        if (userId == null) return null;
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT region_id FROM public.sys_user WHERE id = ? AND region_id IS NOT NULL
                """, Long.class, userId);
        if (ids.isEmpty()) {
            ids = jdbcTemplate.queryForList("""
                    SELECT region_id FROM org.employee WHERE user_id = ? AND region_id IS NOT NULL
                    ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END, id LIMIT 1
                    """, Long.class, userId);
        }
        return ids.isEmpty() ? null : ids.get(0);
    }

    private String repScopeSql(String column, Long scopeRepId, Long scopeRegionId) {
        if (scopeRepId != null) {
            return " AND " + column + " = ? ";
        }
        if (scopeRegionId != null) {
            return " AND " + column + " IN (SELECT su.id FROM public.sys_user su WHERE su.region_id = ?) ";
        }
        return "";
    }

    private void addScopeArgs(List<Object> args, Long scopeRepId, Long scopeRegionId) {
        if (scopeRepId != null) {
            args.add(scopeRepId);
        } else if (scopeRegionId != null) {
            args.add(scopeRegionId);
        }
    }

    // ------------------------------------------------------------------ 评级调整

    @Transactional
    public Map<String, Object> createRating(Map<String, Object> body) {
        CurrentActor.Actor actor = CurrentActor.current();
        Long repId = longVal(body.get("repId"), "repId");
        if (repId == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "repId 不能为空");
        }
        Long userCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.sys_user WHERE id = ?", Long.class, repId);
        if (userCount == null || userCount == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "销售代表账号不存在");
        }
        String period = periodFromBody(body.get("periodMonth"));
        String newGrade = BonusCalculator.normalizeGrade(str(body.get("newGrade")));
        if (newGrade == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "newGrade 仅支持 S/A/B/C/D");
        }
        String oldGrade = str(body.get("oldGrade"));
        if (oldGrade != null && !oldGrade.isBlank()) {
            oldGrade = BonusCalculator.normalizeGrade(oldGrade);
            if (oldGrade == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "oldGrade 仅支持 S/A/B/C/D");
            }
        } else {
            oldGrade = previousGrade(repId, LocalDate.parse(period + "-01"));
        }
        String reason = str(body.get("reason"));
        if (reason == null || reason.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "调整原因不能为空");
        }
        if (reason.length() > 300) reason = reason.substring(0, 300);
        Long duplicate = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM perf.rating_adjustment
                WHERE rep_id = ? AND to_char(period_month, 'YYYY-MM') = ?
                  AND status NOT IN ('REJECTED', 'CANCELLED')
                """, Long.class, repId, period);
        if (duplicate != null && duplicate > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该员工该期间已存在生效中/待审批的评级调整");
        }
        try {
            jdbcTemplate.update("""
                    INSERT INTO perf.rating_adjustment
                    (rep_id, period_month, old_grade, new_grade, reason, status, created_by, created_by_user_id, updated_at)
                    VALUES (?, ?::date, ?, ?, ?, 'PENDING_DEPT', ?, ?, now())
                    """, repId, period + "-01", oldGrade, newGrade, reason, actor.name(), actor.userId());
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该员工该期间已存在评级调整");
        }
        Long id = jdbcTemplate.queryForObject("""
                SELECT id FROM perf.rating_adjustment
                WHERE rep_id = ? AND to_char(period_month, 'YYYY-MM') = ?
                ORDER BY id DESC LIMIT 1
                """, Long.class, repId, period);
        FinanceAudit.log(auditLogService, "RATING_CREATE", "perf.rating_adjustment", id,
                FinanceAudit.stageDetail(actor, "none",
                        "repId=" + repId + ",period=" + period + ",oldGrade=" + oldGrade + ",newGrade=" + newGrade
                                + ",status=PENDING_DEPT", "CREATE", reason));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", PENDING_DEPT);
        result.put("oldGrade", oldGrade);
        result.put("newGrade", newGrade);
        result.put("periodMonth", period);
        result.put("createdByName", actor.name());
        result.put("deptApproverName", ApprovalChainLookup.deptApproverForRep(jdbcTemplate, repId).name());
        result.put("financeApproverName", ApprovalChainLookup.financeManager(jdbcTemplate).name());
        result.put("statusLabel", ratingStatusLabel(PENDING_DEPT));
        return result;
    }

    public Map<String, Object> approveRating(long id, String stage) {
        return approveRating(id, stage, null);
    }

    @Transactional
    public Map<String, Object> approveRating(long id, String stage, String comment) {
        CurrentActor.Actor actor = CurrentActor.current();
        String st = stage == null ? "" : stage.trim().toUpperCase(Locale.ROOT);
        if (!"DEPT".equals(st) && !"FINANCE".equals(st)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "评级审批阶段仅支持 DEPT/FINANCE");
        }
        Map<String, Object> before = requireRating(id);
        String beforeStatus = String.valueOf(before.get("status"));
        if (isSelfCreated(before, actor)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "申请人不能审批自己提交的绩效评级调整");
        }
        int rows;
        String afterStatus;
        if ("DEPT".equals(st)) {
            requireDeptRatingApprover(before, actor);
            rows = jdbcTemplate.update("""
                    UPDATE perf.rating_adjustment
                    SET status = 'PENDING_FINANCE', dept_approved_by = ?, dept_approved_user_id = ?,
                        dept_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_DEPT'
                    """, actor.name(), actor.userId(), id);
            afterStatus = PENDING_FINANCE;
        } else {
            if (!actor.hasRole("FINANCE", "ADMIN")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务/ADMIN 可审批评级财务节点");
            }
            rows = jdbcTemplate.update("""
                    UPDATE perf.rating_adjustment
                    SET status = 'APPROVED', finance_approved_by = ?, finance_approved_user_id = ?,
                        finance_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_FINANCE'
                    """, actor.name(), actor.userId(), id);
            afterStatus = APPROVED;
        }
        if (rows == 0) throw conflict("绩效评级调整", beforeStatus, st + " 审批");
        FinanceAudit.log(auditLogService, "RATING_" + st + "_APPROVE", "perf.rating_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=" + afterStatus, "APPROVED", comment));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", afterStatus);
        result.put("approvedBy", actor.name());
        result.put("stage", st);
        return result;
    }

    @Transactional
    public Map<String, Object> rejectRating(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireRating(id);
        String beforeStatus = String.valueOf(before.get("status"));
        if (isSelfCreated(before, actor)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "申请人不能驳回自己提交的绩效评级调整");
        }
        if ("PENDING_DEPT".equals(beforeStatus) || "PENDING_DEPT_MANAGER".equals(beforeStatus)) {
            requireDeptRatingApprover(before, actor);
        } else if ("PENDING_FINANCE".equals(beforeStatus)) {
            if (!actor.hasRole("FINANCE", "ADMIN")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务/ADMIN 可驳回评级财务节点");
            }
        } else {
            throw conflict("绩效评级调整", beforeStatus, "驳回");
        }
        int rows = jdbcTemplate.update("""
                UPDATE perf.rating_adjustment
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('PENDING_DEPT', 'PENDING_DEPT_MANAGER', 'PENDING_FINANCE')
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) throw conflict("绩效评级调整", beforeStatus, "驳回");
        FinanceAudit.log(auditLogService, "RATING_REJECT", "perf.rating_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED);
    }

    /** 申请人本人不能审批自己的申请（适用于 dept/finance 节点，返回 409）。 */
    private boolean isSelfCreated(Map<String, Object> row, CurrentActor.Actor actor) {
        if (actor == null || actor.userId() == null) {
            return false;
        }
        Long createdBy = ApprovalChainLookup.asLong(row.get("created_by_user_id"));
        return createdBy != null && createdBy.equals(actor.userId());
    }

    /** 部门/大区负责人节点：预期审批人为 rep 所属部门负责人，ADMIN 可兜底。 */
    private void requireDeptRatingApprover(Map<String, Object> rating, CurrentActor.Actor actor) {
        if (actor.hasRole("ADMIN")) {
            return;
        }
        Long repId = ApprovalChainLookup.asLong(rating.get("rep_id"));
        ApprovalChainLookup.Approver dept = ApprovalChainLookup.deptApproverForRep(jdbcTemplate, repId);
        Long actorEmployeeId = ApprovalChainLookup.byUserId(jdbcTemplate, actor.userId()).employeeId();
        if (dept.employeeId() == null || actorEmployeeId == null
                || !dept.employeeId().equals(actorEmployeeId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前评级部门节点指定审批人不是您");
        }
    }

    // ------------------------------------------------------------------ 奖金生成

    @Transactional
    public Map<String, Object> generateMonthly(String month) {
        String m = resolveMonth(month);
        CurrentActor.Actor actor = CurrentActor.current();
        BonusCalculator.Rule rule = calculator.loadActiveRule();
        BonusCalculator.Scheme scheme = calculator.loadActiveScheme();
        LocalDate monthStart = LocalDate.parse(m + "-01");
        LocalDate monthEnd = YearMonth.parse(m).atEndOfMonth();
        Map<Long, String> grades = approvedGradesAsOf(monthEnd);

        List<Map<String, Object>> facts = jdbcTemplate.queryForList("""
                SELECT i.rep_id,
                       SUM(i.amount) sales_amount, SUM(i.cost_amount) cost_amount,
                       SUM(i.paid_amount) collected
                FROM public.fin_invoice i
                WHERE to_char(i.issue_date, 'YYYY-MM') = ? AND i.rep_id IS NOT NULL
                GROUP BY i.rep_id
                """, m);
        Map<Long, Map<String, Object>> existing = new LinkedHashMap<>();
        for (Map<String, Object> p : jdbcTemplate.queryForList("""
                SELECT id, rep_id, status FROM perf.monthly_bonus WHERE to_char(period_month, 'YYYY-MM') = ?
                """, m)) {
            existing.put(((Number) p.get("rep_id")).longValue(), p);
        }

        int generated = 0;
        int skipped = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Map<String, Object> f : facts) {
            long repId = ((Number) f.get("rep_id")).longValue();
            Map<String, Object> ex = existing.get(repId);
            if (ex != null && !"CALCULATED".equalsIgnoreCase(String.valueOf(ex.get("status")))) {
                skipped++;
                continue;
            }
            String grade = grades.getOrDefault(repId, "B");
            BonusCalculator.MonthlyResult r = calculator.calculateMonthly(rule, dec(f.get("sales_amount")),
                    dec(f.get("collected")), dec(f.get("cost_amount")), grade);
            // 追回台账抵扣：先撤销本期已抵扣的台账再重算，避免重复生成时丢失/重复抵扣
            jdbcTemplate.update("""
                    UPDATE perf.bonus_clawback_ledger
                    SET status = 'PENDING', applied_amount = 0, applied_period = NULL, updated_at = now()
                    WHERE rep_id = ? AND status = 'APPLIED' AND applied_period = ?
                    """, repId, monthStart);
            BigDecimal outstanding = dec(jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(clawback_amount), 0) FROM perf.bonus_clawback_ledger
                    WHERE rep_id = ? AND status = 'PENDING'
                      AND (origin_period IS NULL OR origin_period <= ?)
                    """, BigDecimal.class, repId, monthEnd));
            BigDecimal[] applied = BonusCalculator.applyClawback(r.bonusAmount(), outstanding);
            BigDecimal clawback = applied[0];
            BigDecimal net = applied[1];

            jdbcTemplate.update("""
                    INSERT INTO perf.monthly_bonus
                    (period_month, rep_id, sales_amount, collection_rate, gross_margin, grade, base_rate,
                     collection_factor, grade_factor, bonus_amount, status, rule_id, scheme_id,
                     collection_threshold, gross_margin_floor, clawback_amount, net_amount,
                     generated_by, generated_at, updated_at)
                    VALUES (?::date, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CALCULATED', ?, ?, ?, ?, ?, ?, ?, now(), now())
                    ON CONFLICT (period_month, rep_id) DO UPDATE SET
                        sales_amount = EXCLUDED.sales_amount,
                        collection_rate = EXCLUDED.collection_rate,
                        gross_margin = EXCLUDED.gross_margin,
                        grade = EXCLUDED.grade,
                        base_rate = EXCLUDED.base_rate,
                        collection_factor = EXCLUDED.collection_factor,
                        grade_factor = EXCLUDED.grade_factor,
                        bonus_amount = EXCLUDED.bonus_amount,
                        status = 'CALCULATED',
                        rule_id = EXCLUDED.rule_id,
                        scheme_id = EXCLUDED.scheme_id,
                        collection_threshold = EXCLUDED.collection_threshold,
                        gross_margin_floor = EXCLUDED.gross_margin_floor,
                        clawback_amount = EXCLUDED.clawback_amount,
                        net_amount = EXCLUDED.net_amount,
                        generated_by = EXCLUDED.generated_by,
                        generated_at = now(),
                        updated_at = now()
                    WHERE perf.monthly_bonus.status = 'CALCULATED'
                    """, m + "-01", repId, r.salesAmount(), r.collectionRate(), r.grossMargin(), r.grade(),
                    r.baseRate(), r.collectionFactor(), r.gradeFactor(), r.bonusAmount(),
                    r.ruleId(), scheme.id(), r.threshold(), r.floor(), clawback, net, actor.name());
            // 分摊并标记追回台账
            BigDecimal remaining = clawback;
            if (remaining.signum() > 0) {
                List<Map<String, Object>> ledger = jdbcTemplate.queryForList("""
                        SELECT id, clawback_amount FROM perf.bonus_clawback_ledger
                        WHERE rep_id = ? AND status = 'PENDING'
                          AND (origin_period IS NULL OR origin_period <= ?)
                        ORDER BY id
                        """, repId, monthEnd);
                for (Map<String, Object> l : ledger) {
                    if (remaining.signum() <= 0) break;
                    BigDecimal rowAmount = dec(l.get("clawback_amount"));
                    BigDecimal allocate = rowAmount.min(remaining);
                    jdbcTemplate.update("""
                            UPDATE perf.bonus_clawback_ledger
                            SET status = 'APPLIED', applied_period = ?, applied_amount = ?, updated_at = now()
                            WHERE id = ?
                            """, monthStart, allocate, ((Number) l.get("id")).longValue());
                    remaining = remaining.subtract(allocate);
                }
            }
            generated++;
            totalAmount = totalAmount.add(net);
        }
        FinanceAudit.log(auditLogService, "BONUS_MONTHLY_GENERATE", "perf.monthly_bonus", m,
                FinanceAudit.stageDetail(actor, "existingCount=" + existing.size(),
                        "month=" + m + ",generated=" + generated + ",skippedLocked=" + skipped
                                + ",netTotal=" + totalAmount, "GENERATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generated", generated);
        result.put("skipped", skipped);
        result.put("month", m);
        result.put("totalNetAmount", totalAmount);
        return result;
    }

    @Transactional
    public Map<String, Object> generateAnnual(int year) {
        int y = resolveYear(year);
        CurrentActor.Actor actor = CurrentActor.current();
        BonusCalculator.Rule rule = calculator.loadActiveRule();
        BonusCalculator.Scheme scheme = calculator.loadActiveScheme();
        LocalDate yearStart = LocalDate.of(y, 1, 1);
        LocalDate yearEnd = LocalDate.of(y, 12, 31);
        Map<Long, String> yearGrades = approvedGradesInYear(y);
        Map<Long, String> fallbackGrades = approvedGradesAsOf(yearEnd);

        List<Map<String, Object>> facts = jdbcTemplate.queryForList("""
                SELECT i.rep_id, SUM(i.amount) sales_amount, SUM(i.cost_amount) cost_amount
                FROM public.fin_invoice i
                WHERE to_char(i.issue_date, 'YYYY') = ? AND i.rep_id IS NOT NULL
                GROUP BY i.rep_id
                """, String.valueOf(y));
        Map<Long, Map<String, Object>> existing = new LinkedHashMap<>();
        for (Map<String, Object> p : jdbcTemplate.queryForList("""
                SELECT id, rep_id, status, dept_status FROM perf.annual_bonus WHERE year = ?
                """, y)) {
            existing.put(((Number) p.get("rep_id")).longValue(), p);
        }
        int generated = 0;
        int skipped = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Map<String, Object> f : facts) {
            long repId = ((Number) f.get("rep_id")).longValue();
            Map<String, Object> ex = existing.get(repId);
            if (ex != null) {
                boolean recalculable = PENDING_DEPT.equalsIgnoreCase(String.valueOf(ex.get("status")))
                        && "PENDING".equalsIgnoreCase(String.valueOf(ex.get("dept_status")));
                if (!recalculable) {
                    skipped++;
                    continue;
                }
            }
            BigDecimal sales = dec(f.get("sales_amount"));
            BigDecimal gross = sales.subtract(dec(f.get("cost_amount")));
            String grade = yearGrades.getOrDefault(repId, fallbackGrades.getOrDefault(repId, "B"));
            int[] tenure = monthsInService(repId, y);
            BonusCalculator.AnnualResult r = calculator.calculateAnnual(rule, scheme, sales, gross, grade, tenure[0]);

            jdbcTemplate.update("""
                    UPDATE perf.bonus_clawback_ledger
                    SET status = 'PENDING', applied_amount = 0, applied_period = NULL, updated_at = now()
                    WHERE rep_id = ? AND status = 'APPLIED' AND applied_period = ?
                    """, repId, yearEnd);
            BigDecimal outstanding = dec(jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(clawback_amount), 0) FROM perf.bonus_clawback_ledger
                    WHERE rep_id = ? AND status = 'PENDING'
                      AND (origin_period IS NULL OR origin_period <= ?)
                    """, BigDecimal.class, repId, yearEnd));
            BigDecimal[] applied = BonusCalculator.applyClawback(r.amount(), outstanding);
            BigDecimal clawback = applied[0];
            BigDecimal net = applied[1];

            jdbcTemplate.update("""
                    INSERT INTO perf.annual_bonus
                    (year, rep_id, sales_amount, gross_profit, annual_grade, months, sales_rate, profit_rate,
                     amount, status, dept_status, finance_status, management_status, rule_id, scheme_id,
                     clawback_amount, net_amount, generated_by, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING_DEPT', 'PENDING', 'PENDING', 'PENDING',
                            ?, ?, ?, ?, ?, now())
                    ON CONFLICT (year, rep_id) DO UPDATE SET
                        sales_amount = EXCLUDED.sales_amount,
                        gross_profit = EXCLUDED.gross_profit,
                        annual_grade = EXCLUDED.annual_grade,
                        months = EXCLUDED.months,
                        sales_rate = EXCLUDED.sales_rate,
                        profit_rate = EXCLUDED.profit_rate,
                        amount = EXCLUDED.amount,
                        rule_id = EXCLUDED.rule_id,
                        scheme_id = EXCLUDED.scheme_id,
                        clawback_amount = EXCLUDED.clawback_amount,
                        net_amount = EXCLUDED.net_amount,
                        generated_by = EXCLUDED.generated_by,
                        updated_at = now()
                    WHERE perf.annual_bonus.status = 'PENDING_DEPT'
                      AND perf.annual_bonus.dept_status = 'PENDING'
                    """, y, repId, r.salesAmount(), r.grossProfit(), r.grade(), r.months(),
                    r.salesRate(), r.profitRate(), r.amount(), r.ruleId(), scheme.id(), clawback, net,
                    actor.name());
            BigDecimal remaining = clawback;
            if (remaining.signum() > 0) {
                List<Map<String, Object>> ledger = jdbcTemplate.queryForList("""
                        SELECT id, clawback_amount FROM perf.bonus_clawback_ledger
                        WHERE rep_id = ? AND status = 'PENDING'
                          AND (origin_period IS NULL OR origin_period <= ?)
                        ORDER BY id
                        """, repId, yearEnd);
                for (Map<String, Object> l : ledger) {
                    if (remaining.signum() <= 0) break;
                    BigDecimal rowAmount = dec(l.get("clawback_amount"));
                    BigDecimal allocate = rowAmount.min(remaining);
                    jdbcTemplate.update("""
                            UPDATE perf.bonus_clawback_ledger
                            SET status = 'APPLIED', applied_period = ?, applied_amount = ?, updated_at = now()
                            WHERE id = ?
                            """, yearEnd, allocate, ((Number) l.get("id")).longValue());
                    remaining = remaining.subtract(allocate);
                }
            }
            generated++;
            totalAmount = totalAmount.add(net);
        }
        FinanceAudit.log(auditLogService, "BONUS_ANNUAL_GENERATE", "perf.annual_bonus", y,
                FinanceAudit.stageDetail(actor, "existingCount=" + existing.size(),
                        "year=" + y + ",generated=" + generated + ",skippedLocked=" + skipped
                                + ",netTotal=" + totalAmount, "GENERATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generated", generated);
        result.put("skipped", skipped);
        result.put("year", y);
        result.put("totalNetAmount", totalAmount);
        return result;
    }

    public Map<String, Object> approveAnnual(long id, String stage) {
        return approveAnnual(id, stage, null);
    }

    @Transactional
    public Map<String, Object> approveAnnual(long id, String stage, String comment) {
        CurrentActor.Actor actor = CurrentActor.current();
        String st = stage == null ? "" : stage.trim().toUpperCase(Locale.ROOT);
        if (!"DEPT".equals(st) && !"FINANCE".equals(st) && !"MANAGEMENT".equals(st)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "年终奖审批阶段仅支持 DEPT/FINANCE/MANAGEMENT");
        }
        Map<String, Object> before = requireAnnual(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows;
        String afterStatus;
        String operation;
        if ("DEPT".equals(st)) {
            rows = jdbcTemplate.update("""
                    UPDATE perf.annual_bonus
                    SET dept_status = 'APPROVED', status = 'PENDING_FINANCE', dept_approved_by = ?,
                        dept_approved_user_id = ?, dept_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_DEPT'
                    """, actor.name(), actor.userId(), id);
            afterStatus = PENDING_FINANCE;
            operation = "ANNUAL_BONUS_DEPT_APPROVE";
        } else if ("FINANCE".equals(st)) {
            rows = jdbcTemplate.update("""
                    UPDATE perf.annual_bonus
                    SET finance_status = 'APPROVED', status = 'PENDING_MANAGEMENT', finance_approved_by = ?,
                        finance_approved_user_id = ?, finance_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_FINANCE'
                    """, actor.name(), actor.userId(), id);
            afterStatus = PENDING_MANAGEMENT;
            operation = "ANNUAL_BONUS_FINANCE_APPROVE";
        } else {
            rows = jdbcTemplate.update("""
                    UPDATE perf.annual_bonus
                    SET management_status = 'APPROVED', status = 'APPROVED', management_approved_by = ?,
                        management_approved_user_id = ?, management_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                    """, actor.name(), actor.userId(), id);
            afterStatus = APPROVED;
            operation = "ANNUAL_BONUS_MANAGEMENT_APPROVE";
        }
        if (rows == 0) throw conflict("年终奖", beforeStatus, st + " 审批");
        if ("MANAGEMENT".equals(st)) {
            BigDecimal amount = before.get("net_amount") == null
                    ? dec(before.get("amount")) : dec(before.get("net_amount"));
            int year = ((Number) before.get("year")).intValue();
            if (amount.signum() > 0) {
                finExpenseService.postExpense("ANNUAL_BONUS", id, "ALL", "BONUS", amount,
                        LocalDate.of(year, 12, 31), actor.name());
            }
        }
        FinanceAudit.log(auditLogService, operation, "perf.annual_bonus", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=" + afterStatus, "APPROVED", comment));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", afterStatus);
        result.put("approvedBy", actor.name());
        return result;
    }

    @Transactional
    public Map<String, Object> rejectAnnual(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAnnual(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE perf.annual_bonus
                SET status = 'REJECTED', rejected_by = ?, rejected_at = now(), reject_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('PENDING_DEPT', 'PENDING_FINANCE', 'PENDING_MANAGEMENT')
                """, actor.name(), reason == null ? "" : reason, id);
        if (rows == 0) throw conflict("年终奖", beforeStatus, "驳回");
        FinanceAudit.log(auditLogService, "ANNUAL_BONUS_REJECT", "perf.annual_bonus", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED);
    }

    /** 把已生成的月度奖金（CALCULATED）推入工资调整待审批池；source_type+source_id 幂等。 */
    @Transactional
    public Map<String, Object> pushMonthlyToPayroll(String month) {
        String m = resolveMonth(month);
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, rep_id, grade, bonus_amount, clawback_amount, net_amount
                FROM perf.monthly_bonus
                WHERE to_char(period_month, 'YYYY-MM') = ? AND status = 'CALCULATED'
                  AND payroll_adjustment_id IS NULL
                  AND COALESCE(net_amount, bonus_amount) > 0
                ORDER BY id
                """, m);
        int pushed = 0;
        int skippedNoEmployee = 0;
        List<Long> adjustmentIds = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            long bonusId = ((Number) r.get("id")).longValue();
            long repId = ((Number) r.get("rep_id")).longValue();
            List<Long> empIds = jdbcTemplate.queryForList("""
                    SELECT id FROM org.employee WHERE user_id = ? AND status = 'ACTIVE' ORDER BY id LIMIT 1
                    """, Long.class, repId);
            if (empIds.isEmpty()) {
                skippedNoEmployee++;
                continue;
            }
            BigDecimal bonus = dec(r.get("bonus_amount"));
            BigDecimal clawback = dec(r.get("clawback_amount"));
            BigDecimal net = r.get("net_amount") == null ? bonus : dec(r.get("net_amount"));
            String reason = m + " 月度奖金（快照评级 " + r.get("grade") + "，应发 " + bonus
                    + "，追回抵扣 " + clawback + "，实发 " + net + "）";
            Map<String, Object> created = payrollWorkflowService.createAdjustmentFromSource(
                    empIds.get(0), repId, m, "BONUS", net, reason, "MONTHLY_BONUS", bonusId);
            Long adjustmentId = ((Number) created.get("id")).longValue();
            jdbcTemplate.update("""
                    UPDATE perf.monthly_bonus
                    SET status = 'PENDING_PAYROLL', payroll_adjustment_id = ?, updated_at = now()
                    WHERE id = ? AND status = 'CALCULATED'
                    """, adjustmentId, bonusId);
            adjustmentIds.add(adjustmentId);
            pushed++;
        }
        FinanceAudit.log(auditLogService, "BONUS_MONTHLY_PUSH_PAYROLL", "perf.monthly_bonus", m,
                FinanceAudit.stageDetail(actor, "month=" + m,
                        "pushed=" + pushed + ",skippedNoEmployee=" + skippedNoEmployee, "PUSH_PAYROLL", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("pushed", pushed);
        result.put("skippedNoEmployee", skippedNoEmployee);
        result.put("adjustmentIds", adjustmentIds);
        return result;
    }

    // ------------------------------------------------------------------ helpers

    private Map<Long, String> approvedGradesAsOf(LocalDate asOf) {
        Map<Long, String> map = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT rep_id, new_grade FROM perf.rating_adjustment
                WHERE status = 'APPROVED' AND period_month <= ?::date
                ORDER BY period_month, id
                """, asOf);
        for (Map<String, Object> r : rows) {
            map.put(((Number) r.get("rep_id")).longValue(),
                    BonusCalculator.gradeOrFallback(String.valueOf(r.get("new_grade"))));
        }
        return map;
    }

    private Map<Long, String> approvedGradesInYear(int year) {
        Map<Long, String> map = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT rep_id, new_grade FROM perf.rating_adjustment
                WHERE status = 'APPROVED'
                  AND period_month >= ?::date AND period_month <= ?::date
                ORDER BY period_month, id
                """, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
        for (Map<String, Object> r : rows) {
            map.put(((Number) r.get("rep_id")).longValue(),
                    BonusCalculator.gradeOrFallback(String.valueOf(r.get("new_grade"))));
        }
        return map;
    }

    private String previousGrade(long repId, LocalDate periodStart) {
        List<String> rows = jdbcTemplate.queryForList("""
                SELECT new_grade FROM perf.rating_adjustment
                WHERE rep_id = ? AND status = 'APPROVED' AND period_month < ?::date
                ORDER BY period_month DESC, id DESC LIMIT 1
                """, String.class, repId, periodStart);
        return rows.isEmpty() ? "B" : BonusCalculator.gradeOrFallback(rows.get(0));
    }

    /** 返回 [在职月数, 是否匹配到员工档案]。 */
    private int[] monthsInService(long repId, int year) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT hire_date, leave_date, status FROM org.employee
                WHERE user_id = ? ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END, id LIMIT 1
                """, repId);
        if (rows.isEmpty()) return new int[]{12, 0};
        Map<String, Object> e = rows.get(0);
        LocalDate hire = toLocalDate(e.get("hire_date"));
        LocalDate leave = toLocalDate(e.get("leave_date"));
        LocalDate yearStart = LocalDate.of(year, 1, 1);
        LocalDate yearEnd = LocalDate.of(year, 12, 31);
        LocalDate start = hire != null && hire.isAfter(yearStart) ? hire : yearStart;
        LocalDate end = leave != null && leave.isBefore(yearEnd) ? leave : yearEnd;
        if (!"ACTIVE".equalsIgnoreCase(String.valueOf(e.get("status"))) && leave == null) {
            // 离职但未登记离职日期：不臆造在职月数
            return new int[]{0, 1};
        }
        if (start.isAfter(end)) return new int[]{0, 1};
        int months = (end.getYear() - start.getYear()) * 12 + (end.getMonthValue() - start.getMonthValue()) + 1;
        months = Math.max(0, Math.min(12, months));
        return new int[]{months, 1};
    }

    private LocalDate toLocalDate(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof LocalDate d) return d;
        try {
            return LocalDate.parse(String.valueOf(o).substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> requireRating(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM perf.rating_adjustment WHERE id = ?", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "绩效评级调整不存在");
        }
    }

    private Map<String, Object> requireAnnual(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM perf.annual_bonus WHERE id = ?", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "年终奖记录不存在");
        }
    }

    private ResponseStatusException conflict(String entity, String status, String action) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                entity + "当前状态 " + status + " 不允许" + action + "（请刷新后重试）");
    }

    private String periodFromBody(Object o) {
        String s = str(o);
        if (s == null || s.isBlank()) return PeriodSupport.currentMonth();
        return PeriodSupport.requireMonth(s);
    }

    private Long longVal(Object o, String field) {
        if (o == null || String.valueOf(o).isBlank()) return null;
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, field + " 必须为数字");
        }
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private BigDecimal dec(Object o) {
        if (o == null) return BigDecimal.ZERO;
        return new BigDecimal(String.valueOf(o));
    }
}
