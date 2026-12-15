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
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 工资调整与工资支付工作流（D2 单一支付账本 fin.payroll_batch / payroll_batch_line）。
 * 调整：财务主管 → 管理层；支付批次：DRAFT → PENDING_FINANCE → APPROVED → DISPATCHED → PAID，
 * 以及 REJECTED / CANCELLED / FAILED 终态与释放。
 */
@Service
@RequiredArgsConstructor
public class PayrollWorkflowService {

    private static final Set<String> ADJUSTMENT_TYPES = Set.of("BONUS", "SALARY", "CLAWBACK", "DEDUCTION");
    private static final Set<String> DIRECTIONS = Set.of("INCOME", "DEDUCTION");
    private static final String PENDING_FINANCE = "PENDING_FINANCE";
    private static final String PENDING_MANAGEMENT = "PENDING_MANAGEMENT";
    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";
    private static final String CANCELLED = "CANCELLED";

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final FinExpenseService finExpenseService;

    // ------------------------------------------------------------------ 查询

    public String resolveMonth(String month) {
        if (month != null && !month.isBlank()) return PeriodSupport.requireMonth(month);
        String current = PeriodSupport.currentMonth();
        if (monthHasData(current)) return current;
        String demo = PeriodSupport.DEMO_MONTH;
        if (!current.equals(demo) && monthHasData(demo)) return demo;
        return current;
    }

