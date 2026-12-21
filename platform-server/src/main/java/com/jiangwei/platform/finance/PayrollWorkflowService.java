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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 工资调整与工资支付工作流（D2 单一支付账本 fin.payroll_batch / payroll_batch_line）。
 * 调整链（v2）：直属上级(PENDING_DIRECT_MANAGER) → 部门主管(PENDING_DEPT_MANAGER) → 财务主管(PENDING_FINANCE)，
 * 财务终审通过即 APPROVED；旧 PENDING_MANAGEMENT/management 接口仅兼容历史单据。
 * 支付批次：DRAFT → PENDING_FINANCE → APPROVED → DISPATCHED → PAID，
 * 以及 REJECTED / CANCELLED / FAILED 终态与释放。
 * 支付规则：每月 4 日财务审核、5 日全公司统一发放（演示模式不强制日期）。
 */
@Service
@RequiredArgsConstructor
public class PayrollWorkflowService {

    private static final Set<String> ADJUSTMENT_TYPES = Set.of("BONUS", "SALARY", "CLAWBACK", "DEDUCTION");
    private static final Set<String> DIRECTIONS = Set.of("INCOME", "DEDUCTION");
    private static final String PENDING_DIRECT_MANAGER = "PENDING_DIRECT_MANAGER";
    private static final String PENDING_DEPT_MANAGER = "PENDING_DEPT_MANAGER";
    private static final String PENDING_FINANCE = "PENDING_FINANCE";
    private static final String PENDING_MANAGEMENT = "PENDING_MANAGEMENT";
    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";
    private static final String CANCELLED = "CANCELLED";

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final FinExpenseService finExpenseService;

    private record ChainNode(Long employeeId, String name, Long userId, String stepRole) {
    }

    private record PayrollChain(ChainNode direct, ChainNode dept, ChainNode finance) {
        String initialStatus() {
            if (direct != null) return PENDING_DIRECT_MANAGER;
            if (dept != null) return PENDING_DEPT_MANAGER;
            return PENDING_FINANCE;
        }

        boolean empty() {
            return direct == null && dept == null && finance == null;
        }
    }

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

    /** 保留原支付日历，回执登记与银行操作相互独立。 */
    public Map<String, Object> paymentSchedule(String month) {
        String m = resolveMonth(month);
        Map<String, Object> schedule = new LinkedHashMap<>();
        schedule.put("month", m);
        schedule.put("reviewDate", m + "-04");
        schedule.put("payDate", m + "-05");
        schedule.put("companyWide", true);
        schedule.put("demoMode", false);
        schedule.put("receiptRequired", true);
        schedule.put("note", "每月 4 日审核、5 日发放为参考日期。这里只登记财务处理和支付回执，不连接银行。");
        return schedule;
    }

