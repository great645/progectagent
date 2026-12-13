package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import com.jiangwei.platform.audit.AuditLogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工资调整与工资支付工作流：
 * 调整：财务主管 → 管理层；
 * 支付：待支付确认表 → 财务主管审批 → 财会统一发放。
 */
@Service
@RequiredArgsConstructor
public class PayrollWorkflowService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public Map<String, Object> overview(String month) {
        String m = month == null || month.isBlank() ? "2026-11" : month;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("month", m);
        result.put("adjustments", adjustments());
        result.put("candidates", candidates(m));
        result.put("batches", batches());
        result.put("summary", Map.of(
                "adjustmentPending", jdbcTemplate.queryForObject("""
                        SELECT COUNT(*) FROM fin.payroll_adjustment
                        WHERE status IN ('DRAFT','PENDING','PENDING_FINANCE','PENDING_MANAGEMENT')
                        """, Long.class),
                "approvedUnpaid", candidates(m).stream()
                        .mapToDouble(x -> new BigDecimal(String.valueOf(x.get("amount"))).doubleValue()).sum(),
                "candidateCount", candidates(m).size()
        ));
        return result;
    }

    public List<Map<String, Object>> adjustments() {
        return jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month,
                       a.adjustment_type, a.amount, a.reason, a.status,
                       a.finance_approved_by, a.finance_approved_at,
                       a.management_approved_by, a.management_approved_at,
                       e.name AS employee_name, e.employee_no,
                       r.name AS region_name, d.name AS department_name
                FROM fin.payroll_adjustment a
                LEFT JOIN org.employee e ON e.id = a.employee_id
                LEFT JOIN org.region r ON r.id = e.region_id
                LEFT JOIN public.md_department d ON d.id = e.department_id
                ORDER BY a.id DESC
                """);
    }

    public List<Map<String, Object>> candidates(String month) {
        return jdbcTemplate.queryForList("""
                SELECT a.id AS adjustment_id, a.adjustment_no, a.employee_id, a.rep_id, a.period_month,
                       a.adjustment_type, a.amount, a.reason,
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
                ORDER BY r.name, d.name, e.name
                """, month);
    }

    @Transactional
    public Map<String, Object> createAdjustment(Map<String, Object> body) {
        String period = String.valueOf(body.getOrDefault("periodMonth", "2026-11"));
        String no = "PA-" + period.replace("-", "") + "-" + System.currentTimeMillis() % 10000;
        jdbcTemplate.update("""
                INSERT INTO fin.payroll_adjustment
                (adjustment_no, employee_id, rep_id, period_month, adjustment_type, amount, reason, status)
                VALUES (?, ?, ?, ?::date, ?, ?, ?, 'PENDING_FINANCE')
                """, no, num(body.get("employeeId")), num(body.get("repId")), period + "-01",
                body.getOrDefault("adjustmentType", "BONUS"), num(body.get("amount")),
                body.getOrDefault("reason", ""));
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = ?", Long.class, no);
        auditLogService.log("PAYROLL_CREATE", "fin.payroll_adjustment", id, "创建工资调整单 " + no);
        return Map.of("id", id, "adjustmentNo", no, "status", "PENDING_FINANCE");
    }

    @Transactional
    public Map<String, Object> financeApproveAdjustment(long id) {
        jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'PENDING_MANAGEMENT', finance_approved_by = 'finance', finance_approved_at = now()
                WHERE id = ? AND status IN ('DRAFT','PENDING','PENDING_FINANCE')
                """, id);
        auditLogService.log("PAYROLL_FINANCE_APPROVE", "fin.payroll_adjustment", id, "财务主管审批工资调整");
        return Map.of("id", id, "status", "PENDING_MANAGEMENT");
    }

    @Transactional
    public Map<String, Object> managementApproveAdjustment(long id) {
        jdbcTemplate.update("""
                UPDATE fin.payroll_adjustment
                SET status = 'APPROVED', management_approved_by = 'management', management_approved_at = now()
                WHERE id = ? AND status = 'PENDING_MANAGEMENT'
                """, id);
        auditLogService.log("PAYROLL_MANAGEMENT_APPROVE", "fin.payroll_adjustment", id, "管理层批准工资调整");
        return Map.of("id", id, "status", "APPROVED");
    }

    @Transactional
    public Map<String, Object> createBatch(String month) {
        List<Map<String, Object>> items = candidates(month);
        if (items.isEmpty()) {
            return Map.of("created", false, "reason", "没有可支付的已审批工资调整");
        }
        String batchNo = "PAYB-" + month.replace("-", "") + "-" + (System.currentTimeMillis() % 10000);
        BigDecimal total = items.stream()
                .map(x -> new BigDecimal(String.valueOf(x.get("amount"))))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        jdbcTemplate.update("""
                INSERT INTO fin.payroll_batch (batch_no, period_month, total_amount, line_count, status)
                VALUES (?, ?::date, ?, ?, 'DRAFT')
                """, batchNo, month + "-01", total, items.size());
        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM fin.payroll_batch WHERE batch_no = ?", Long.class, batchNo);
        for (Map<String, Object> item : items) {
            jdbcTemplate.update("""
                    INSERT INTO fin.payroll_batch_line
                    (batch_id, employee_id, rep_id, region_id, department_id, amount, payee, source_type, source_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'ADJUSTMENT', ?)
                    """, batchId, item.get("employee_id"), item.get("rep_id"), item.get("region_id"),
                    item.get("department_id"), item.get("amount"), item.get("employee_name"),
                    item.get("adjustment_id"));
        }
        auditLogService.log("PAYROLL_BATCH_CREATE", "fin.payroll_batch", batchId,
                "创建工资支付批次 " + batchNo + "，金额 " + total);
        return Map.of("created", true, "batchId", batchId, "batchNo", batchNo,
                "total", total, "lineCount", items.size(), "status", "DRAFT");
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
        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT * FROM fin.payroll_batch WHERE id = ?", id);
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

    public Map<String, Object> submitBatch(long id) {
        jdbcTemplate.update("""
                UPDATE fin.payroll_batch SET status = 'PENDING_FINANCE', submitted_at = now()
                WHERE id = ? AND status = 'DRAFT'
                """, id);
        auditLogService.log("PAYROLL_BATCH_SUBMIT", "fin.payroll_batch", id, "提交工资支付批次");
        return Map.of("id", id, "status", "PENDING_FINANCE");
    }

    public Map<String, Object> financeApproveBatch(long id) {
        jdbcTemplate.update("""
                UPDATE fin.payroll_batch SET status = 'APPROVED', finance_approved_by = 'finance',
                       finance_approved_at = now()
                WHERE id = ? AND status = 'PENDING_FINANCE'
                """, id);
        auditLogService.log("PAYROLL_BATCH_FINANCE_APPROVE", "fin.payroll_batch", id, "财务主管批准工资支付批次");
        return Map.of("id", id, "status", "APPROVED");
    }

    public Map<String, Object> dispatchBatch(long id) {
        jdbcTemplate.update("""
                UPDATE fin.payroll_batch SET status = 'DISPATCHED', dispatched_at = now()
                WHERE id = ? AND status = 'APPROVED'
                """, id);
        auditLogService.log("PAYROLL_BATCH_DISPATCH", "fin.payroll_batch", id, "投送财会统一发放工资");
        return Map.of("id", id, "status", "DISPATCHED");
    }

    private Long num(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : Long.valueOf(String.valueOf(o));
    }
}
