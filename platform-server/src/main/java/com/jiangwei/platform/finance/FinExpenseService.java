package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 费用入账与费用审批：工资批次/奖金终审自动入账走幂等 source_type+source_id；
 * 独立费用提供创建、财务审批、驳回能力（ApprovalService 不在本 WP 范围，通用 EXPENSE 回写留待后续）。
 */
@Service
@RequiredArgsConstructor
public class FinExpenseService {

    private static final Set<String> CATEGORIES = Set.of(
            "TRAVEL", "MARKETING", "ACADEMIC", "LOGISTICS", "OFFICE", "RND",
            "SALARY", "BONUS", "INCOME_TAX", "OTHER");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    /**
     * 幂等入账：同一 source_type + source_id 只保留一条记录；重复调用更新金额并置为 APPROVED。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public Long postExpense(String sourceType, long sourceId, String departmentCode, String category,
                            BigDecimal amount, LocalDate expenseDate, String submittedBy) {
        CurrentActor.Actor actor = CurrentActor.current();
        String dept = departmentCode == null || departmentCode.isBlank() ? "ALL" : departmentCode.trim().toUpperCase();
        String cat = category == null ? "OTHER" : category.trim().toUpperCase();
        if (!CATEGORIES.contains(cat)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用科目不合法：" + category);
        }
        if (amount == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "入账金额不能为空");
        }
        BigDecimal normalized = amount.setScale(2, RoundingMode.HALF_UP);
        LocalDate date = expenseDate == null ? LocalDate.now() : expenseDate;
        String expenseNo = autoExpenseNo(sourceType, sourceId);
        jdbcTemplate.update("""
                INSERT INTO public.fin_expense
                (expense_no, department_code, category, amount, expense_date, status, submitted_by,
                 source_type, source_id, approved_by, approved_by_user_id, approved_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'APPROVED', ?, ?, ?, ?, ?, now(), now())
                ON CONFLICT (source_type, source_id) DO UPDATE SET
                    department_code = EXCLUDED.department_code,
                    category = EXCLUDED.category,
                    amount = EXCLUDED.amount,
                    expense_date = EXCLUDED.expense_date,
                    status = 'APPROVED',
                    submitted_by = EXCLUDED.submitted_by,
                    approved_by = EXCLUDED.approved_by,
                    approved_by_user_id = EXCLUDED.approved_by_user_id,
                    approved_at = now(),
                    updated_at = now()
                """, expenseNo, dept, cat, normalized, date,
                submittedBy == null || submittedBy.isBlank() ? actor.name() : submittedBy,
                sourceType, sourceId, actor.name(), actor.userId());
        Long id = jdbcTemplate.queryForObject("""
                SELECT id FROM public.fin_expense WHERE source_type = ? AND source_id = ?
                """, Long.class, sourceType, sourceId);
        FinanceAudit.log(auditLogService, "FIN_EXPENSE_POST", "public.fin_expense", id,
                FinanceAudit.stageDetail(actor, "source=" + sourceType + ":" + sourceId,
                        "category=" + cat + ",amount=" + normalized + ",status=APPROVED", "POST", null));
        return id;
    }

    /** 冲销自动入账：保留记录但置为 CANCELLED，不再计入损益。 */
    @Transactional(propagation = Propagation.REQUIRED)
    public int reverseExpense(String sourceType, long sourceId) {
        CurrentActor.Actor actor = CurrentActor.current();
        int rows = jdbcTemplate.update("""
                UPDATE public.fin_expense SET status = 'CANCELLED', updated_at = now()
                WHERE source_type = ? AND source_id = ? AND status <> 'CANCELLED'
                """, sourceType, sourceId);
        if (rows > 0) {
            FinanceAudit.log(auditLogService, "FIN_EXPENSE_REVERSE", "public.fin_expense", sourceId,
                    FinanceAudit.stageDetail(actor, "source=" + sourceType + ":" + sourceId, "status=CANCELLED",
                            "REVERSE", null));
        }
        return rows;
    }

