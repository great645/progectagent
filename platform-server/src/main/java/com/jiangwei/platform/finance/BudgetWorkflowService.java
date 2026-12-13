package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import com.jiangwei.platform.audit.AuditLogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 年度预算：财务部门根据上年净利润/账面数据提出建议，
 * 审批链：财务主管 → 管理层 → 股东会 + CEO（可调整确认）。
 */
@Service
@RequiredArgsConstructor
public class BudgetWorkflowService {

    private final JdbcTemplate jdbcTemplate;
    private final IncomeStatementService incomeStatementService;
    private final AuditLogService auditLogService;

    public Map<String, Object> overview(int budgetYear) {
        Map<String, Object> prior = incomeStatementService.overview(budgetYear - 1);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("budgetYear", budgetYear);
        result.put("priorYear", budgetYear - 1);
        result.put("priorRevenue", prior.get("revenue"));
        result.put("priorNetProfit", prior.get("netProfitWithRnd"));
        result.put("priorNetProfitWithoutRnd", prior.get("netProfitWithoutRnd"));
        result.put("formula", "年度预算建议 = max(上年净利润 × 1.2, 上年营业收入 × 8%)；财务提出，财务主管/管理层/股东会+CEO逐级审批后可调整确认。");
        result.put("proposals", proposals(budgetYear));
        result.put("proposalLines", jdbcTemplate.queryForList("""
                SELECT l.department_code, l.category, l.amount, l.basis
                FROM fin.budget_proposal_line l
                JOIN fin.budget_proposal p ON p.id = l.proposal_id
                WHERE p.id = (SELECT id FROM fin.budget_proposal WHERE budget_year = ? ORDER BY id DESC LIMIT 1)
                ORDER BY l.id
                """, budgetYear));
        result.put("budgetLines", jdbcTemplate.queryForList("""
                SELECT department_code, category, budget_amount
                FROM public.fin_budget WHERE to_char(period_month,'YYYY') = ?
                ORDER BY department_code, category
                """, String.valueOf(budgetYear)));
        return result;
    }

    @Transactional
    public Map<String, Object> propose(int budgetYear) {
        Map<String, Object> prior = incomeStatementService.overview(budgetYear - 1);
        BigDecimal priorNet = dec(prior.get("netProfitWithRnd"));
        BigDecimal priorRevenue = dec(prior.get("revenue"));
        BigDecimal byProfit = priorNet.multiply(BigDecimal.valueOf(1.2));
        BigDecimal byRevenue = priorRevenue.multiply(BigDecimal.valueOf(0.08));
        BigDecimal proposed = byProfit.max(byRevenue).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        String formula = "max(上年净利润 " + priorNet + " × 1.2, 上年营收 " + priorRevenue + " × 8%) = " + proposed;

        jdbcTemplate.update("""
                INSERT INTO fin.budget_proposal
                (budget_year, prior_net_profit, prior_revenue, proposed_budget, formula, status, created_by)
                VALUES (?, ?, ?, ?, ?, 'PENDING_FINANCE', 'finance')
                """, budgetYear, priorNet, priorRevenue, proposed, formula);
        Long id = jdbcTemplate.queryForObject("""
                SELECT id FROM fin.budget_proposal WHERE budget_year = ? ORDER BY id DESC LIMIT 1
                """, Long.class, budgetYear);
        BigDecimal[] ratios = {new BigDecimal("0.35"), new BigDecimal("0.20"), new BigDecimal("0.20"),
                new BigDecimal("0.10"), new BigDecimal("0.15")};
        String[] departments = {"SLS", "SCM", "RND", "FIN", "EXEC"};
        for (int i = 0; i < departments.length; i++) {
            jdbcTemplate.update("""
                    INSERT INTO fin.budget_proposal_line (proposal_id, department_code, category, amount, basis)
                    VALUES (?, ?, 'ANNUAL', ?, ?)
                    """, id, departments[i], proposed.multiply(ratios[i]).setScale(2, RoundingMode.HALF_UP),
                    "按部门预算占比 " + ratios[i].multiply(BigDecimal.valueOf(100)) + "% 拆分");
        }
        auditLogService.log("BUDGET_PROPOSE", "fin.budget_proposal", id,
                "生成 " + budgetYear + " 年度预算建议：" + proposed);
        return Map.of("proposalId", id, "proposedBudget", proposed, "formula", formula);
    }
    public List<Map<String, Object>> proposals(int budgetYear) {
        return jdbcTemplate.queryForList("""
                SELECT * FROM fin.budget_proposal WHERE budget_year = ? ORDER BY id DESC
                """, budgetYear);
    }

    public Map<String, Object> detail(long id) {
        Map<String, Object> proposal = jdbcTemplate.queryForMap(
                "SELECT * FROM fin.budget_proposal WHERE id = ?", id);
        List<Map<String, Object>> lines = jdbcTemplate.queryForList(
                "SELECT * FROM fin.budget_proposal_line WHERE proposal_id = ? ORDER BY id", id);
        Map<String, Object> result = new LinkedHashMap<>(proposal);
        result.put("lines", lines);
        return result;
    }

    @Transactional
    public Map<String, Object> adjustAmount(long id, BigDecimal newAmount) {
        jdbcTemplate.update("""
                UPDATE fin.budget_proposal SET proposed_budget = ?,
                    formula = CONCAT(formula, '；审批人调整确认：', ?)
                WHERE id = ? AND status IN ('PENDING_FINANCE','PENDING_MANAGEMENT','PENDING_SHAREHOLDER_CEO')
                """, newAmount, newAmount, id);
        return Map.of("id", id, "proposedBudget", newAmount);
    }

    public Map<String, Object> approve(long id, String stage) {
        if ("FINANCE".equalsIgnoreCase(stage)) {
            jdbcTemplate.update("""
                    UPDATE fin.budget_proposal SET status = 'PENDING_MANAGEMENT',
                           finance_approved_by = '财务主管', finance_approved_at = now()
                    WHERE id = ? AND status = 'PENDING_FINANCE'
                    """, id);
            return Map.of("id", id, "status", "PENDING_MANAGEMENT");
        }
        if ("MANAGEMENT".equalsIgnoreCase(stage)) {
            jdbcTemplate.update("""
                    UPDATE fin.budget_proposal SET status = 'PENDING_SHAREHOLDER_CEO',
                           management_approved_by = '管理层', management_approved_at = now()
                    WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                    """, id);
            return Map.of("id", id, "status", "PENDING_SHAREHOLDER_CEO");
        }
        jdbcTemplate.update("""
                UPDATE fin.budget_proposal SET status = 'APPROVED',
                       shareholder_ceo_approved_by = '股东会+CEO', shareholder_ceo_approved_at = now()
                WHERE id = ? AND status = 'PENDING_SHAREHOLDER_CEO'
                """, id);
        auditLogService.log("BUDGET_FINAL_APPROVE", "fin.budget_proposal", id, "股东会+CEO确认年度预算");
        return Map.of("id", id, "status", "APPROVED");
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
