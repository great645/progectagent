package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全量审批中心：把通用审批、工资、评级、年终奖、预算、OA 申请统一成一张事件流。
 */
@Service
@RequiredArgsConstructor
public class ApprovalCenterService {

    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> all() {
        return allForRole("ADMIN");
    }

    /**
     * 审批中心按角色裁剪：财务看财务/绩效，HR/部门主管看 OA，销售主管只看绩效评级；
     * 管理层/管理员看全量。细粒度“本人/本部门”范围由后续数据范围改造继续收紧。
     */
    public List<Map<String, Object>> allForRole(String role) {
        List<Map<String, Object>> rows = new ArrayList<>();

        jdbcTemplate.queryForList("""
                SELECT b.id, b.approval_no, b.type, b.title, b.applicant, b.amount, b.status,
                       b.current_step, b.total_steps, b.submitted_at,
                       (SELECT COALESCE(s.approver, s.step_role) FROM public.biz_approval_step s
                        WHERE s.approval_id = b.id AND s.step_no = b.current_step LIMIT 1) AS approver,
                       (SELECT MAX(s.decided_at) FROM public.biz_approval_step s WHERE s.approval_id = b.id) AS approved_at,
                       (SELECT s.comment FROM public.biz_approval_step s
                        WHERE s.approval_id = b.id ORDER BY s.step_no DESC LIMIT 1) AS info
                FROM public.biz_approval b
                WHERE COALESCE(b.biz_type, '') NOT IN ('OA', 'OA_REQUEST')
                  AND UPPER(COALESCE(b.type, '')) NOT IN ('OA', 'OA_REQUEST')
                """).forEach(r -> rows.add(row("GENERIC", "BUSINESS", String.valueOf(r.get("type")), r, "申请人", "审批单")));

        jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.reason, a.amount, a.status, a.created_at AS submitted_at,
                       e.name AS applicant,
                       COALESCE(a.management_approved_by, a.finance_approved_by) AS approver,
                       COALESCE(a.management_approved_at, a.finance_approved_at) AS approved_at
                FROM fin.payroll_adjustment a LEFT JOIN org.employee e ON e.id = a.employee_id
                WHERE a.approval_id IS NULL
                """).forEach(r -> rows.add(row("PAYROLL", "FINANCE", "工资调整", r, "申请人", "工资调整")));

        jdbcTemplate.queryForList("""
                SELECT r.id, r.period_month, r.old_grade, r.new_grade, r.reason, r.status,
                       r.created_at AS submitted_at, u.display_name AS applicant,
                       COALESCE(r.finance_approved_by, r.dept_approved_by) AS approver,
                       COALESCE(r.finance_approved_at, r.dept_approved_at) AS approved_at
                FROM perf.rating_adjustment r LEFT JOIN public.sys_user u ON u.id = r.rep_id
                """).forEach(r -> rows.add(row("RATING", "PERFORMANCE", "绩效评级调整", r, "申请人", "评级调整")));

        jdbcTemplate.queryForList("""
                SELECT a.id, a.year, a.annual_grade, a.amount, a.status, a.created_at AS submitted_at,
                       u.display_name AS applicant,
                       COALESCE(a.management_approved_by, a.finance_approved_by, a.dept_approved_by) AS approver,
                       COALESCE(a.management_approved_at, a.finance_approved_at, a.dept_approved_at) AS approved_at
                FROM perf.annual_bonus a LEFT JOIN public.sys_user u ON u.id = a.rep_id
                """).forEach(r -> rows.add(row("ANNUAL_BONUS", "FINANCE", "年终奖", r, "申请人", "年终奖")));

        jdbcTemplate.queryForList("""
                SELECT p.id, p.budget_year, p.proposed_budget, p.status, p.created_at AS submitted_at,
                       p.created_by AS applicant,
                       COALESCE(p.shareholder_ceo_approved_by, p.management_approved_by, p.finance_approved_by) AS approver,
                       COALESCE(p.shareholder_ceo_approved_at, p.management_approved_at, p.finance_approved_at) AS approved_at
                FROM fin.budget_proposal p
                """).forEach(r -> rows.add(row("BUDGET", "FINANCE", "年度预算", r, "申请人", "年度预算")));

        jdbcTemplate.queryForList("""
                SELECT r.id, r.request_no, r.request_type, r.title, r.content, r.applicant_name AS applicant,
                       r.status, r.current_step, r.total_steps, r.submitted_at, r.finished_at AS approved_at,
                       r.writeback_type, r.writeback_ref_id, r.writeback_status, r.writeback_detail, r.writeback_at,
                       (SELECT COALESCE(s.approver, s.step_role) FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step LIMIT 1) AS approver
                FROM oa.request r
                """).forEach(r -> rows.add(row("OA", "OA", oaType(String.valueOf(r.get("request_type"))), r, "申请人", "OA申请")));

        rows.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.getOrDefault("submittedAt", ""))).reversed());
        String normalizedRole = role == null ? "" : role.trim().toUpperCase();
        if ("ADMIN".equals(normalizedRole) || "MANAGEMENT".equals(normalizedRole)) return rows;
        if ("FINANCE".equals(normalizedRole)) {
            return rows.stream().filter(r -> "FINANCE".equals(r.get("category"))
                    || "PERFORMANCE".equals(r.get("category"))).toList();
        }
        if ("SALES_MANAGER".equals(normalizedRole)) {
            return rows.stream().filter(r -> "PERFORMANCE".equals(r.get("category"))).toList();
        }
        if ("HR".equals(normalizedRole) || "DEPT_MANAGER".equals(normalizedRole)) {
            return rows.stream().filter(r -> "OA".equals(r.get("category"))).toList();
        }
        return List.of();
    }

    private Map<String, Object> row(String source, String category, String type, Map<String, Object> r,
                                    String applicantLabel, String titleLabel) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", source);
        m.put("sourceId", r.get("id"));
        m.put("category", category);
        m.put("type", type);
        m.put("typeLabel", typeLabel(type));
        m.put("approvalNo", r.get("approval_no") != null ? r.get("approval_no")
                : r.get("adjustment_no") != null ? r.get("adjustment_no")
                : r.get("request_no") != null ? r.get("request_no")
                : source + "-" + r.get("id"));
        m.put("title", r.get("title") != null ? r.get("title") : titleLabel);
        m.put("applicant", r.get("applicant") != null ? r.get("applicant") : applicantLabel);
        String approver = normalizeApprover(r.get("approver"));
        if (approver.isBlank()) approver = fallbackApprover(source, String.valueOf(r.get("status")));
        m.put("approver", approver);
        m.put("status", r.get("status"));
        m.put("statusLabel", statusLabel(String.valueOf(r.get("status"))));
        m.put("amount", r.get("amount") != null ? r.get("amount")
                : r.get("proposed_budget") != null ? r.get("proposed_budget") : null);
        m.put("currentStep", r.get("current_step"));
        m.put("totalSteps", r.get("total_steps"));
        m.put("submittedAt", r.get("submitted_at"));
        m.put("approvedAt", r.get("approved_at"));
        m.put("info", r.get("info") != null ? r.get("info")
                : r.get("content") != null ? r.get("content")
                : r.get("reason") != null ? r.get("reason") : "");
        m.put("writebackType", r.get("writeback_type"));
        m.put("writebackRefId", r.get("writeback_ref_id"));
        m.put("writebackStatus", r.get("writeback_status"));
        m.put("writebackDetail", r.get("writeback_detail"));
        m.put("writebackAt", r.get("writeback_at"));
        return m;
    }

    private String statusLabel(String status) {
        if (status == null) return "未知";
        return switch (status) {
            case "PENDING", "PENDING_FINANCE", "PENDING_MANAGEMENT", "PENDING_DEPT",
                 "PENDING_SHAREHOLDER_CEO" -> "审批中";
            case "APPROVED", "DISPATCHED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "CANCELLED" -> "已取消";
            case "PAID" -> "已发放";
            case "FAILED" -> "发放失败";
            case "DRAFT" -> "草稿";
            default -> status;
        };
    }

    private String typeLabel(String type) {
        if (type == null) return "审批";
        return switch (type) {
            case "CREDIT_LIMIT" -> "信用额度";
            case "PRICE_DISCOUNT" -> "价格折扣";
            case "PURCHASE_ORDER" -> "采购订单";
            case "EXPENSE" -> "费用审批";
            case "PAYROLL_ADJ" -> "工资调整";
            default -> type;
        };
    }

    private String oaType(String type) {
        return switch (type) {
            case "LEAVE" -> "请假";
            case "PERMISSION" -> "权限申请";
            case "PROMOTION" -> "晋升申请";
            case "SALARY_ADJUST" -> "调薪申请";
            case "OTHER" -> "其他申请";
            default -> "OA申请";
        };
    }

    private String normalizeApprover(Object value) {
        if (value == null) return "";
        return switch (String.valueOf(value).trim().toUpperCase()) {
            case "FINANCE" -> "财务主管";
            case "MANAGEMENT" -> "管理层";
            case "DEPT" -> "部门主管";
            case "SHAREHOLDER_CEO" -> "股东会+CEO";
            default -> String.valueOf(value);
        };
    }

    private String fallbackApprover(String source, String status) {
        if (status == null) return "待分配";
        if (status.contains("FINANCE")) return "财务主管";
        if (status.contains("MANAGEMENT")) return "管理层";
        if (status.contains("DEPT")) return "部门主管";
        if (status.contains("SHAREHOLDER")) return "股东会+CEO";
        return switch (source) {
            case "PAYROLL", "BUDGET", "ANNUAL_BONUS" -> "财务主管/管理层";
            case "RATING" -> "部门主管/财务主管";
            case "OA" -> "部门主管";
            default -> "待分配";
        };
    }
}