    public Map<String, Object> overview(String month) {
        String requested = month;
        String m = resolveMonth(month);
        boolean fallback = (requested == null || requested.isBlank()) && !m.equals(PeriodSupport.currentMonth());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("demoFallback", fallback);
        result.put("schedule", paymentSchedule(m));
        result.put("adjustments", adjustments(m));
        List<Map<String, Object>> candidates = candidates(m);
        result.put("candidates", candidates);
        result.put("excludedDemoCount", jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM fin.payroll_adjustment a
                WHERE a.status = 'APPROVED' AND to_char(a.period_month, 'YYYY-MM') = ?
                  AND (a.source_type ILIKE 'DEMO%' OR a.adjustment_no ILIKE 'PA-DEMO-%' OR a.created_by = '演示数据')
                """, Long.class, m));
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
                  AND status IN ('DRAFT', 'PENDING', 'PENDING_DIRECT_MANAGER', 'PENDING_DEPT_MANAGER',
                                 'PENDING_FINANCE', 'PENDING_MANAGEMENT')
                """, Long.class, m));
        summary.put("approvedUnpaid", approvedUnpaid);
        summary.put("candidateCount", candidates.size());
        summary.put("inTransitAmount", inTransit);
        result.put("summary", summary);
        return result;
    }

    public List<Map<String, Object>> adjustments(String month) {
        String m = resolveMonth(month);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month,
                       a.adjustment_type, a.direction, a.amount,
                       CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END AS signed_amount,
                       a.reason, a.status, a.source_type, a.source_id,
                       a.direct_approver_employee_id, a.direct_approver_name,
                       a.direct_approved_by, a.direct_approved_user_id, a.direct_approved_at,
                       a.dept_approver_employee_id, a.dept_approver_name,
                       a.dept_approved_by, a.dept_approved_user_id, a.dept_approved_at,
                       a.finance_approved_by, a.finance_approved_user_id, a.finance_approved_at,
                       a.management_approved_by, a.management_approved_user_id, a.management_approved_at,
                       a.rejected_by, a.rejected_by_user_id, a.rejected_at, a.reject_reason,
                       a.cancelled_by, a.cancelled_at, a.cancel_reason,
                       a.created_by, a.created_by_user_id, a.created_at,
                       e.name AS employee_name, e.employee_no,
                       r.name AS region_name, d.name AS department_name,
                       (SELECT f.name FROM org.employee f WHERE f.employee_no = 'E-FIN-01' LIMIT 1)
                           AS finance_approver_name
                FROM fin.payroll_adjustment a
                LEFT JOIN org.employee e ON e.id = a.employee_id
                LEFT JOIN org.region r ON r.id = e.region_id
                LEFT JOIN public.md_department d ON d.id = e.department_id
                WHERE to_char(a.period_month, 'YYYY-MM') = ?
                ORDER BY a.id DESC
                """, m);
        List<Map<String, Object>> enriched = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            enriched.add(enrichAdjustmentRow(row));
        }
        return enriched;
    }

    private Map<String, Object> enrichAdjustmentRow(Map<String, Object> source) {
        Map<String, Object> row = new LinkedHashMap<>(source);
        String status = str(row.get("status"));
        String directName = firstNonBlank(row.get("direct_approver_name"), row.get("direct_approved_by"));
        String deptName = firstNonBlank(row.get("dept_approver_name"), row.get("dept_approved_by"));
        String financeName = firstNonBlank(row.get("finance_approver_name"), row.get("finance_approved_by"));
        String managementName = firstNonBlank(row.get("management_approved_by"), "管理层");
        row.put("directApproverName", directName);
        row.put("deptApproverName", deptName);
        row.put("financeApproverName", financeName);
        row.put("directApprovedBy", row.get("direct_approved_by"));
        row.put("directApprovedAt", row.get("direct_approved_at"));
        row.put("deptApprovedBy", row.get("dept_approved_by"));
        row.put("deptApprovedAt", row.get("dept_approved_at"));
        row.put("financeApprovedBy", row.get("finance_approved_by"));
        row.put("financeApprovedAt", row.get("finance_approved_at"));
        row.put("managementApprovedBy", row.get("management_approved_by"));
        row.put("managementApprovedAt", row.get("management_approved_at"));
        String stepLabel;
        String approverName;
        if (status == null) {
            stepLabel = "待审批";
            approverName = "";
        } else {
            switch (status) {
                case PENDING_DIRECT_MANAGER -> {
                    stepLabel = "直属上级审批";
                    approverName = directName;
                }
                case PENDING_DEPT_MANAGER -> {
                    stepLabel = "部门主管审批";
                    approverName = deptName;
                }
                case PENDING_FINANCE -> {
                    stepLabel = "财务主管审批";
                    approverName = financeName;
                }
                case PENDING_MANAGEMENT -> {
                    stepLabel = "管理层审批";
                    approverName = managementName;
                }
                case "DRAFT", "PENDING" -> {
                    stepLabel = "待提交";
                    approverName = "";
                }
                case APPROVED -> {
                    stepLabel = "已通过";
                    approverName = firstNonBlank(row.get("finance_approved_by"),
                            row.get("dept_approved_by"), row.get("direct_approved_by"),
                            row.get("management_approved_by"));
                }
                case REJECTED -> {
                    stepLabel = "已驳回";
                    approverName = str(row.get("rejected_by"));
                }
                case CANCELLED -> {
                    stepLabel = "已取消";
                    approverName = str(row.get("cancelled_by"));
                }
                default -> {
                    stepLabel = status;
                    approverName = "";
                }
            }
        }
        row.put("currentStepLabel", stepLabel);
        row.put("currentApproverName", approverName == null ? "" : approverName);
        row.put("statusLabel", statusLabel(status));
        return row;
    }

    private String firstNonBlank(Object... values) {
        for (Object v : values) {
            if (v != null && !String.valueOf(v).isBlank()) {
                return String.valueOf(v);
            }
        }
        return "";
    }

    private String statusLabel(String status) {
        if (status == null) return "未知";
        return switch (status) {
            case "DRAFT" -> "草稿";
            case "PENDING", "PENDING_DIRECT_MANAGER", "PENDING_DEPT_MANAGER", "PENDING_FINANCE",
                 "PENDING_MANAGEMENT" -> "审批中";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "CANCELLED" -> "已取消";
            default -> status;
        };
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
                  AND coalesce(a.source_type,'') NOT ILIKE 'DEMO%'
                  AND a.adjustment_no NOT ILIKE 'PA-DEMO-%'
                  AND coalesce(a.created_by, '') <> '演示数据'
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

    // ------------------------------------------------------------------ 审批链解析

    private PayrollChain resolveChain(Map<String, Object> employee) {
        long employeeId = ((Number) employee.get("id")).longValue();
        Set<Long> seen = new HashSet<>();
        seen.add(employeeId);
        Long managerId = ApprovalChainLookup.asLong(employee.get("manager_id"));
        ChainNode direct = acceptNode(seen, managerId, "DIRECT");
        Long departmentId = ApprovalChainLookup.asLong(employee.get("department_id"));
        Long deptLeaderId = ApprovalChainLookup.departmentLeader(jdbcTemplate, departmentId).employeeId();
        ChainNode dept = acceptNode(seen, deptLeaderId, "DEPT");
        ApprovalChainLookup.Approver finance = ApprovalChainLookup.financeManager(jdbcTemplate);
        ChainNode financeNode = acceptNode(seen, finance.employeeId(), "FINANCE");
        return new PayrollChain(direct, dept, financeNode);
    }

    private ChainNode acceptNode(Set<Long> seen, Long employeeId, String stepRole) {
        if (employeeId == null || seen.contains(employeeId)) {
            return null;
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT e.id, e.name, e.user_id
                FROM org.employee e
                JOIN public.sys_user u ON u.id = e.user_id
                WHERE e.id = ? AND COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
                """, employeeId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        seen.add(employeeId);
        return new ChainNode(employeeId, str(row.get("name")), ApprovalChainLookup.asLong(row.get("user_id")),
                stepRole);
    }

    private boolean financeNodeAvailable(Map<String, Object> adjustment) {
        Long employeeId = ApprovalChainLookup.asLong(adjustment.get("employee_id"));
        ApprovalChainLookup.Approver finance = ApprovalChainLookup.financeManager(jdbcTemplate);
        if (finance.employeeId() == null || finance.userId() == null) {
            return false;
        }
        if (finance.employeeId().equals(employeeId)) {
            return false;
        }
        Long directId = ApprovalChainLookup.asLong(adjustment.get("direct_approver_employee_id"));
        Long deptId = ApprovalChainLookup.asLong(adjustment.get("dept_approver_employee_id"));
        return !finance.employeeId().equals(directId) && !finance.employeeId().equals(deptId);
    }

    private String initialStatusFor(Map<String, Object> adjustment) {
        if (ApprovalChainLookup.asLong(adjustment.get("direct_approver_employee_id")) != null) {
            return PENDING_DIRECT_MANAGER;
        }
        if (ApprovalChainLookup.asLong(adjustment.get("dept_approver_employee_id")) != null) {
            return PENDING_DEPT_MANAGER;
        }
        return PENDING_FINANCE;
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
        PayrollChain chain = resolveChain(employee);
        if (chain.empty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "没有可用的工资调整审批人（直属上级/部门主管/财务主管均不可用）");
        }
        String initialStatus = chain.initialStatus();
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.payroll_adjustment_no_seq')", Long.class);
        String no = "PA-" + period.replace("-", "") + "-" + String.format("%06d", seq == null ? 0 : seq);
        jdbcTemplate.update("""
                INSERT INTO fin.payroll_adjustment
                (adjustment_no, employee_id, rep_id, period_month, adjustment_type, direction, amount, reason, status,
                 direct_approver_employee_id, direct_approver_name,
                 dept_approver_employee_id, dept_approver_name,
                 created_by, created_by_user_id, updated_at)
                VALUES (?, ?, ?, ?::date, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?, now())
                """, no, employeeId, repId, period + "-01", type, direction, magnitude, reason == null ? "" : reason,
                initialStatus,
                chain.direct() == null ? null : chain.direct().employeeId(),
                chain.direct() == null ? null : chain.direct().name(),
                chain.dept() == null ? null : chain.dept().employeeId(),
                chain.dept() == null ? null : chain.dept().name(),
                actor.name(), actor.userId());
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = ?", Long.class, no);
        FinanceAudit.strict(auditLogService, "PAYROLL_CREATE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "none",
                        "adjustmentNo=" + no + ",employeeId=" + employeeId + ",repId=" + repId
                                + ",period=" + period + ",type=" + type + ",direction=" + direction
                                + ",amount=" + magnitude + ",status=" + initialStatus
                                + ",direct=" + chainName(chain.direct()) + ",dept=" + chainName(chain.dept())
                                + ",finance=" + chainName(chain.finance()), "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("adjustmentNo", no);
        result.put("status", initialStatus);
        result.put("employeeId", employeeId);
        result.put("repId", repId);
        result.put("direction", direction);
        result.put("amount", magnitude);
        result.put("signedAmount", "DEDUCTION".equals(direction) ? magnitude.negate() : magnitude);
        result.put("directApproverName", chain.direct() == null ? null : chain.direct().name());
        result.put("deptApproverName", chain.dept() == null ? null : chain.dept().name());
        result.put("financeApproverName", chain.finance() == null ? null : chain.finance().name());
        result.put("currentStepLabel", initialStepLabel(initialStatus));
        return result;
    }

    private String chainName(ChainNode node) {
        return node == null ? "SKIP" : node.employeeId() + ":" + node.name();
    }

    private String initialStepLabel(String status) {
        return switch (status) {
            case PENDING_DIRECT_MANAGER -> "直属上级审批";
            case PENDING_DEPT_MANAGER -> "部门主管审批";
            case PENDING_FINANCE -> "财务主管审批";
            default -> status;
        };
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
        Map<String, Object> employee = requireEmployee(employeeId);
        PayrollChain chain = resolveChain(employee);
        if (chain.empty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "没有可用的工资调整审批人（直属上级/部门主管/财务主管均不可用）");
        }
        String initialStatus = chain.initialStatus();
        BigDecimal magnitude = amount.abs().setScale(2, RoundingMode.HALF_UP);
        String direction = amount.signum() < 0 ? "DEDUCTION" : "INCOME";
        Long seq = jdbcTemplate.queryForObject("SELECT nextval('fin.payroll_adjustment_no_seq')", Long.class);
        String no = "PA-" + period.replace("-", "") + "-" + String.format("%06d", seq == null ? 0 : seq);
        try {
            jdbcTemplate.update("""
                    INSERT INTO fin.payroll_adjustment
                    (adjustment_no, employee_id, rep_id, period_month, adjustment_type, direction, amount, reason,
                     status, direct_approver_employee_id, direct_approver_name,
                     dept_approver_employee_id, dept_approver_name,
                     source_type, source_id, created_by, created_by_user_id, updated_at)
                    VALUES (?, ?, ?, ?::date, ?, ?, ?, ?, ?,
                            ?, ?, ?, ?, ?, ?, ?, ?, now())
                    """, no, employeeId, repId, period + "-01", type, direction, magnitude,
                    reason == null ? "" : reason, initialStatus,
                    chain.direct() == null ? null : chain.direct().employeeId(),
                    chain.direct() == null ? null : chain.direct().name(),
                    chain.dept() == null ? null : chain.dept().employeeId(),
                    chain.dept() == null ? null : chain.dept().name(),
                    sourceType, sourceId, actor.name(), actor.userId());
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "来源单已生成工资调整单，请勿重复生成");
        }
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = ?", Long.class, no);
        FinanceAudit.strict(auditLogService, "PAYROLL_CREATE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "none",
                        "source=" + sourceType + ":" + sourceId + ",adjustmentNo=" + no + ",amount=" + magnitude
                                + ",status=" + initialStatus, "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("adjustmentNo", no);
        result.put("status", initialStatus);
        result.put("existing", false);
        result.put("directApproverName", chain.direct() == null ? null : chain.direct().name());
        result.put("deptApproverName", chain.dept() == null ? null : chain.dept().name());
        result.put("financeApproverName", chain.finance() == null ? null : chain.finance().name());
        return result;
    }

    @Transactional
    public Map<String, Object> submitAdjustment(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        String targetStatus = initialStatusFor(before);
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = ?, updated_at = now()
                WHERE id = ? AND status IN ('DRAFT', 'PENDING')
                """, targetStatus, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "提交");
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_SUBMIT", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=" + targetStatus, "SUBMIT", null));
        return Map.of("id", id, "status", targetStatus);
    }

    // ------------------------------------------------------------------ 新三级审批节点

    @Transactional
    public Map<String, Object> directApproveAdjustment(long id) {
        return decideAdjustment(id, "DIRECT", true, null);
    }

    @Transactional
    public Map<String, Object> directRejectAdjustment(long id, String reason) {
        return decideAdjustment(id, "DIRECT", false, reason);
    }

    @Transactional
    public Map<String, Object> deptApproveAdjustment(long id) {
        return decideAdjustment(id, "DEPT", true, null);
    }

    @Transactional
    public Map<String, Object> deptRejectAdjustment(long id, String reason) {
        return decideAdjustment(id, "DEPT", false, reason);
    }

    private Map<String, Object> decideAdjustment(long id, String stage, boolean approve, String reason) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = str(before.get("status"));
        String expectedStatus;
        String actionLabel;
        String actionKey;
        String approvedByColumn;
        String approvedUserColumn;
        String approvedAtColumn;
        String stageLabel;
        switch (stage) {
            case "DIRECT" -> {
                expectedStatus = PENDING_DIRECT_MANAGER;
                actionLabel = "直属上级审批";
                actionKey = "PAYROLL_DIRECT";
                approvedByColumn = "direct_approved_by";
                approvedUserColumn = "direct_approved_user_id";
                approvedAtColumn = "direct_approved_at";
                stageLabel = "直属上级";
            }
            case "DEPT" -> {
                expectedStatus = PENDING_DEPT_MANAGER;
                actionLabel = "部门主管审批";
                actionKey = "PAYROLL_DEPT";
                approvedByColumn = "dept_approved_by";
                approvedUserColumn = "dept_approved_user_id";
                approvedAtColumn = "dept_approved_at";
                stageLabel = "部门主管";
            }
            default -> throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "不支持的审批节点");
        }
        if (!expectedStatus.equals(beforeStatus)) {
            throw conflict("工资调整", beforeStatus, actionLabel);
        }
        boolean admin = actor.hasRole("ADMIN");
        boolean adminFallback = false;
        Long expectedEmployeeId = ApprovalChainLookup.asLong(
                before.get("DIRECT".equals(stage) ? "direct_approver_employee_id" : "dept_approver_employee_id"));
        if (expectedEmployeeId == null) {
            if (!admin) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前节点未指定预期审批人，仅管理员可兜底处理");
            }
            adminFallback = true;
        } else {
            Long actorEmployeeId = ApprovalChainLookup.byUserId(jdbcTemplate, actor.userId()).employeeId();
            if (admin) {
                adminFallback = !expectedEmployeeId.equals(actorEmployeeId);
            } else if (actorEmployeeId == null || !expectedEmployeeId.equals(actorEmployeeId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前审批节点指定审批人不是您");
            }
        }

        if (!approve) {
            String safeReason = reason == null ? "" : reason;
            if (safeReason.length() > 300) safeReason = safeReason.substring(0, 300);
            int rows = jdbcTemplate.update("""
                    UPDATE fin.payroll_adjustment
                    SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                        reject_reason = ?, updated_at = now()
                    WHERE id = ? AND status = ?
                    """, actor.name(), actor.userId(), safeReason, id, expectedStatus);
            if (rows == 0) {
                throw conflict("工资调整", beforeStatus, actionLabel + "驳回");
            }
            FinanceAudit.strict(auditLogService, actionKey + "_REJECT", "fin.payroll_adjustment", id,
                    FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED",
                            "REJECTED", safeReason + (adminFallback ? "；管理员兜底" : "")));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            result.put("status", REJECTED);
            result.put("stage", stage);
            result.put("rejectedBy", actor.name());
            result.put("rejectReason", safeReason);
            result.put("adminFallback", adminFallback);
            return result;
        }

        String afterStatus;
        if ("DIRECT".equals(stage)) {
            if (ApprovalChainLookup.asLong(before.get("dept_approver_employee_id")) != null) {
                afterStatus = PENDING_DEPT_MANAGER;
            } else if (financeNodeAvailable(before)) {
                afterStatus = PENDING_FINANCE;
            } else {
                afterStatus = APPROVED;
            }
        } else {
            afterStatus = financeNodeAvailable(before) ? PENDING_FINANCE : APPROVED;
        }
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = ?, %s = ?, %s = ?, %s = now(), updated_at = now()
                WHERE id = ? AND status = ?
                """.formatted(approvedByColumn, approvedUserColumn, approvedAtColumn),
                afterStatus, actor.name(), actor.userId(), id, expectedStatus);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, actionLabel + "通过");
        }
        FinanceAudit.strict(auditLogService, actionKey + "_APPROVE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=" + afterStatus,
                        "APPROVED", adminFallback ? "管理员兜底" : null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", afterStatus);
        result.put("stage", stage);
        result.put("approvedBy", actor.name());
        result.put("stageLabel", stageLabel + "审批");
        result.put("adminFallback", adminFallback);
        if ("DIRECT".equals(stage)) {
            result.put("directApprovedBy", actor.name());
        } else {
            result.put("deptApprovedBy", actor.name());
        }
        return result;
    }

    @Transactional
    public Map<String, Object> financeApproveAdjustment(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        if (!actor.hasRole("FINANCE", "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务/ADMIN 可审批工资调整财务节点");
        }
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        if (!PENDING_FINANCE.equals(beforeStatus)) {
            throw conflict("工资调整", beforeStatus, "财务审批");
        }
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'APPROVED', finance_approved_by = ?, finance_approved_user_id = ?,
                    finance_approved_at = now(), updated_at = now()
                WHERE id = ? AND status = 'PENDING_FINANCE'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "财务审批");
        }
        boolean adminFallback = actor.hasRole("ADMIN");
        FinanceAudit.strict(auditLogService, "PAYROLL_FINANCE_APPROVE", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=APPROVED",
                        "APPROVED", adminFallback ? "管理员兜底" : null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", APPROVED);
        result.put("financeApprovedBy", actor.name());
        result.put("approvedBy", actor.name());
        result.put("adminFallback", adminFallback);
        return result;
    }

    /** 兼容旧单据：PENDING_MANAGEMENT 仍可由管理层通过，新单不会再进入该状态。 */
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
            throw conflict("工资调整", beforeStatus, "管理层审批（仅兼容历史单据）");
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_MANAGEMENT_APPROVE", "fin.payroll_adjustment", id,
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
        if (!actor.hasRole("FINANCE", "ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务/ADMIN 可驳回工资调整财务节点");
        }
        Map<String, Object> before = requireAdjustment(id);
        String beforeStatus = String.valueOf(before.get("status"));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'REJECTED', rejected_by = ?, rejected_by_user_id = ?, rejected_at = now(),
                    reject_reason = ?, updated_at = now()
                WHERE id = ? AND status = 'PENDING_FINANCE'
                """, actor.name(), actor.userId(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "财务驳回");
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_FINANCE_REJECT", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=REJECTED", "REJECTED", reason));
        return Map.of("id", id, "status", REJECTED);
    }

    /** 兼容旧单据：PENDING_MANAGEMENT 管理层驳回，新单不会再进入该状态。 */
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
            throw conflict("工资调整", beforeStatus, "管理层驳回（仅兼容历史单据）");
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_MANAGEMENT_REJECT", "fin.payroll_adjustment", id,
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
                WHERE id = ? AND status IN ('DRAFT', 'PENDING', 'PENDING_DIRECT_MANAGER', 'PENDING_DEPT_MANAGER',
                                            'PENDING_FINANCE', 'PENDING_MANAGEMENT', 'APPROVED')
                """, actor.name(), reason == null ? "" : reason, id);
        if (rows == 0) {
            throw conflict("工资调整", beforeStatus, "取消");
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_CANCEL", "fin.payroll_adjustment", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=CANCELLED", "CANCELLED", reason));
        return Map.of("id", id, "status", CANCELLED);
    }

    // ------------------------------------------------------------------ 支付批次

    @Transactional
    public Map<String, Object> createBatch(String month, List<PayrollReview.Line> preview) {
        if (month == null || month.isBlank()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请选择工资期间");
        // A read-only demo fallback must never choose a payment period.
        String m = PeriodSupport.requireMonth(month);
        Map<String, Object> schedule = paymentSchedule(m);
        CurrentActor.Actor actor = CurrentActor.current();
        // 期间级事务锁，串行化同月批次创建
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtext(?))",
                (ResultSetExtractor<Object>) rs -> null, "payroll_batch:" + m);
        List<Map<String, Object>> active = jdbcTemplate.queryForList("""
                SELECT id, batch_no, status FROM fin.payroll_batch
                WHERE to_char(period_month, 'YYYY-MM') = ?
                  AND status IN ('DRAFT', 'PENDING_FINANCE', 'APPROVED', 'DISPATCHED')
                ORDER BY id DESC LIMIT 1
                """, m);
        if (!active.isEmpty()) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("created", false);
            result.put("reason", "当月存在尚未完成支付的批次，请先提交/审批/取消该批次");
            result.put("batchId", active.get(0).get("id"));
            result.put("batchNo", active.get(0).get("batch_no"));
            result.put("status", active.get(0).get("status"));
            result.put("companyWide", true);
            result.put("month", m);
            result.put("schedule", schedule);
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
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("created", false);
            result.put("reason", "没有可支付的已审批工资调整");
            result.put("companyWide", true);
            result.put("month", m);
            result.put("schedule", schedule);
            return result;
        }
        PayrollReview.compare(preview, items);
        BigDecimal total = items.stream()
                .map(x -> dec(x.get("amount")))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        if (total.signum() <= 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "实付合计须大于零，请核对补发与扣款");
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
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_CREATE", "fin.payroll_batch", batchId,
                FinanceAudit.stageDetail(actor, "none",
                        "batchNo=" + batchNo + ",month=" + m + ",total=" + total + ",lineCount=" + items.size()
                                + ",status=DRAFT,companyWide=true", "CREATE", null));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", true);
        result.put("batchId", batchId);
        result.put("batchNo", batchNo);
        result.put("total", total);
        result.put("lineCount", items.size());
        result.put("status", "DRAFT");
        result.put("companyWide", true);
        result.put("month", m);
        result.put("schedule", schedule);
        return result;
    }

    public List<Map<String, Object>> batches() {
        var overview = jdbcTemplate.queryForList("""
                SELECT b.*, COUNT(l.id) AS actual_lines
                FROM fin.payroll_batch b
                LEFT JOIN fin.payroll_batch_line l ON l.batch_id = b.id
                GROUP BY b.id ORDER BY b.id DESC
                """);
        overview.forEach(batch -> batch.remove("released_lines"));
        return overview;
    }

    public Map<String, Object> batchDetail(long id) {
        Map<String, Object> batch = requireBatch(id);
        List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                SELECT l.*, e.name AS employee_name, e.employee_no, a.adjustment_no, r.name AS region_name, d.name AS department_name
                FROM (
                    SELECT * FROM fin.payroll_batch_line WHERE batch_id = ?
                    UNION ALL
                    SELECT snapshot.* FROM fin.payroll_batch b
                    CROSS JOIN LATERAL jsonb_populate_recordset(NULL::fin.payroll_batch_line, b.released_lines) snapshot
                    WHERE b.id = ? AND b.released_lines IS NOT NULL
                ) l
                LEFT JOIN fin.payroll_adjustment a ON a.id = l.source_id AND l.source_type = 'ADJUSTMENT'
                LEFT JOIN org.employee e ON e.id = l.employee_id
                LEFT JOIN org.region r ON r.id = l.region_id
                LEFT JOIN public.md_department d ON d.id = l.department_id
                ORDER BY r.name, d.name, e.name
                """, id, id);
        Map<String, Object> result = new LinkedHashMap<>(batch);
        result.put("archived", result.remove("released_lines") != null);
        result.put("lines", lines);
        result.put("companyWide", true);
        result.put("schedule", paymentSchedule(PayrollReview.period(batch.get("period_month"))));
        return result;
    }

    @Transactional
    public Map<String, Object> submitBatch(long id, List<PayrollReview.Line> preview) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = lockBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        PayrollReview.compare(preview, verifiedLines(id, before));
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'PENDING_FINANCE', submitted_by = ?, submitted_by_user_id = ?,
                    submitted_at = now(), updated_at = now()
                WHERE id = ? AND status = 'DRAFT'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "提交");
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_SUBMIT", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=PENDING_FINANCE", "SUBMIT", null));
        return Map.of("id", id, "status", PENDING_FINANCE);
    }

    @Transactional
    public Map<String, Object> financeApproveBatch(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = lockBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        verifiedLines(id, before);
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
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_FINANCE_APPROVE", "fin.payroll_batch", id,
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
        int released = releaseLines(id);
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_REJECT", "fin.payroll_batch", id,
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
        int released = releaseLines(id);
        if (APPROVED.equals(beforeStatus)) {
            finExpenseService.reverseExpense("PAYROLL_BATCH_SALARY", id);
            finExpenseService.reverseExpense("PAYROLL_BATCH_BONUS", id);
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_CANCEL", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=CANCELLED, releasedLines=" + released, "CANCELLED", reason));
        return Map.of("id", id, "status", CANCELLED, "releasedLines", released);
    }

    @Transactional
    public Map<String, Object> dispatchBatch(long id) {
        CurrentActor.Actor actor = CurrentActor.current();
        Map<String, Object> before = lockBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        verifiedLines(id, before);
        int rows = jdbcTemplate.update("""
                UPDATE fin.payroll_batch
                SET status = 'DISPATCHED', dispatched_at = now(), dispatched_by = ?,
                    dispatched_by_user_id = ?, updated_at = now()
                WHERE id = ? AND status = 'APPROVED'
                """, actor.name(), actor.userId(), id);
        if (rows == 0) throw conflict("工资支付批次", beforeStatus, "投送");
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_DISPATCH", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=DISPATCHED", "DISPATCH", null));
        return Map.of("id", id, "status", "DISPATCHED");
    }

    @Transactional
    public Map<String, Object> markBatchPaid(long id, String receiptNo, BigDecimal amount) {
        CurrentActor.Actor actor = CurrentActor.current();
        String reference = PayrollReview.receipt(receiptNo);
        Map<String, Object> before = lockBatch(id);
        String beforeStatus = String.valueOf(before.get("status"));
        if (amount == null || amount.signum() <= 0 || amount.compareTo(dec(before.get("total_amount"))) != 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "回执金额与工资批次不符，请核对后再登记");
        }
        if ("PAID".equals(beforeStatus) && reference.equalsIgnoreCase(str(before.get("receipt_reference")))) {
            return Map.of("id", id, "status", "PAID", "replayed", true);
        }
        if (!"DISPATCHED".equals(beforeStatus)) throw conflict("工资支付批次", beforeStatus, "回执登记");
        verifiedLines(id, before);
        try {
            int rows = jdbcTemplate.update("""
                    UPDATE fin.payroll_batch
                    SET status = 'PAID', paid_at = now(), paid_by = ?, updated_at = now(),
                        receipt_reference = ?, receipt_amount = ?, receipt_user_id = ?
                    WHERE id = ? AND status = 'DISPATCHED'
                    """, actor.name(), reference, amount, actor.userId(), id);
            if (rows == 0) throw conflict("工资支付批次", beforeStatus, "回执登记");
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "回执编号已登记在其他工资批次，请核对");
        }
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_PAID", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus, "status=PAID", "PAID", "已核对回执及金额"));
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
        int released = releaseLines(id);
        finExpenseService.reverseExpense("PAYROLL_BATCH_SALARY", id);
        finExpenseService.reverseExpense("PAYROLL_BATCH_BONUS", id);
        FinanceAudit.strict(auditLogService, "PAYROLL_BATCH_FAIL", "fin.payroll_batch", id,
                FinanceAudit.stageDetail(actor, "status=" + beforeStatus,
                        "status=FAILED, releasedLines=" + released, "FAILED", reason));
        return Map.of("id", id, "status", "FAILED", "releasedLines", released);
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> requireEmployee(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, employee_no, user_id, status, manager_id, department_id
                FROM org.employee WHERE id = ?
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

    private List<Map<String, Object>> verifiedLines(long id, Map<String, Object> batch) {
        var lines = jdbcTemplate.queryForList("""
                SELECT l.source_id AS adjustment_id, l.employee_id, l.payee AS employee_name, l.amount,
                       (l.source_type = 'ADJUSTMENT' AND a.status = 'APPROVED'
                        AND a.employee_id = l.employee_id AND a.period_month = b.period_month
                        AND e.name = l.payee AND e.department_id IS NOT DISTINCT FROM l.department_id
                        AND e.region_id IS NOT DISTINCT FROM l.region_id
                        AND l.amount = CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END
                        AND coalesce(a.source_type, '') NOT ILIKE 'DEMO%'
                        AND a.adjustment_no NOT ILIKE 'PA-DEMO-%'
                        AND coalesce(a.created_by, '') <> '演示数据'
                        AND NOT EXISTS (SELECT 1 FROM fin.payment_plan_line old WHERE old.payroll_adjustment_id = a.id)
                       ) AS valid
                FROM fin.payroll_batch_line l
                JOIN fin.payroll_batch b ON b.id = l.batch_id
                LEFT JOIN fin.payroll_adjustment a ON a.id = l.source_id
                LEFT JOIN org.employee e ON e.id = l.employee_id
                WHERE l.batch_id = ? ORDER BY l.id FOR UPDATE OF l
                """, id);
        BigDecimal total = lines.stream().map(row -> dec(row.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (lines.isEmpty() || lines.size() != ((Number) batch.get("line_count")).intValue()
                || total.signum() <= 0 || total.compareTo(dec(batch.get("total_amount"))) != 0
                || lines.stream().anyMatch(row -> !Boolean.TRUE.equals(row.get("valid")))) {
            throw PayrollReview.changed();
        }
        return lines;
    }

    // 保留原始明细快照，再释放可再次组批的来源占用。失败会与状态更新一起回滚。
    private int releaseLines(long id) {
        jdbcTemplate.update("""
                UPDATE fin.payroll_batch b SET released_lines = (
                    SELECT jsonb_agg(to_jsonb(l) ORDER BY l.id) FROM fin.payroll_batch_line l WHERE l.batch_id = b.id
                ) WHERE b.id = ?
                """, id);
        return jdbcTemplate.update("DELETE FROM fin.payroll_batch_line WHERE batch_id = ?", id);
    }

    private Map<String, Object> lockBatch(long id) {
        try {
            return jdbcTemplate.queryForMap("SELECT * FROM fin.payroll_batch WHERE id = ? FOR UPDATE", id);
        } catch (EmptyResultDataAccessException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工资支付批次不存在");
        }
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