    @Transactional
    public Map<String, Object> createExpense(Map<String, Object> body) {
        CurrentActor.Actor actor = CurrentActor.current();
        String dept = str(body.get("departmentCode"));
        if (dept == null || dept.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用部门不能为空");
        }
        String category = str(body.get("category"));
        if (category == null || !CATEGORIES.contains(category.trim().toUpperCase())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用科目不合法");
        }
        category = category.trim().toUpperCase();
        BigDecimal amount;
        try {
            amount = new BigDecimal(String.valueOf(body.get("amount")));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用金额格式不正确");
        }
        if (amount.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用金额必须大于 0");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用金额最多保留两位小数");
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        LocalDate date;
        try {
            String d = str(body.get("expenseDate"));
            date = d == null || d.isBlank() ? LocalDate.now() : LocalDate.parse(d);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "费用日期格式必须为 YYYY-MM-DD");
        }
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.expense_no_seq')", Long.class);
        String no = "EXP-" + date.getYear() + "-" + String.format("%06d", seq == null ? 0 : seq);
        String submittedBy = actor.name();
        jdbcTemplate.update("""
                INSERT INTO public.fin_expense
                (expense_no, department_code, category, amount, expense_date, status, submitted_by)
                VALUES (?, ?, ?, ?, ?, 'PENDING', ?)
                """, no, dept.trim().toUpperCase(), category, amount, date, submittedBy);
        Long id = jdbcTemplate.queryForObject("SELECT id FROM public.fin_expense WHERE expense_no = ?", Long.class, no);
        FinanceAudit.log(auditLogService, "FIN_EXPENSE_CREATE", "public.fin_expense", id,
                FinanceAudit.stageDetail(actor, "none",
                        "expenseNo=" + no + ",dept=" + dept + ",category=" + category + ",amount=" + amount
                                + ",status=PENDING", "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("expenseNo", no);
        result.put("status", "PENDING");
        result.put("amount", amount);
        return result;
    }

    @Transactional
    public Map<String, Object> approveExpense(long id, String comment) {
        CurrentActor.Actor actor = CurrentActor.current();
        if (!FinanceRoles.has("FINANCE", "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务可审批费用");
        }
        Map<String, Object> before = requireExpense(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE public.fin_expense
                SET status = 'APPROVED', approved_by = ?, approved_by_user_id = ?, approved_at = now(), updated_at = now()
                WHERE id = ? AND status IN ('PENDING', 'PENDING_FINANCE', 'DRAFT')
                """, actor.name(), actor.userId(), id);
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "费用当前状态不可审批：" + beforeStatus);
        }
        FinanceAudit.log(auditLogService, "FIN_EXPENSE_APPROVE", "public.fin_expense", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=APPROVED", "APPROVED", comment));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", "APPROVED");
        result.put("approvedBy", actor.name());
        return result;
    }

    @Transactional
    public Map<String, Object> rejectExpense(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        if (!FinanceRoles.has("FINANCE", "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务可驳回费用");
        }
        Map<String, Object> before = requireExpense(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE public.fin_expense
                SET status = 'REJECTED', approved_by = ?, approved_by_user_id = ?, approved_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('PENDING', 'PENDING_FINANCE', 'DRAFT')
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "费用当前状态不可驳回：" + beforeStatus);
        }
        FinanceAudit.log(auditLogService, "FIN_EXPENSE_REJECT", "public.fin_expense", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", "REJECTED");
        return result;
    }

    public List<Map<String, Object>> listExpenses(String month) {
        if (month != null && !month.isBlank()) {
            String m = PeriodSupport.requireMonth(month);
            return jdbcTemplate.queryForList("""
                    SELECT e.id, e.expense_no, e.department_code, e.category, e.amount, e.expense_date, e.status,
                           e.submitted_by, e.approved_by, e.approved_at, e.source_type, e.source_id,
                           e.reject_reason
                    FROM public.fin_expense e
                    WHERE to_char(e.expense_date, 'YYYY-MM') = ?
                    ORDER BY e.expense_date DESC, e.id DESC
                    """, m);
        }
        return jdbcTemplate.queryForList("""
                SELECT e.id, e.expense_no, e.department_code, e.category, e.amount, e.expense_date, e.status,
                       e.submitted_by, e.approved_by, e.approved_at, e.source_type, e.source_id,
                       e.reject_reason
                FROM public.fin_expense e
                ORDER BY e.expense_date DESC, e.id DESC
                """);
    }

    private Map<String, Object> requireExpense(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM public.fin_expense WHERE id = ?", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "费用单不存在");
        }
    }

    private String autoExpenseNo(String sourceType, long sourceId) {
        String prefix = "AUTO-" + sourceType.trim().toUpperCase() + "-";
        String max = prefix + sourceId;
        return max.length() <= 40 ? max : (prefix.substring(0, 39 - String.valueOf(sourceId).length()) + sourceId);
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
