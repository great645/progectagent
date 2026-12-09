package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一审批 P0：复用 V7 biz_approval，先打通工资调整审批；
 * 后续预算/信用/FEFO 特批继续接同一入口。
 */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final JdbcTemplate jdbcTemplate;
    private final FinanceService financeService;

    public List<Map<String, Object>> pending() {
        return jdbcTemplate.queryForList("""
                SELECT b.id, b.approval_no, b.type, b.title, b.applicant, b.department_code,
                       b.amount, b.status, b.priority, b.submitted_at, b.biz_type, b.biz_id,
                       b.current_step, b.total_steps
                FROM public.biz_approval b
                WHERE b.status = 'PENDING'
                ORDER BY b.priority DESC, b.submitted_at
                """);
    }

    @Transactional
    public Map<String, Object> act(long id, String decision, String comment) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM public.biz_approval WHERE id = ?", id);
        String status = "REJECTED".equalsIgnoreCase(decision) ? "REJECTED" : "APPROVED";
        jdbcTemplate.update("""
                UPDATE public.biz_approval SET status = ? WHERE id = ?
                """, status, id);
        jdbcTemplate.update("""
                UPDATE public.biz_approval_step SET status = ?, comment = ?, decided_at = now()
                WHERE approval_id = ?
                """, status, comment, id);
        Object bizId = row.get("biz_id");
        if ("APPROVED".equals(status) && "PAYROLL_ADJ".equals(String.valueOf(row.get("biz_type")))
                && bizId != null) {
            financeService.approvePayroll(((Number) bizId).longValue());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("approvalNo", row.get("approval_no"));
        result.put("status", status);
        return result;
    }
}