    private boolean monthHasData(String month) {
        Long cnt = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM fin.payroll_adjustment WHERE to_char(period_month, 'YYYY-MM') = ?
                """, Long.class, month);
        return cnt != null && cnt > 0;
    }

    public Map<String, Object> overview(String month) {
        String requested = month;
        String m = resolveMonth(month);
        boolean fallback = (requested == null || requested.isBlank()) && !m.equals(PeriodSupport.currentMonth());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("demoFallback", fallback);
        result.put("adjustments", adjustments(m));
        List<Map<String, Object>> candidates = candidates(m);
        result.put("candidates", candidates);
        result.put("batches", batches());
        BigDecimal approvedUnpaid = candidates.stream()
                .map(x -> dec(x.get("amount")))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal inTransit = dec(jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(total_amount), 0) FROM fin.payroll_batch
                WHERE to_char(period_month, 'YYYY-MM') = ?
                  AND status IN ('DRAFT', 'PENDING_FINANCE', 'APPROVED', 'DISPATCHED')
                """, BigDecimal.class, m));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("adjustmentPending", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM fin.payroll_adjustment
                WHERE to_char(period_month, 'YYYY-MM') = ?
                  AND status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE', 'PENDING_MANAGEMENT')
                """, Long.class, m));
        summary.put("approvedUnpaid", approvedUnpaid);
        summary.put("candidateCount", candidates.size());
        summary.put("inTransitAmount", inTransit);
        result.put("summary", summary);
        return result;
    }

    public List<Map<String, Object>> adjustments(String month) {
        String m = resolveMonth(month);
        return jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month,
                       a.adjustment_type, a.direction, a.amount,
                       CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END AS signed_amount,
                       a.reason, a.status, a.source_type, a.source_id,
                       a.finance_approved_by, a.finance_approved_at,
                       a.management_approved_by, a.management_approved_at,
                       a.rejected_by, a.rejected_at, a.reject_reason,
                       a.cancelled_by, a.cancelled_at, a.cancel_reason,
                       a.created_by, a.created_at,
                       e.name AS employee_name, e.employee_no,
                       r.name AS region_name, d.name AS department_name
                FROM fin.payroll_adjustment a
                LEFT JOIN org.employee e ON e.id = a.employee_id
                LEFT JOIN org.region r ON r.id = e.region_id
                LEFT JOIN public.md_department d ON d.id = e.department_id
                WHERE to_char(a.period_month, 'YYYY-MM') = ?
                ORDER BY a.id DESC
                """, m);
    }

    public List<Map<String, Object>> candidates(String month) {
        String m = resolveMonth(month);
        return jdbcTemplate.queryForList("""
                SELECT a.id AS adjustment_id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month,
                       a.adjustment_type, a.direction,
                       CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END AS amount,
                       ABS(a.amount) AS gross_amount,
                       a.reason,
                       e.name AS employee_name, e.employee_no,
                       e.region_id, e.department_id,
                       r.name AS region_name, d.name AS department_name
                FROM fin.payroll_adjustment a
                LEFT JOIN org.employee e ON e.id = a.employee_id
                LEFT JOIN org.region r ON r.id = e.region_id
                LEFT JOIN public.md_department d ON d.id = e.department_id
                WHERE a.status = 'APPROVED'
                  AND to_char(a.period_month, 'YYYY-MM') = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM fin.payroll_batch_line l
                      WHERE l.source_type = 'ADJUSTMENT' AND l.source_id = a.id
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM fin.payment_plan_line pl
                      WHERE pl.payroll_adjustment_id = a.id
                  )
                ORDER BY r.name, d.name, e.name
                """, m);
    }

    // ------------------------------------------------------------------ 调整单

    @Transactional
    public Map<String, Object> createAdjustment(Map<String, Object> body) {
        CurrentActor.Actor actor = CurrentActor.current();
        Long employeeId = longVal(body.get("employeeId"), "employeeId");
        if (employeeId == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "employeeId 不能为空");
        }
        Map<String, Object> employee = requireEmployee(employeeId);
        if (!"ACTIVE".equalsIgnoreCase(String.valueOf(employee.get("status")))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "员工非在职状态，不能创建工资调整");
        }
        String period = periodFromBody(body.get("periodMonth"));
        String type = str(body.get("adjustmentType"));
        type = type == null || type.isBlank() ? "BONUS" : type.trim().toUpperCase(Locale.ROOT);
        if (!ADJUSTMENT_TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "调整类型仅支持 BONUS/SALARY/CLAWBACK/DEDUCTION");
        }
        BigDecimal rawAmount;
        try {
            rawAmount = new BigDecimal(String.valueOf(body.get("amount")).trim());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "金额格式不正确");
        }
        if (rawAmount.signum() == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "金额不能为 0");
        }
        String direction = str(body.get("direction"));
        if (rawAmount.signum() < 0 && (direction == null || direction.isBlank())) {
            direction = "DEDUCTION";
        }
        BigDecimal magnitude = rawAmount.abs();
        if (magnitude.stripTrailingZeros().scale() > 2) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "金额最多保留两位小数");
        }
        if (magnitude.compareTo(new BigDecimal("100000000")) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "金额超出允许范围");
        }
        magnitude = magnitude.setScale(2, RoundingMode.HALF_UP);
        if (direction == null || direction.isBlank()) {
            direction = ("CLAWBACK".equals(type) || "DEDUCTION".equals(type)) ? "DEDUCTION" : "INCOME";
        } else {
            direction = direction.trim().toUpperCase(Locale.ROOT);
        }
        if (!DIRECTIONS.contains(direction)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "direction 仅支持 INCOME/DEDUCTION");
        }
        // rep_id 统一按 employee.user_id 映射，不再信任前端传入的旧 repId
        Long repId = employee.get("user_id") == null ? null : ((Number) employee.get("user_id")).longValue();
        String reason = str(body.get("reason"));
        if (reason != null && reason.length() > 300) reason = reason.substring(0, 300);

        Long duplicate = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM fin.payroll_adjustment
                WHERE employee_id = ? AND to_char(period_month, 'YYYY-MM') = ?
                  AND adjustment_type = ? AND direction = ? AND ABS(amount) = ?
                  AND status NOT IN ('REJECTED', 'CANCELLED')
                """, Long.class, employeeId, period, type, direction, magnitude);
        if (duplicate != null && duplicate > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已存在相同员工/期间/类型/金额的工资调整单");
        }
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.payroll_adjustment_no_seq')", Long.class);
        String no = "PA-" + period.replace("-", "") + "-" + String.format("%06d", seq == null ? 0 : seq);
        jdbcTemplate.update("""
                INSERT INTO fin.payroll_adjustment
                (adjustment_no, employee_id, rep_id, period_month, adjustment_type, direction, amount, reason, status,
                 created_by, created_by_user_id, updated_at)
                VALUES (?, ?, ?, ?::date, ?, ?, ?, ?, 'PENDING_FINANCE', ?, ?, now())
                """, no, employeeId, repId, period + "-01", type, direction, magnitude, reason == null ? "" : reason,
                actor.name(), actor.userId());
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = ?", Long.class, no);
        FinanceAudit.log(auditLogService, "PAYROLL_CREATE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "none",
                        "adjustmentNo=" + no + ",employeeId=" + employeeId + ",repId=" + repId
                                + ",period=" + period + ",type=" + type + ",direction=" + direction
                                + ",amount=" + magnitude + ",status=PENDING_FINANCE", "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("adjustmentNo", no);
        result.put("status", PENDING_FINANCE);
        result.put("employeeId", employeeId);
        result.put("repId", repId);
        result.put("direction", direction);
        result.put("amount", magnitude);
        result.put("signedAmount", "DEDUCTION".equals(direction) ? magnitude.negate() : magnitude);
        return result;
    }

    /** 奖金等来源单生成工资调整（按 source_type+source_id 幂等）。 */
    @Transactional
    public Map<String, Object> createAdjustmentFromSource(long employeeId, Long repId, String periodMonth,
                                                         String type, BigDecimal amount, String reason,
                                                         String sourceType, long sourceId) {
        String period = PeriodSupport.requireMonth(periodMonth);
        List<Long> existing = jdbcTemplate.queryForList("""
                SELECT id FROM fin.payroll_adjustment WHERE source_type = ? AND source_id = ?
                """, Long.class, sourceType, sourceId);
        if (!existing.isEmpty()) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", existing.get(0));
            result.put("existing", true);
            return result;
        }
        CurrentActor.Actor actor = CurrentActor.current();
        BigDecimal magnitude = amount.abs().setScale(2, RoundingMode.HALF_UP);
        String direction = amount.signum() < 0 ? "DEDUCTION" : "INCOME";
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.payroll_adjustment_no_seq')", Long.class);
        String no = "PA-" + period.replace("-", "") + "-" + String.format("%06d", seq == null ? 0 : seq);
        try {
            jdbcTemplate.update("""
                    INSERT INTO fin.payroll_adjustment
                    (adjustment_no, employee_id, rep_id, period_month, adjustment_type, direction, amount, reason,
                     status, source_type, source_id, created_by, created_by_user_id, updated_at)
                    VALUES (?, ?, ?, ?::date, ?, ?, ?, ?, 'PENDING_FINANCE', ?, ?, ?, ?, now())
                    """, no, employeeId, repId, period + "-01", type, direction, magnitude,
                    reason == null ? "" : reason, sourceType, sourceId, actor.name(), actor.userId());
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "来源单已生成工资调整单，请勿重复生成");
        }
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = ?", Long.class, no);
        FinanceAudit.log(auditLogService, "PAYROLL_CREATE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "none",
                        "source=" + sourceType + ":" + sourceId + ",adjustmentNo=" + no + ",amount=" + magnitude
                                + ",status=PENDING_FINANCE", "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("adjustmentNo", no);
        result.put("status", PENDING_FINANCE);
        result.put("existing", false);
        return result;
    }

    @Transactional
    public Map<String, Object> submitAdjustment(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'PENDING_FINANCE', updated_at = now()
                WHERE id = ? AND status IN ('DRAFT', 'PENDING')
                """, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "提交");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_SUBMIT", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=PENDING_FINANCE", "SUBMIT", null));
        return Map.of("id", id, "status", PENDING_FINANCE);
    }

    @Transactional
    public Map<String, Object> financeApproveAdjustment(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'PENDING_MANAGEMENT', finance_approved_by = ?, finance_approved_user_id = ?,
                    finance_approved_at = now(), updated_at = now()
                WHERE id = ? AND status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE')
                """, actor.name(), actor.userId(), id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "财务审批");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_FINANCE_APPROVE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=PENDING_MANAGEMENT",
                        "APPROVED", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", PENDING_MANAGEMENT);
        result.put("financeApprovedBy", actor.name());
        return result;
    }

    @Transactional
    public Map<String, Object> managementApproveAdjustment(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'APPROVED', management_approved_by = ?, management_approved_user_id = ?,
                    management_approved_at = now(), updated_at = now()
                WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "管理层审批");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_MANAGEMENT_APPROVE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=APPROVED", "APPROVED", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", APPROVED);
        result.put("managementApprovedBy", actor.name());
        return result;
    }

    @Transactional
    public Map<String, Object> financeRejectAdjustment(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE')
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "财务驳回");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_FINANCE_REJECT", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED);
    }

    @Transactional
    public Map<String, Object> managementRejectAdjustment(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "管理层驳回");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_MANAGEMENT_REJECT", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED);
    }

    @Transactional
    public Map<String, Object> cancelAdjustment(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        Long inBatch = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM fin.payroll_batch_line WHERE source_type = 'ADJUSTMENT' AND source_id = ?
                """, Long.class, id);
        if (inBatch != null && inBatch > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工资调整已进入支付批次，请先取消/驳回批次");
        }
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'CANCELLED', cancelled_by = ?, cancelled_at = now(), cancel_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE', 'PENDING_MANAGEMENT', 'APPROVED')
                """, actor.name(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "取消");
        }
        FinanceAudit.log(auditLogService, "PAYROLL_CANCEL", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=CANCELLED", "CANCELLED", reason));
        return Map.of("id", id, "status", CANCELLED);
    }

    // ------------------------------------------------------------------ 支付批次

    @Transactional
    public Map<String, Object> createBatch(String month) {
        String m = resolveMonth(month);
        CurrentActor.Actor actor = CurrentActor.current();
        // 期间级事务锁，串行化同月批次创建
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtext(?))",
                (ResultSetExtractor<Object>) rs -> null, "payroll_batch:" + m);
        List<Map<String, Object>> active = jdbcTemplate.queryForList("""
                SELECT id, batch_no, status FROM fin.payroll_batch
                WHERE to_char(period_month, 'YYYY-MM') = ?
                  AND status IN ('DRAFT', 'PENDING_FINANCE', 'APPROVED')
                ORDER BY id DESC LIMIT 1
                """, m);
        if (!active.isEmpty()) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("created", false);
            result.put("reason", "当月存在尚未完成支付的批次，请先提交/审批/取消该批次");
            result.put("batchId", active.get(0).get("id"));
            result.put("batchNo", active.get(0).get("batch_no"));
            result.put("status", active.get(0).get("status"));
            return result;
        }
        // 锁定候选调整单，避免与审批/取消并发
        jdbcTemplate.queryForList("""
                SELECT id FROM fin.payroll_adjustment
                WHERE status = 'APPROVED' AND to_char(period_month, 'YYYY-MM') = ?
                FOR UPDATE
                """, Long.class, m);
        List<Map<String, Object>> items = candidates(m);
        if (items.isEmpty()) {
            return Map.of("created", false, "reason", "没有可支付的已审批工资调整");
        }
        BigDecimal total = items.stream()
                .map(x -> dec(x.get("amount")))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.payroll_batch_no_seq')", Long.class);
        String batchNo = "PAYB-" + m.replace("-", "") + "-" + String.format("%06d", seq == null ? 0 : seq);
        jdbcTemplate.update("""
                INSERT INTO fin.payroll_batch
                (batch_no, period_month, total_amount, line_count, status, created_by, created_by_user_id, updated_at)
                VALUES (?, ?::date, ?, ?, 'DRAFT', ?, ?, now())
                """, batchNo, m + "-01", total, items.size(), actor.name(), actor.userId());
        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_batch WHERE batch_no = ?", Long.class, batchNo);
        for (Map<String, Object> item : items) {
            String type = String.valueOf(item.get("adjustment_type"));
            String category = "BONUS".equalsIgnoreCase(type) ? "BONUS" : "SALARY";
            try {
                jdbcTemplate.update("""
                        INSERT INTO fin.payroll_batch_line
                        (batch_id, employee_id, rep_id, region_id, department_id, amount, payee, source_type, source_id,
                         category, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'ADJUSTMENT', ?, ?, now())
                        """, batchId, item.get("employee_id"), item.get("rep_id"), item.get("region_id"),
                        item.get("department_id"), dec(item.get("amount")), item.get("employee_name"),
                        item.get("adjustment_id"), category);
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工资调整已进入其他支付批次，请刷新后重试");
            }
        }
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_CREATE", "fin.payroll_batch", batchId,
                FinanceAudit.stageDetail(actor, "none",
                        "batchNo=" + batchNo + ",month=" + m + ",total=" + total + ",lineCount=" + items.size()
                                + ",status=DRAFT", "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", true);
        result.put("batchId", batchId);
        result.put("batchNo", batchNo);
        result.put("total", total);
        result.put("lineCount", items.size());
        result.put("status", "DRAFT");
        return result;
    }

    public List<Map<String, Object>> batches() {
        return jdbcTemplate.queryForList("""
                SELECT b.*, COUNT(l.id) AS actual_lines
                FROM fin.payroll_batch b
                LEFT JOIN fin.payroll_batch_line l ON l.batch_id = b.id
                GROUP BY b.id ORDER BY b.id DESC
                """);
    }

    public Map<String, Object> batchDetail(long id) {
        Map<String, Object> batch = requireBatch(id);
        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT l.*, e.name AS employee_name, r.name AS region_name, d.name AS department_name
                FROM fin.payroll_batch_line l
                LEFT JOIN org.employee e ON e.id = l.employee_id
                LEFT JOIN org.region r ON r.id = l.region_id
                LEFT JOIN public.md_department d ON d.id = l.department_id
                WHERE l.batch_id = ? ORDER BY r.name, d.name, e.name
                """, id);
        Map<String, Object> result = new LinkedHashMap<>(batch);
        result.put("lines", lines);
        return result;
    }

    @Transactional
    public Map<String, Object> submitBatch(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'PENDING_FINANCE', submitted_by = ?, submitted_by_user_id = ?,
                    submitted_at = now(), updated_at = now()
                WHERE id = ? AND status = 'DRAFT'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "提交");
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_SUBMIT", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=PENDING_FINANCE", "SUBMIT", null));
        return Map.of("id", id, "status", PENDING_FINANCE);
    }

    @Transactional
    public Map<String, Object> financeApproveBatch(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'APPROVED', finance_approved_by = ?, finance_approved_user_id = ?,
                    finance_approved_at = now(), updated_at = now()
                WHERE id = ? AND status = 'PENDING_FINANCE'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "财务审批");
        // 权责发生制：财务批准时按科目入账（幂等），投送/标记发放不重复入账
        List<Map<String, Object>> grouped = jdbcTemplate.queryForList("""
                SELECT COALESCE(NULLIF(l.category, ''), CASE WHEN a.adjustment_type = 'BONUS' THEN 'BONUS' ELSE 'SALARY' END)
                           AS category,
                       SUM(l.amount) AS amount
                FROM fin.payroll_batch_line l
                LEFT JOIN fin.payroll_adjustment a ON l.source_type = 'ADJUSTMENT' AND a.id = l.source_id
                WHERE l.batch_id = ?
                GROUP BY 1
                """, id);
        LocalDate expenseDate = toLocalDate(before.get("period_month"));
        for (Map<String, Object> g : grouped) {
            BigDecimal amount = dec(g.get("amount"));
            if (amount.signum() == 0) continue;
            String category = String.valueOf(g.get("category"));
            String sourceType = "PAYROLL_BATCH_" + category.toUpperCase(Locale.ROOT);
            finExpenseService.postExpense(sourceType, id, "ALL", category, amount, expenseDate, actor.name());
        }
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_FINANCE_APPROVE", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=APPROVED, postedExpenseGroups=" + grouped.size(), "APPROVED", null));
        return Map.of("id", id, "status", APPROVED);
    }

    @Transactional
    public Map<String, Object> financeRejectBatch(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status = 'PENDING_FINANCE'
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "财务驳回");
        int released = jdbcTemplate.update("DELETE FROM fin.payroll_batch_line WHERE batch_id = ?", id);
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_REJECT", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=REJECTED, releasedLines=" + released, "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED, "releasedLines", released);
    }

    @Transactional
    public Map<String, Object> cancelBatch(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'CANCELLED', cancelled_by = ?, cancelled_at = now(), cancel_reason = ?, updated_at = now()
                WHERE id = ? AND status IN ('DRAFT', 'PENDING_FINANCE', 'APPROVED')
                """, actor.name(), reason == null ? "" : reason, id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "取消");
        int released = jdbcTemplate.update("DELETE FROM fin.payroll_batch_line WHERE batch_id = ?", id);
        if (APPROVED.equals(beforeStatus)) {
            finExpenseService.reverseExpense("PAYROLL_BATCH_SALARY", id);
            finExpenseService.reverseExpense("PAYROLL_BATCH_BONUS", id);
        }
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_CANCEL", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=CANCELLED, releasedLines=" + released, "CANCELLED", reason));
        return Map.of("id", id, "status", CANCELLED, "releasedLines", released);
    }

    @Transactional
    public Map<String, Object> dispatchBatch(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'DISPATCHED', dispatched_at = now(), dispatched_by = ?,
                    dispatched_by_user_id = ?, updated_at = now()
                WHERE id = ? AND status = 'APPROVED'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "投送");
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_DISPATCH", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=DISPATCHED", "DISPATCH", null));
        return Map.of("id", id, "status", "DISPATCHED");
    }

    @Transactional
    public Map<String, Object> markBatchPaid(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'PAID', paid_at = now(), paid_by = ?, updated_at = now()
                WHERE id = ? AND status = 'DISPATCHED'
                """, actor.name(), id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "发放确认");
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_PAID", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=PAID", "PAID", null));
        return Map.of("id", id, "status", "PAID");
    }

    @Transactional
    public Map<String, Object> failBatch(long id, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'FAILED', failed_reason = ?, failed_at = now(), updated_at = now()
                WHERE id = ? AND status = 'DISPATCHED'
                """, reason == null ? "" : reason, id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "发放失败");
        int released = jdbcTemplate.update("DELETE FROM fin.payroll_batch_line WHERE batch_id = ?", id);
        finExpenseService.reverseExpense("PAYROLL_BATCH_SALARY", id);
        finExpenseService.reverseExpense("PAYROLL_BATCH_BONUS", id);
        FinanceAudit.log(auditLogService, "PAYROLL_BATCH_FAIL", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=FAILED, releasedLines=" + released, "FAILED", reason));
        return Map.of("id", id, "status", "FAILED", "releasedLines", released);
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> requireEmployee(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, employee_no, user_id, status FROM org.employee WHERE id = ?
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "员工不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> requireAdjustment(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT * FROM fin.payroll_adjustment WHERE id = ?
                """, id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工资调整单不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> requireBatch(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM fin.payroll_batch WHERE id = ?", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工资支付批次不存在");
        }
    }

    private ResponseStatusException conflict(String entity, String status, String action) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                entity + "当前状态 " + status + " 不允许" + action + "（请刷新后重试）");
    }

    private String periodFromBody(Object o) {
        String s = str(o);
        if (s == null || s.isBlank()) {
            return PeriodSupport.currentMonth();
        }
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

    private LocalDate toLocalDate(Object o) {
        if (o == null) return LocalDate.now();
        if (o instanceof Date d) return d.toLocalDate();
        if (o instanceof LocalDate d) return d;
        try {
            return LocalDate.parse(String.valueOf(o).substring(0, 10));
        } catch (Exception e) {
            return LocalDate.now();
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
