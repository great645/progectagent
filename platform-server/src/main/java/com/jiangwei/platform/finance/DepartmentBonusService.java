package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 部门奖金最小闭环（Batch2 财务 P1）：
 * 公式 = 岗位绩效基数 × KPI 得分/100 × 部门 KPI 系数；
 * 仅基于既有部门的基数/KPI/系数配置重算（无配置数据时不臆造），
 * 状态 CALCULATED → PENDING_FINANCE → APPROVED/REJECTED → PENDING_PAYROLL，
 * 审批记录真实审批人，APPROVED 可按 source_type=DEPARTMENT_BONUS 幂等推送工资调整。
 */
@Service
@RequiredArgsConstructor
public class DepartmentBonusService {

    private static final String FORMULA = "部门奖金 = 岗位绩效基数 × 部门 KPI 系数 × KPI 得分/100";

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final PayrollWorkflowService payrollWorkflowService;

    public String resolveMonth(String month) {
        if (month != null && !month.isBlank()) return PeriodSupport.requireMonth(month);
        String current = PeriodSupport.currentMonth();
        if (monthHasRows(current)) return current;
        String demo = PeriodSupport.DEMO_MONTH;
        if (!current.equals(demo) && monthHasRows(demo)) return demo;
        return current;
    }

    private boolean monthHasRows(String month) {
        Long c = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM perf.department_bonus WHERE to_char(period_month, 'YYYY-MM') = ?
                """, Long.class, month);
        return c != null && c > 0;
    }

    public List<Map<String, Object>> list(String month) {
        String m = resolveMonth(month);
        return jdbcTemplate.queryForList("""
                SELECT * FROM perf.department_bonus
                WHERE to_char(period_month, 'YYYY-MM') = ?
                ORDER BY id
                """, m);
    }

    /** 按统一公式重算 CALCULATED 记录（已审批/已推送记录不覆盖）。 */
    @Transactional
    public Map<String, Object> generate(String month) {
        String m = resolveMonth(month);
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM perf.department_bonus
                WHERE to_char(period_month, 'YYYY-MM') = ? AND status = 'CALCULATED'
                ORDER BY id
                """, m);
        if (rows.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("month", m);
            empty.put("generated", 0);
            empty.put("updated", 0);
            empty.put("reason", "该期间无 CALCULATED 部门奖金配置/基数/KPI 数据，未生成（系统不臆造基数）");
            return empty;
        }
        int updated = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            long id = ((Number) r.get("id")).longValue();
            BigDecimal base = dec(r.get("base_amount"));
            BigDecimal kpi = dec(r.get("kpi_score"));
            BigDecimal coefficient = r.get("coefficient") == null ? BigDecimal.ONE : dec(r.get("coefficient"));
            BigDecimal before = dec(r.get("amount"));
            BigDecimal amount = base.multiply(kpi).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP)
                    .multiply(coefficient).setScale(2, RoundingMode.HALF_UP);
            int n = jdbcTemplate.update("""
                    UPDATE perf.department_bonus
                    SET amount = ?, formula = ?, generated_at = now(), created_by = ?, created_by_user_id = ?,
                        updated_at = now()
                    WHERE id = ? AND status = 'CALCULATED'
                    """, amount, FORMULA, actor.name(), actor.userId(), id);
            if (n == 1) {
                updated++;
                total = total.add(amount);
                FinanceAudit.log(auditLogService, "DEPT_BONUS_GENERATE", "perf.department_bonus", id,
                        FinanceAudit.stageDetail(actor, "amount=" + before + ",status=CALCULATED",
                                "amount=" + amount + ",formula=" + FORMULA + ",status=CALCULATED",
                                "GENERATE", null));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("generated", updated);
        result.put("updated", updated);
        result.put("totalAmount", total.setScale(2, RoundingMode.HALF_UP));
        result.put("formula", FORMULA);
        return result;
    }

    @Transactional
    public Map<String, Object> submit(long id) {
        return transition(id, "PENDING_FINANCE", "SUBMIT", null,
                "status IN ('CALCULATED')");
    }

    @Transactional
    public Map<String, Object> approve(long id, String comment) {
        return transition(id, "APPROVED", "APPROVE", comment,
                "status IN ('CALCULATED','PENDING_FINANCE')");
    }

    @Transactional
    public Map<String, Object> reject(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireRow(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE perf.department_bonus
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('CALCULATED', 'PENDING_FINANCE', 'APPROVED')
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw conflict(beforeStatus, "驳回");
        }
        FinanceAudit.log(auditLogService, "DEPT_BONUS_REJECT", "perf.department_bonus", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", "REJECTED");
    }

    /** 已审批部门奖金幂等推送工资调整（source_type=DEPARTMENT_BONUS, source_id=部门奖金 id）。 */
    @Transactional
    public Map<String, Object> pushToPayroll(String month) {
        String m = resolveMonth(month);
        CurrentActor.Actor actor = CurrentActor.current();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM perf.department_bonus
                WHERE to_char(period_month, 'YYYY-MM') = ? AND status = 'APPROVED'
                  AND payroll_adjustment_id IS NULL
                ORDER BY id
                """, m);
        int pushed = 0;
        int skippedNoEmployee = 0;
        List<Long> adjustmentIds = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            long id = ((Number) r.get("id")).longValue();
            String employeeName = r.get("employee_name") == null ? null : String.valueOf(r.get("employee_name"));
            List<Map<String, Object>> employees = employeeName == null ? List.of() : jdbcTemplate.queryForList("""
                    SELECT id, user_id FROM org.employee
                    WHERE name = ? AND status = 'ACTIVE' ORDER BY id LIMIT 1
                    """, employeeName);
            if (employees.isEmpty()) {
                skippedNoEmployee++;
                continue;
            }
            long employeeId = ((Number) employees.get(0).get("id")).longValue();
            Long userId = employees.get(0).get("user_id") == null
                    ? null : ((Number) employees.get(0).get("user_id")).longValue();
            BigDecimal amount = dec(r.get("amount"));
            if (amount.signum() <= 0) {
                skippedNoEmployee++;
                continue;
            }
            String reason = m + " 部门奖金（" + r.get("department_name") + "，" + employeeName
                    + "；岗位绩效基数 " + dec(r.get("base_amount")) + " × KPI得分 " + dec(r.get("kpi_score"))
                    + "/100 × 系数 " + (r.get("coefficient") == null ? "1" : r.get("coefficient"))
                    + " = " + amount + "）";
            Map<String, Object> created = payrollWorkflowService.createAdjustmentFromSource(
                    employeeId, userId, m, "BONUS", amount, reason, "DEPARTMENT_BONUS", id);
            long adjustmentId = ((Number) created.get("id")).longValue();
            int n = jdbcTemplate.update("""
                    UPDATE perf.department_bonus
                    SET status = 'PENDING_PAYROLL', payroll_adjustment_id = ?, updated_at = now()
                    WHERE id = ? AND status = 'APPROVED'
                    """, adjustmentId, id);
            if (n == 1) {
                pushed++;
                adjustmentIds.add(adjustmentId);
                FinanceAudit.log(auditLogService, "DEPT_BONUS_PUSH_PAYROLL", "perf.department_bonus", id,
                        FinanceAudit.stageDetail(actor, "status=APPROVED,payrollAdjustmentId=null",
                                "status=PENDING_PAYROLL,adjustmentId=" + adjustmentId, "PUSH_PAYROLL", reason));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("pushed", pushed);
        result.put("skippedNoEmployee", skippedNoEmployee);
        result.put("adjustmentIds", adjustmentIds);
        return result;
    }

    private Map<String, Object> transition(long id, String target, String action, String comment, String fromClause) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireRow(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows;
        if ("APPROVED".equals(target)) {
            rows = jdbcTemplate.update("""
                    UPDATE perf.department_bonus
                    SET status = 'APPROVED', approved_by = ?, approved_by_user_id = ?, approved_at = now(),
                        updated_at = now()
                    WHERE id = ? AND""" + " " + fromClause, actor.name(), actor.userId(), id);
        } else {
            rows = jdbcTemplate.update("""
                    UPDATE perf.department_bonus
                    SET status = 'PENDING_FINANCE', updated_at = now()
                    WHERE id = ? AND""" + " " + fromClause, id);
        }
        if (rows == 0) {
            throw conflict(beforeStatus, action);
        }
        FinanceAudit.log(auditLogService, "DEPT_BONUS_" + action, "perf.department_bonus", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=" + target, action, comment));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", target);
        result.put("actor", actor.name());
        return result;
    }

    private Map<String, Object> requireRow(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM perf.department_bonus WHERE id = ?", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "部门奖金记录不存在");
        }
    }

    private ResponseStatusException conflict(String status, String action) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "部门奖金当前状态 " + status + " 不允许" + action + "（请刷新后重试）");
    }

    private BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o));
    }
}
