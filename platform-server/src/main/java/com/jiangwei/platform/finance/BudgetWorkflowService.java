package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 年度预算（D4）：财务提出 → 财务主管 → 管理层 → 股东会+CEO；终审事务内按部门/科目/月度写 fin_budget。
 */
@Service
@RequiredArgsConstructor
public class BudgetWorkflowService {

    private static final String PENDING_FINANCE = "PENDING_FINANCE";
    private static final String PENDING_MANAGEMENT = "PENDING_MANAGEMENT";
    private static final String PENDING_SHAREHOLDER_CEO = "PENDING_SHAREHOLDER_CEO";
    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";

    private static final String[] DEPARTMENTS = {"SLS", "SCM", "RND", "FIN", "EXEC"};
    private static final String[] CATEGORIES = {"ACADEMIC", "LOGISTICS", "RND", "OFFICE", "OFFICE"};
    private static final BigDecimal[] RATIOS = {
            new BigDecimal("0.35"), new BigDecimal("0.20"), new BigDecimal("0.20"),
            new BigDecimal("0.10"), new BigDecimal("0.15")};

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
                SELECT id, period_month, department_code, category, budget_amount
                FROM public.fin_budget WHERE to_char(period_month,'YYYY') = ?
                ORDER BY period_month, department_code, category, id
                """, String.valueOf(budgetYear)));
        return result;
    }

    @Transactional
    public Map<String, Object> propose(int budgetYear) {
        PeriodSupport.requireYear(budgetYear);
        CurrentActor.Actor actor = CurrentActor.current();
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtext(?))",
                (ResultSetExtractor<Object>) rs -> null, "budget_propose:" + budgetYear);
        List<Map<String, Object>> active = jdbcTemplate.queryForList("""
                SELECT * FROM fin.budget_proposal
                WHERE budget_year = ? AND status NOT IN ('REJECTED', 'CANCELLED')
                ORDER BY id DESC LIMIT 1
                """, budgetYear);
        if (!active.isEmpty()) {
            Map<String, Object> p = active.get(0);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("proposalId", ((Number) p.get("id")).longValue());
            result.put("proposedBudget", dec(p.get("proposed_budget")));
            result.put("formula", p.get("formula"));
            result.put("status", p.get("status"));
            result.put("existing", true);
            return result;
        }
        Map<String, Object> prior = incomeStatementService.overview(budgetYear - 1);
        BigDecimal priorNet = dec(prior.get("netProfitWithRnd"));
        BigDecimal priorRevenue = dec(prior.get("revenue"));
        BigDecimal byProfit = priorNet.multiply(BigDecimal.valueOf(1.2));
        BigDecimal byRevenue = priorRevenue.multiply(BigDecimal.valueOf(0.08));
        BigDecimal proposed = byProfit.max(byRevenue).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        String formula = "max(上年净利润 " + priorNet + " × 1.2, 上年营收 " + priorRevenue + " × 8%) = " + proposed;
        Long id;
        try {
            jdbcTemplate.update("""
                    INSERT INTO fin.budget_proposal
                    (budget_year, prior_net_profit, prior_revenue, proposed_budget, formula, status,
                     created_by, created_by_user_id, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'PENDING_FINANCE', ?, ?, now())
                    """, budgetYear, priorNet, priorRevenue, proposed, formula, actor.name(), actor.userId());
            id = jdbcTemplate.queryForObject("""
                    SELECT id FROM fin.budget_proposal WHERE budget_year = ? ORDER BY id DESC LIMIT 1
                    """, Long.class, budgetYear);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该年度已存在生效中/审批中的预算提案");
        }
        insertProposalLines(id, proposed);
        FinanceAudit.log(auditLogService, "BUDGET_PROPOSE", "fin.budget_proposal", id,
                FinanceAudit.stageDetail(actor, "none",
                        "budgetYear=" + budgetYear + ",proposedBudget=" + proposed + ",status=PENDING_FINANCE",
                        "PROPOSE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("proposalId", id);
        result.put("proposedBudget", proposed);
        result.put("formula", formula);
        result.put("status", PENDING_FINANCE);
        result.put("existing", false);
        return result;
    }

    private void insertProposalLines(long proposalId, BigDecimal total) {
        jdbcTemplate.update("DELETE FROM fin.budget_proposal_line WHERE proposal_id = ?", proposalId);
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < DEPARTMENTS.length; i++) {
            BigDecimal amount;
            if (i == DEPARTMENTS.length - 1) {
                amount = total.subtract(allocated).setScale(2, RoundingMode.HALF_UP);
            } else {
                amount = total.multiply(RATIOS[i]).setScale(2, RoundingMode.HALF_UP);
                allocated = allocated.add(amount);
            }
            jdbcTemplate.update("""
                    INSERT INTO fin.budget_proposal_line (proposal_id, department_code, category, amount, basis)
                    VALUES (?, ?, ?, ?, ?)
                    """, proposalId, DEPARTMENTS[i], CATEGORIES[i], amount,
                    "按部门预算占比 " + RATIOS[i].multiply(BigDecimal.valueOf(100)) + "%，年度预算分 12 个月下发");
        }
    }

    public List<Map<String, Object>> proposals(int budgetYear) {
        return jdbcTemplate.queryForList("""
                SELECT * FROM fin.budget_proposal WHERE budget_year = ? ORDER BY id DESC
                """, budgetYear);
    }

    public Map<String, Object> detail(long id) {
        Map<String, Object> proposal = requireProposal(id);
        List<Map<String, Object>> lines = jdbcTemplate.queryForList(
                "SELECT * FROM fin.budget_proposal_line WHERE proposal_id = ? ORDER BY id", id);
        Map<String, Object> result = new LinkedHashMap<>(proposal);
        result.put("lines", lines);
        return result;
    }

    @Transactional
    public Map<String, Object> adjustAmount(long id, BigDecimal newAmount) {
        CurrentActor.Actor actor = CurrentActor.current();
        if (newAmount == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "调整金额不能为空");
        }
        if (newAmount.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "预算金额必须大于 0");
        }
        if (newAmount.stripTrailingZeros().scale() > 2) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "预算金额最多保留两位小数");
        }
        if (newAmount.compareTo(new BigDecimal("1000000000000")) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "预算金额超出允许范围");
        }
        BigDecimal normalized = newAmount.setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> before = lockProposal(id);
        String beforeStatus = String.valueOf(before.get("status"));
        if (!isPending(beforeStatus)) {
            throw conflict(beforeStatus, "调整金额");
        }
        BigDecimal oldAmount = dec(before.get("proposed_budget"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.budget_proposal
                SET proposed_budget = ?, formula = CONCAT(COALESCE(formula, ''), '；审批人调整确认：', ?),
                    adjusted_by = ?, adjusted_at = now(), updated_at = now()
                WHERE id = ? AND status = ?
                """, normalized, normalized, actor.name(), id, beforeStatus);
        if (rows == 0) throw conflict(beforeStatus, "调整金额");
        insertProposalLines(id, normalized);
        FinanceAudit.log(auditLogService, "BUDGET_ADJUST", "fin.budget_proposal", id,
                FinanceAudit.stageDetail(actor, "proposedBudget=" + oldAmount + "，明细按原比例同步",
                        "proposedBudget=" + normalized + "，明细合计=" + normalized, "ADJUST", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("proposedBudget", normalized);
        result.put("previousBudget", oldAmount);
        result.put("status", beforeStatus);
        return result;
    }

    @Transactional
    public Map<String, Object> approve(long id, String stage) {
        return approve(id, stage, null);
    }

    @Transactional
    public Map<String, Object> approve(long id, String stage, String comment) {
        CurrentActor.Actor actor = CurrentActor.current();
        String st = normalizeStage(stage);
        Map<String, Object> before = lockProposal(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows;
        String afterStatus;
        String operation;
        if ("FINANCE".equals(st)) {
            rows = jdbcTemplate.update("""
                    UPDATE fin.budget_proposal
                    SET status = 'PENDING_MANAGEMENT', finance_approved_by = ?, finance_approved_user_id = ?,
                        finance_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_FINANCE'
                    """, actor.name(), actor.userId(), id);
            afterStatus = PENDING_MANAGEMENT;
            operation = "BUDGET_FINANCE_APPROVE";
        } else if ("MANAGEMENT".equals(st)) {
            rows = jdbcTemplate.update("""
                    UPDATE fin.budget_proposal
                    SET status = 'PENDING_SHAREHOLDER_CEO', management_approved_by = ?,
                        management_approved_user_id = ?, management_approved_at = now(), updated_at = now()
                    WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                    """, actor.name(), actor.userId(), id);
            afterStatus = PENDING_SHAREHOLDER_CEO;
            operation = "BUDGET_MANAGEMENT_APPROVE";
        } else {
            rows = jdbcTemplate.update("""
                    UPDATE fin.budget_proposal
                    SET status = 'APPROVED', shareholder_ceo_approved_by = ?,
                        shareholder_ceo_approved_user_id = ?, shareholder_ceo_approved_at = now(),
                        updated_at = now()
                    WHERE id = ? AND status = 'PENDING_SHAREHOLDER_CEO'
                    """, actor.name(), actor.userId(), id);
            afterStatus = APPROVED;
            operation = "BUDGET_FINAL_APPROVE";
        }
        if (rows == 0) throw conflict(beforeStatus, st + " 审批");
        int published = 0;
        if (APPROVED.equals(afterStatus)) {
            published = publishBudget(id, before, actor);
        }
        String adminNote = "ADMIN".equalsIgnoreCase(actor.role()) && "SHAREHOLDER_CEO".equals(st)
                ? "；治理终审由 ADMIN 兜底确认" : "";
        FinanceAudit.log(auditLogService, operation, "fin.budget_proposal", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=" + afterStatus + (published > 0 ? ", fin_budget upserted=" + published : "")
                                + adminNote, "APPROVED", comment));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", afterStatus);
        result.put("approvedBy", actor.name());
        if (published > 0) result.put("budgetRowsUpserted", published);
        return result;
    }

    @Transactional
    public Map<String, Object> reject(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = lockProposal(id);
        String beforeStatus = String.valueOf(before.get("status"));
        if (!isPending(beforeStatus)) {
            throw conflict(beforeStatus, "驳回");
        }
        int rows = jdbcTemplate.update("""
                UPDATE fin.budget_proposal
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status = ?
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id, beforeStatus);
        if (rows == 0) throw conflict(beforeStatus, "驳回");
        FinanceAudit.log(auditLogService, "BUDGET_REJECT", "fin.budget_proposal", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED);
    }

    /** 终审事务内：按提案明细的部门/科目拆分 12 个月 upsert fin_budget（12 月吸收尾差）。 */
    private int publishBudget(long proposalId, Map<String, Object> proposal, CurrentActor.Actor actor) {
        int budgetYear = ((Number) proposal.get("budget_year")).intValue();
        BigDecimal proposed = dec(proposal.get("proposed_budget"));
        List<Map<String, Object>> lines = jdbcTemplate.queryForList(
                "SELECT * FROM fin.budget_proposal_line WHERE proposal_id = ? ORDER BY id", proposalId);
        if (lines.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "预算提案明细为空，无法生效");
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Map<String, Object> l : lines) sum = sum.add(dec(l.get("amount")));
        if (sum.subtract(proposed).abs().compareTo(new BigDecimal("0.01")) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "预算明细合计 " + sum + " 与提案总额 " + proposed + " 不一致");
        }
        int upserted = 0;
        for (Map<String, Object> l : lines) {
            String dept = String.valueOf(l.get("department_code"));
            String category = l.get("category") == null ? "OTHER" : String.valueOf(l.get("category"));
            BigDecimal annual = dec(l.get("amount"));
            BigDecimal monthly = annual.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
            BigDecimal allocated = monthly.multiply(BigDecimal.valueOf(11));
            for (int month = 1; month <= 12; month++) {
                BigDecimal amount = month < 12 ? monthly : annual.subtract(allocated);
                jdbcTemplate.update("""
                        INSERT INTO public.fin_budget (department_code, period_month, category, budget_amount)
                        VALUES (?, ?::date, ?, ?)
                        ON CONFLICT (department_code, period_month, category)
                        DO UPDATE SET budget_amount = EXCLUDED.budget_amount
                        """, dept, String.format("%04d-%02d-01", budgetYear, month), category, amount);
                upserted++;
            }
        }
        return upserted;
    }

    private String normalizeStage(String stage) {
        String s = stage == null ? "" : stage.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "stage 不能为空");
        }
        if ("FINAL".equals(s) || "SHAREHOLDER+CEO".equals(s) || "SHAREHOLDER_AND_CEO".equals(s)) {
            return "SHAREHOLDER_CEO";
        }
        if (!"FINANCE".equals(s) && !"MANAGEMENT".equals(s) && !"SHAREHOLDER_CEO".equals(s)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "stage 仅支持 FINANCE/MANAGEMENT/SHAREHOLDER_CEO");
        }
        return s;
    }

    private boolean isPending(String status) {
        return PENDING_FINANCE.equals(status) || PENDING_MANAGEMENT.equals(status)
                || PENDING_SHAREHOLDER_CEO.equals(status);
    }

    private Map<String, Object> requireProposal(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM fin.budget_proposal WHERE id = ?", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "预算提案不存在");
        }
    }

    private Map<String, Object> lockProposal(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM fin.budget_proposal WHERE id = ? FOR UPDATE", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "预算提案不存在");
        }
        return rows.get(0);
    }

    private ResponseStatusException conflict(String status, String action) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "预算提案当前状态 " + status + " 不允许" + action + "（请刷新后重试）");
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
