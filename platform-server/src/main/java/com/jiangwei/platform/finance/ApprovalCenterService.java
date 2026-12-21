package com.jiangwei.platform.finance;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 全量审批中心：把通用审批、工资、评级、年终奖、预算、OA、手工费用、工资支付批次统一成一张事件流。
 *
 * 统一契约：每行保留原有字段，并补充
 * - steps：审批链（stepNo/roleLabel/approverName/status/statusLabel/decidedAt/comment/current/expected/canAct）；
 * - currentApproverName / currentStepLabel / statusLabel；
 * - canApprove：当前登录用户是否能处理当前节点（ADMIN 兜底 true；按预期审批人 userId/角色判断）。
 * 可按角色裁剪，但当前用户可处理的待办始终对其可见；支持 view/source/status 过滤。
 */
@Service
@RequiredArgsConstructor
public class ApprovalCenterService {

    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> all() {
        return allForRole("ADMIN");
    }

    public List<Map<String, Object>> allForRole(String role) {
        return allForRole(role, null, null, null, null);
    }

    public List<Map<String, Object>> allForRole(String role, Long actorUserId,
                                                String view, String source, String status) {
        String normalizedRole = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        Long actorEmployeeId = ApprovalChainLookup.byUserId(jdbcTemplate, actorUserId).employeeId();
        Map<String, Object> cache = new HashMap<>();
        Map<Long, List<Map<String, Object>>> bizSteps = loadSteps("public.biz_approval_step", "approval_id");
        Map<Long, List<Map<String, Object>>> oaSteps = loadSteps("oa.request_step", "request_id");

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(genericEvents(normalizedRole, actorUserId, actorEmployeeId, bizSteps));
        rows.addAll(payrollEvents(normalizedRole, actorUserId, actorEmployeeId, cache));
        rows.addAll(ratingEvents(normalizedRole, actorUserId, actorEmployeeId, cache));
        rows.addAll(annualBonusEvents(normalizedRole, actorEmployeeId, cache));
        rows.addAll(budgetEvents(normalizedRole, actorEmployeeId, cache));
        rows.addAll(oaEvents(normalizedRole, actorUserId, actorEmployeeId, oaSteps));
        rows.addAll(expenseEvents(normalizedRole, actorEmployeeId, cache));
        rows.addAll(payrollBatchEvents(normalizedRole, actorEmployeeId, cache));

        rows.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.getOrDefault("submittedAt", "")))
                .reversed());
        List<Map<String, Object>> visible = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            boolean allowed = roleCategoryAllowed(normalizedRole, row);
            if (!allowed && actorUserId != null && Boolean.TRUE.equals(row.get("canApprove"))) {
                allowed = true;
            }
            if (allowed) {
                visible.add(row);
            }
        }
        return applyFilters(visible, view, source, status);
    }

    private List<Map<String, Object>> applyFilters(List<Map<String, Object>> rows, String view,
                                                   String source, String status) {
        String viewNorm = view == null ? "" : view.trim().toLowerCase(Locale.ROOT);
        String sourceNorm = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        String statusNorm = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String category = String.valueOf(row.get("category"));
            String rowSource = String.valueOf(row.get("source"));
            String rowStatus = String.valueOf(row.get("status"));
            if (!viewNorm.isBlank() && !"all".equals(viewNorm)) {
                boolean match = switch (viewNorm) {
                    case "finance" -> "FINANCE".equals(category);
                    case "performance" -> "PERFORMANCE".equals(category);
                    case "oa" -> "OA".equals(category);
                    default -> true;
                };
                if (!match) continue;
            }
            if (!sourceNorm.isBlank() && !sourceNorm.equalsIgnoreCase(rowSource)) continue;
            if (!statusNorm.isBlank()) {
                if ("PENDING".equals(statusNorm)) {
                    if (!rowStatus.startsWith("PENDING")) continue;
                } else if (!statusNorm.equalsIgnoreCase(rowStatus)) {
                    continue;
                }
            }
            result.add(row);
        }
        return result;
    }

    private boolean roleCategoryAllowed(String role, Map<String, Object> row) {
        if ("ADMIN".equals(role) || "MANAGEMENT".equals(role)) return true;
        String category = String.valueOf(row.get("category"));
        return switch (role) {
            case "FINANCE" -> "FINANCE".equals(category) || "PERFORMANCE".equals(category);
            case "SALES_MANAGER", "SALES_DIRECTOR" -> "PERFORMANCE".equals(category);
            case "HR", "DEPT_MANAGER" -> "OA".equals(category);
            default -> false;
        };
    }

    private Map<Long, List<Map<String, Object>>> loadSteps(String table, String idColumn) {
        List<Map<String, Object>> all = jdbcTemplate.queryForList(
                "SELECT " + idColumn + " AS owner_id, * FROM " + table + " ORDER BY " + idColumn + ", step_no");
        Map<Long, List<Map<String, Object>>> grouped = new HashMap<>();
        for (Map<String, Object> row : all) {
            Long ownerId = asLong(row.get("owner_id"));
            if (ownerId == null) {
                ownerId = asLong(row.get(idColumn));
            }
            if (ownerId == null) continue;
            grouped.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    // ------------------------------------------------------------------ 通用业务审批

    private List<Map<String, Object>> genericEvents(String role, Long actorUserId, Long actorEmployeeId,
                                                    Map<Long, List<Map<String, Object>>> bizSteps) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> approvals = jdbcTemplate.queryForList("""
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
                """);
        for (Map<String, Object> r : approvals) {
            Long id = asLong(r.get("id"));
            List<Map<String, Object>> dbSteps = id == null ? List.of()
                    : bizSteps.getOrDefault(id, List.of());
            String overall = str(r.get("status"));
            boolean pending = "PENDING".equals(overall);
            int currentStep = intVal(r.get("current_step"), 1);
            List<Map<String, Object>> steps = new ArrayList<>();
            int index = 0;
            for (Map<String, Object> s : dbSteps) {
                index++;
                int stepNo = intVal(s.get("step_no"), index);
                String stepRole = str(s.get("step_role"));
                String roleLabel = roleLabel(stepRole);
                String approverName = firstNonBlank(s.get("approver"), roleLabel);
                boolean current = pending && stepNo == currentStep;
                String status = str(s.get("status"));
                boolean canAct = current && "PENDING".equals(status)
                        && canActGenericStep(role, actorEmployeeId, s);
                steps.add(step(stepNo, roleLabel, approverName, status, s.get("decided_at"),
                        str(s.get("comment")), current, approverName, canAct, str(s.get("approver"))));
            }
            Map<String, Object> m = row("GENERIC", "BUSINESS", str(r.get("type")), r, "申请人", "审批单");
            attachChain(m, steps, overall, role, actorUserId, actorEmployeeId, true, false);
            result.add(m);
        }
        return result;
    }

    private boolean canActGenericStep(String role, Long actorEmployeeId, Map<String, Object> step) {
        if ("ADMIN".equals(role)) return true;
        Long approverId = asLong(step.get("approver_id"));
        if (approverId != null) {
            return actorEmployeeId != null && actorEmployeeId.equals(approverId);
        }
        return roleMatches(stepRole(step), role);
    }

    private String stepRole(Map<String, Object> step) {
        return step.get("step_role") == null ? "" : String.valueOf(step.get("step_role"));
    }

    private boolean roleMatches(String stepRole, String role) {
        if (stepRole == null || role == null) return false;
        String sr = stepRole.trim().toUpperCase(Locale.ROOT);
        String r = role.trim().toUpperCase(Locale.ROOT);
        if (sr.equals(r)) return true;
        return switch (sr) {
            case "DEPT" -> "DEPT_MANAGER".equals(r) || "SALES_MANAGER".equals(r);
            case "MANAGEMENT" -> "MANAGEMENT".equals(r);
            case "FINANCE" -> "FINANCE".equals(r);
            case "CEO" -> "MANAGEMENT".equals(r);
            default -> false;
        };
    }

    // ------------------------------------------------------------------ 工资调整

    private List<Map<String, Object>> payrollEvents(String role, Long actorUserId, Long actorEmployeeId,
                                                    Map<String, Object> cache) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> adjustments = jdbcTemplate.queryForList("""
                SELECT a.id, a.adjustment_no, a.employee_id, a.reason, a.amount, a.status,
                       a.created_at AS submitted_at, e.name AS applicant, e.employee_no AS employee_no,
                       a.direct_approver_employee_id, a.direct_approver_name,
                       a.direct_approved_by, a.direct_approved_at,
                       a.dept_approver_employee_id, a.dept_approver_name,
                       a.dept_approved_by, a.dept_approved_at,
                       a.finance_approved_by, a.finance_approved_at,
                       a.management_approved_by, a.management_approved_at,
                       a.reject_reason, a.rejected_by, a.rejected_at,
                       COALESCE(a.management_approved_by, a.finance_approved_by, a.dept_approved_by,
                                a.direct_approved_by, a.direct_approver_name, a.dept_approver_name) AS approver,
                       COALESCE(a.management_approved_at, a.finance_approved_at, a.dept_approved_at,
                                a.direct_approved_at) AS approved_at
                FROM fin.payroll_adjustment a
                LEFT JOIN org.employee e ON e.id = a.employee_id
                WHERE a.approval_id IS NULL
                """);
        ApprovalChainLookup.Approver finance = finance(cache);
        ApprovalChainLookup.Approver management = management(cache);
        for (Map<String, Object> r : adjustments) {
            List<Map<String, Object>> steps = payrollSteps(r, finance, management, role, actorEmployeeId);
            Map<String, Object> m = row("PAYROLL", "FINANCE", "工资调整", r, "申请人", "工资调整");
            String status = str(r.get("status"));
            boolean adminFallback = !"DRAFT".equals(status) && isPendingStatus(status);
            attachChain(m, steps, status, role, actorUserId, actorEmployeeId, adminFallback, false);
            result.add(m);
        }
        return result;
    }

    private List<Map<String, Object>> payrollSteps(Map<String, Object> r, ApprovalChainLookup.Approver finance,
                                                   ApprovalChainLookup.Approver management, String role,
                                                   Long actorEmployeeId) {
        String status = str(r.get("status"));
        boolean admin = "ADMIN".equals(role);
        List<Map<String, Object>> steps = new ArrayList<>();
        boolean directExists = r.get("direct_approver_employee_id") != null
                || notBlank(r.get("direct_approver_name")) || notBlank(r.get("direct_approved_by"))
                || r.get("direct_approved_at") != null;
        boolean deptExists = r.get("dept_approver_employee_id") != null
                || notBlank(r.get("dept_approver_name")) || notBlank(r.get("dept_approved_by"))
                || r.get("dept_approved_at") != null;
        boolean financeSkipped = "E-FIN-01".equalsIgnoreCase(str(r.get("employee_no")));
        boolean managementExists = notBlank(r.get("management_approved_by"))
                || r.get("management_approved_at") != null || "PENDING_MANAGEMENT".equals(status);
        if (directExists) {
            String approverName = firstNonBlank(r.get("direct_approver_name"), r.get("direct_approved_by"), "直属上级");
            boolean approved = notBlank(r.get("direct_approved_by")) || r.get("direct_approved_at") != null;
            boolean current = "PENDING_DIRECT_MANAGER".equals(status);
            Long expectedId = asLong(r.get("direct_approver_employee_id"));
            boolean canAct = current && (admin || (expectedId != null && expectedId.equals(actorEmployeeId)));
            steps.add(step(steps.size() + 1, "直属上级", approverName, approved ? "APPROVED" : "PENDING",
                    r.get("direct_approved_at"), null, current, approverName, canAct, str(r.get("direct_approved_by"))));
        }
        if (deptExists) {
            String approverName = firstNonBlank(r.get("dept_approver_name"), r.get("dept_approved_by"), "部门主管");
            boolean approved = notBlank(r.get("dept_approved_by")) || r.get("dept_approved_at") != null;
            boolean current = "PENDING_DEPT_MANAGER".equals(status);
            Long expectedId = asLong(r.get("dept_approver_employee_id"));
            boolean canAct = current && (admin || (expectedId != null && expectedId.equals(actorEmployeeId)));
            steps.add(step(steps.size() + 1, "部门主管", approverName, approved ? "APPROVED" : "PENDING",
                    r.get("dept_approved_at"), null, current, approverName, canAct, str(r.get("dept_approved_by"))));
        }
        if (!financeSkipped) {
            String approverName = firstNonBlank(finance.name(), r.get("finance_approved_by"), "财务主管");
            boolean approved = notBlank(r.get("finance_approved_by")) || r.get("finance_approved_at") != null;
            boolean current = "PENDING_FINANCE".equals(status);
            boolean canAct = current && (admin || "FINANCE".equals(role));
            steps.add(step(steps.size() + 1, "财务主管", approverName, approved ? "APPROVED" : "PENDING",
                    r.get("finance_approved_at"), null, current, approverName, canAct, str(r.get("finance_approved_by"))));
        }
        if (managementExists) {
            String approverName = firstNonBlank(r.get("management_approved_by"), management.name(), "管理层");
            boolean approved = notBlank(r.get("management_approved_by")) || r.get("management_approved_at") != null;
            boolean current = "PENDING_MANAGEMENT".equals(status);
            boolean canAct = current && (admin || "MANAGEMENT".equals(role));
            steps.add(step(steps.size() + 1, "管理层", approverName, approved ? "APPROVED" : "PENDING",
                    r.get("management_approved_at"), null, current, approverName, canAct,
                    str(r.get("management_approved_by"))));
        }
        normalizeOverall(steps, status, r.get("reject_reason"), r.get("rejected_at"), r.get("rejected_by"));
        return steps;
    }

    // ------------------------------------------------------------------ 绩效评级调整

    private List<Map<String, Object>> ratingEvents(String role, Long actorUserId, Long actorEmployeeId,
                                                   Map<String, Object> cache) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> ratings = jdbcTemplate.queryForList("""
                SELECT r.*, r.created_at AS submitted_at, u.display_name AS applicant,
                       cu.display_name AS created_by_name,
                       COALESCE(r.finance_approved_by, r.dept_approved_by) AS approver,
                       COALESCE(r.finance_approved_at, r.dept_approved_at) AS approved_at
                FROM perf.rating_adjustment r
                LEFT JOIN public.sys_user u ON u.id = r.rep_id
                LEFT JOIN public.sys_user cu ON cu.id = r.created_by_user_id
                """);
        ApprovalChainLookup.Approver finance = finance(cache);
        for (Map<String, Object> r : ratings) {
            Long repId = asLong(r.get("rep_id"));
            ApprovalChainLookup.Approver dept = deptApprover(cache, repId);
            List<Map<String, Object>> steps = ratingSteps(r, dept, finance, role, actorUserId, actorEmployeeId);
            String status = str(r.get("status"));
            boolean self = actorUserId != null && asLong(r.get("created_by_user_id")) != null
                    && actorUserId.equals(asLong(r.get("created_by_user_id")));
            Map<String, Object> m = row("RATING", "PERFORMANCE", "绩效评级调整", r, "申请人", "评级调整");
            m.put("createdByName", firstNonBlank(r.get("created_by_name"), r.get("created_by"), ""));
            m.put("createdByUserId", r.get("created_by_user_id"));
            m.put("deptApproverName", dept.name());
            m.put("financeApproverName", finance.name());
            m.put("deptApprovedBy", r.get("dept_approved_by"));
            m.put("deptApprovedAt", r.get("dept_approved_at"));
            m.put("financeApprovedBy", r.get("finance_approved_by"));
            m.put("financeApprovedAt", r.get("finance_approved_at"));
            attachChain(m, steps, status, role, actorUserId, actorEmployeeId, isPendingStatus(status), self);
            result.add(m);
        }
        return result;
    }

    private List<Map<String, Object>> ratingSteps(Map<String, Object> r, ApprovalChainLookup.Approver dept,
                                                  ApprovalChainLookup.Approver finance, String role,
                                                  Long actorUserId, Long actorEmployeeId) {
        String status = str(r.get("status"));
        boolean admin = "ADMIN".equals(role);
        boolean self = actorUserId != null && asLong(r.get("created_by_user_id")) != null
                && actorUserId.equals(asLong(r.get("created_by_user_id")));
        List<Map<String, Object>> steps = new ArrayList<>();
        String deptName = firstNonBlank(dept.name(), r.get("dept_approved_by"), "部门/大区负责人");
        boolean deptApproved = notBlank(r.get("dept_approved_by")) || r.get("dept_approved_at") != null;
        boolean deptCurrent = "PENDING_DEPT".equals(status) || "PENDING_DEPT_MANAGER".equals(status);
        boolean deptCanAct = deptCurrent && !self && (admin
                || (dept.employeeId() != null && dept.employeeId().equals(actorEmployeeId)));
        steps.add(step(1, "部门/大区负责人", deptName, deptApproved ? "APPROVED" : "PENDING",
                r.get("dept_approved_at"), null, deptCurrent, deptName, deptCanAct, str(r.get("dept_approved_by"))));
        String financeName = firstNonBlank(finance.name(), r.get("finance_approved_by"), "财务主管");
        boolean financeApproved = notBlank(r.get("finance_approved_by")) || r.get("finance_approved_at") != null;
        boolean financeCurrent = "PENDING_FINANCE".equals(status);
        boolean financeCanAct = financeCurrent && !self && (admin || "FINANCE".equals(role));
        steps.add(step(2, "财务主管", financeName, financeApproved ? "APPROVED" : "PENDING",
                r.get("finance_approved_at"), null, financeCurrent, financeName, financeCanAct,
                str(r.get("finance_approved_by"))));
        normalizeOverall(steps, status, r.get("reject_reason"), r.get("rejected_at"), r.get("rejected_by"));
        return steps;
    }

    // ------------------------------------------------------------------ 年终奖

    private List<Map<String, Object>> annualBonusEvents(String role, Long actorEmployeeId,
                                                        Map<String, Object> cache) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> annual = jdbcTemplate.queryForList("""
                SELECT a.id, a.year, a.annual_grade, a.amount, a.status, a.created_at AS submitted_at,
                       u.display_name AS applicant, a.rep_id,
                       a.dept_approved_by, a.dept_approved_at,
                       a.finance_approved_by, a.finance_approved_at,
                       a.management_approved_by, a.management_approved_at,
                       a.reject_reason, a.rejected_by, a.rejected_at,
                       COALESCE(a.management_approved_by, a.finance_approved_by, a.dept_approved_by) AS approver,
                       COALESCE(a.management_approved_at, a.finance_approved_at, a.dept_approved_at) AS approved_at
                FROM perf.annual_bonus a LEFT JOIN public.sys_user u ON u.id = a.rep_id
                """);
        ApprovalChainLookup.Approver finance = finance(cache);
        ApprovalChainLookup.Approver management = management(cache);
        for (Map<String, Object> r : annual) {
            String status = str(r.get("status"));
            boolean admin = "ADMIN".equals(role);
            ApprovalChainLookup.Approver dept = deptApprover(cache, asLong(r.get("rep_id")));
            List<Map<String, Object>> steps = new ArrayList<>();
            String deptName = firstNonBlank(dept.name(), r.get("dept_approved_by"), "部门主管");
            boolean deptApproved = notBlank(r.get("dept_approved_by")) || r.get("dept_approved_at") != null;
            boolean deptCurrent = "PENDING_DEPT".equals(status) || "PENDING_DEPT_MANAGER".equals(status);
            boolean deptCanAct = deptCurrent && (admin
                    || (dept.employeeId() != null && dept.employeeId().equals(actorEmployeeId)));
            steps.add(step(1, "部门主管", deptName, deptApproved ? "APPROVED" : "PENDING",
                    r.get("dept_approved_at"), null, deptCurrent, deptName, deptCanAct,
                    str(r.get("dept_approved_by"))));
            String financeName = firstNonBlank(finance.name(), r.get("finance_approved_by"), "财务主管");
            boolean financeApproved = notBlank(r.get("finance_approved_by")) || r.get("finance_approved_at") != null;
            boolean financeCurrent = "PENDING_FINANCE".equals(status);
            steps.add(step(2, "财务主管", financeName, financeApproved ? "APPROVED" : "PENDING",
                    r.get("finance_approved_at"), null, financeCurrent, financeName,
                    financeCurrent && (admin || "FINANCE".equals(role)), str(r.get("finance_approved_by"))));
            String managementName = firstNonBlank(management.name(), r.get("management_approved_by"), "管理层");
            boolean managementApproved = notBlank(r.get("management_approved_by"))
                    || r.get("management_approved_at") != null;
            boolean managementCurrent = "PENDING_MANAGEMENT".equals(status);
            steps.add(step(3, "管理层", managementName, managementApproved ? "APPROVED" : "PENDING",
                    r.get("management_approved_at"), null, managementCurrent, managementName,
                    managementCurrent && (admin || "MANAGEMENT".equals(role)),
                    str(r.get("management_approved_by"))));
            normalizeOverall(steps, status, r.get("reject_reason"), r.get("rejected_at"), r.get("rejected_by"));
            Map<String, Object> m = row("ANNUAL_BONUS", "FINANCE", "年终奖", r, "申请人", "年终奖");
            attachChain(m, steps, status, role, null, actorEmployeeId, isPendingStatus(status), false);
            result.add(m);
        }
        return result;
    }

    // ------------------------------------------------------------------ 年度预算

    private List<Map<String, Object>> budgetEvents(String role, Long actorEmployeeId,
                                                   Map<String, Object> cache) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> budgets = jdbcTemplate.queryForList("""
                SELECT p.id, p.budget_year, p.proposed_budget, p.status, p.created_at AS submitted_at,
                       p.created_by AS applicant,
                       p.finance_approved_by, p.finance_approved_at,
                       p.management_approved_by, p.management_approved_at,
                       p.shareholder_ceo_approved_by, p.shareholder_ceo_approved_at,
                       p.reject_reason, p.rejected_by, p.rejected_at,
                       COALESCE(p.shareholder_ceo_approved_by, p.management_approved_by,
                                p.finance_approved_by) AS approver,
                       COALESCE(p.shareholder_ceo_approved_at, p.management_approved_at,
                                p.finance_approved_at) AS approved_at
                FROM fin.budget_proposal p
                """);
        ApprovalChainLookup.Approver finance = finance(cache);
        ApprovalChainLookup.Approver management = management(cache);
        for (Map<String, Object> r : budgets) {
            String status = str(r.get("status"));
            boolean admin = "ADMIN".equals(role);
            List<Map<String, Object>> steps = new ArrayList<>();
            String financeName = firstNonBlank(finance.name(), r.get("finance_approved_by"), "财务主管");
            boolean financeApproved = notBlank(r.get("finance_approved_by")) || r.get("finance_approved_at") != null;
            boolean financeCurrent = "PENDING_FINANCE".equals(status);
            steps.add(step(1, "财务主管", financeName, financeApproved ? "APPROVED" : "PENDING",
                    r.get("finance_approved_at"), null, financeCurrent, financeName,
                    financeCurrent && (admin || "FINANCE".equals(role)), str(r.get("finance_approved_by"))));
            String managementName = firstNonBlank(management.name(), r.get("management_approved_by"), "管理层");
            boolean managementApproved = notBlank(r.get("management_approved_by"))
                    || r.get("management_approved_at") != null;
            boolean managementCurrent = "PENDING_MANAGEMENT".equals(status);
            steps.add(step(2, "管理层", managementName, managementApproved ? "APPROVED" : "PENDING",
                    r.get("management_approved_at"), null, managementCurrent, managementName,
                    managementCurrent && (admin || "MANAGEMENT".equals(role)),
                    str(r.get("management_approved_by"))));
            String finalName = firstNonBlank(r.get("shareholder_ceo_approved_by"), "股东会+CEO");
            boolean finalApproved = notBlank(r.get("shareholder_ceo_approved_by"))
                    || r.get("shareholder_ceo_approved_at") != null;
            boolean finalCurrent = "PENDING_SHAREHOLDER_CEO".equals(status);
            steps.add(step(3, "股东会+CEO", "股东会+CEO", finalApproved ? "APPROVED" : "PENDING",
                    r.get("shareholder_ceo_approved_at"), null, finalCurrent, "股东会+CEO",
                    finalCurrent && admin, str(r.get("shareholder_ceo_approved_by"))));
            normalizeOverall(steps, status, r.get("reject_reason"), r.get("rejected_at"), r.get("rejected_by"));
            Map<String, Object> m = row("BUDGET", "FINANCE", "年度预算", r, "申请人", "年度预算");
            if (m.get("info") == null || String.valueOf(m.get("info")).isBlank()) {
                m.put("info", "年度预算 " + r.get("budget_year"));
            }
            attachChain(m, steps, status, role, null, actorEmployeeId, isPendingStatus(status), false);
            result.add(m);
        }
        return result;
    }

    // ------------------------------------------------------------------ OA 申请

    private List<Map<String, Object>> oaEvents(String role, Long actorUserId, Long actorEmployeeId,
                                               Map<Long, List<Map<String, Object>>> oaSteps) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> requests = jdbcTemplate.queryForList("""
                SELECT r.id, r.request_no, r.request_type, r.title, r.content, r.applicant_name AS applicant,
                       r.start_date, r.end_date, r.days, r.target_amount, r.adjustment_type, r.period_month,
                       r.permission_code, r.target_job_level,
                       (SELECT p.name FROM org.position p WHERE p.id = r.target_position_id) AS target_position,
                       r.status, r.current_step, r.total_steps, r.submitted_at, r.finished_at AS approved_at,
                       r.writeback_type, r.writeback_ref_id, r.writeback_status, r.writeback_detail, r.writeback_at,
                       r.applicant_id, r.applicant_employee_id,
                       (SELECT COALESCE(s.approver, s.step_role) FROM oa.request_step s
                        WHERE s.request_id = r.id AND s.step_no = r.current_step LIMIT 1) AS approver
                FROM oa.request r
                """);
        for (Map<String, Object> r : requests) {
            Long id = asLong(r.get("id"));
            List<Map<String, Object>> dbSteps = id == null ? List.of() : oaSteps.getOrDefault(id, List.of());
            String overall = str(r.get("status"));
            boolean pending = "PENDING".equals(overall);
            int currentStep = intVal(r.get("current_step"), 1);
            boolean admin = "ADMIN".equals(role);
            boolean self = (actorUserId != null && asLong(r.get("applicant_id")) != null
                    && actorUserId.equals(asLong(r.get("applicant_id"))))
                    || (actorEmployeeId != null && asLong(r.get("applicant_employee_id")) != null
                    && actorEmployeeId.equals(asLong(r.get("applicant_employee_id"))));
            // 同为部门主管不代表可以查阅别人的审批单。本人、被指派人及全局岗位各按已有范围查看。
            if (!self && !admin && !"HR".equals(role) && !"MANAGEMENT".equals(role)
                    && (actorEmployeeId == null || dbSteps.stream().noneMatch(s -> actorEmployeeId.equals(asLong(s.get("approver_id")))))) {
                continue;
            }
            List<Map<String, Object>> steps = new ArrayList<>();
            int index = 0;
            for (Map<String, Object> s : dbSteps) {
                index++;
                int stepNo = intVal(s.get("step_no"), index);
                String stepRole = str(s.get("step_role"));
                String roleLabel = roleLabel(stepRole);
                String approverName = firstNonBlank(s.get("approver"), roleLabel);
                boolean current = pending && stepNo == currentStep;
                String status = str(s.get("status"));
                Long approverId = asLong(s.get("approver_id"));
                boolean canAct = current && "PENDING".equals(status) && !self
                        && (admin || (approverId != null && approverId.equals(actorEmployeeId)));
                steps.add(step(stepNo, roleLabel, approverName, status, s.get("decided_at"), str(s.get("comment")),
                        current, approverName, canAct, str(s.get("approver"))));
            }
            Map<String, Object> m = row("OA", "OA", oaType(str(r.get("request_type"))), r, "申请人", "OA申请");
            m.put("requestType", r.get("request_type"));
            m.put("permissionCode", r.get("permission_code"));
            m.put("targetPosition", r.get("target_position"));
            m.put("targetJobLevel", r.get("target_job_level"));
            if ("SALARY_ADJUST".equals(r.get("request_type"))) {
                m.put("amount", r.get("target_amount"));
                m.put("adjustmentType", r.get("adjustment_type"));
                m.put("periodMonth", r.get("period_month"));
            }
            if ("LEAVE".equals(r.get("request_type"))) {
                m.put("startDate", str(r.get("start_date")));
                m.put("endDate", str(r.get("end_date")));
                m.put("days", r.get("days"));
            }
            attachChain(m, steps, overall, role, actorUserId, actorEmployeeId, pending, self);
            result.add(m);
        }
        return result;
    }

    // ------------------------------------------------------------------ 手工费用

    private List<Map<String, Object>> expenseEvents(String role, Long actorEmployeeId,
                                                    Map<String, Object> cache) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> expenses = jdbcTemplate.queryForList("""
                SELECT e.id, e.expense_no, e.department_code, e.category, e.amount, e.expense_date,
                       e.expense_date AS submitted_at, e.status, e.submitted_by AS applicant,
                       e.approved_by, e.approved_by AS approver, e.approved_at, e.reject_reason,
                       e.created_by_user_id
                FROM public.fin_expense e
                WHERE e.source_type IS NULL
                   OR e.status IN ('PENDING', 'PENDING_FINANCE', 'DRAFT')
                """);
        ApprovalChainLookup.Approver finance = finance(cache);
        for (Map<String, Object> r : expenses) {
            String status = str(r.get("status"));
            boolean admin = "ADMIN".equals(role);
            boolean pending = "PENDING".equals(status) || "PENDING_FINANCE".equals(status);
            boolean approved = "APPROVED".equals(status);
            String approverName = firstNonBlank(finance.name(), r.get("approved_by"), "财务主管");
            List<Map<String, Object>> steps = new ArrayList<>();
            steps.add(step(1, "财务主管", approverName, approved ? "APPROVED" : pending ? "PENDING" : status,
                    r.get("approved_at"), null, pending, approverName,
                    pending && (admin || "FINANCE".equals(role)), str(r.get("approved_by"))));
            if ("REJECTED".equals(status)) {
                normalizeOverall(steps, status, r.get("reject_reason"), null, null);
            }
            Map<String, Object> m = row("EXPENSE", "FINANCE", "EXPENSE", r, "申请人", "费用报销");
            m.put("title", "费用报销-" + firstNonBlank(r.get("category"), r.get("department_code"), ""));
            m.put("info", firstNonBlank(r.get("category"), "") + " / " + firstNonBlank(r.get("department_code"), ""));
            attachChain(m, steps, status, role, null, actorEmployeeId, pending, false);
            result.add(m);
        }
        return result;
    }

    // ------------------------------------------------------------------ 工资支付批次

    private List<Map<String, Object>> payrollBatchEvents(String role, Long actorEmployeeId,
                                                         Map<String, Object> cache) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<Map<String, Object>> batches = jdbcTemplate.queryForList("""
                SELECT b.*, b.created_by AS applicant,
                       b.finance_approved_by AS approver,
                       COALESCE(b.finance_approved_at, b.updated_at) AS approved_at_latest
                FROM fin.payroll_batch b
                """);
        ApprovalChainLookup.Approver finance = finance(cache);
        for (Map<String, Object> r : batches) {
            String status = str(r.get("status"));
            boolean admin = "ADMIN".equals(role);
            boolean approved = notBlank(r.get("finance_approved_by")) || r.get("finance_approved_at") != null
                    || "APPROVED".equals(status) || "DISPATCHED".equals(status) || "PAID".equals(status);
            boolean pending = "PENDING_FINANCE".equals(status);
            String approverName = firstNonBlank(finance.name(), r.get("finance_approved_by"), "财务主管");
            String stepStatus;
            if (approved) {
                stepStatus = "APPROVED";
            } else if ("REJECTED".equals(status) || "FAILED".equals(status)) {
                stepStatus = "REJECTED";
            } else if ("CANCELLED".equals(status)) {
                stepStatus = "CANCELLED";
            } else {
                stepStatus = "PENDING";
            }
            List<Map<String, Object>> steps = new ArrayList<>();
            steps.add(step(1, "财务主管", approverName, stepStatus, r.get("finance_approved_at"),
                    "REJECTED".equals(stepStatus) ? str(r.get("reject_reason")) : null,
                    pending, approverName, pending && (admin || "FINANCE".equals(role)),
                    str(r.get("finance_approved_by"))));
            Map<String, Object> m = row("PAYROLL_BATCH", "FINANCE", "工资支付批次", r, "申请人", "工资支付批次");
            m.put("approvalNo", r.get("batch_no"));
            m.put("title", "工资支付批次 " + firstNonBlank(r.get("batch_no"), ""));
            m.put("amount", r.get("total_amount"));
            m.put("info", "全公司统一支付；" + firstNonBlank(r.get("line_count"), "0") + " 人");
            // DRAFT 批次尚未提交财务，不显示通过/驳回操作
            boolean adminFallback = pending;
            attachChain(m, steps, status, role, null, actorEmployeeId, adminFallback, false);
            result.add(m);
        }
        return result;
    }

    // ------------------------------------------------------------------ 步骤/行辅助

    private void normalizeOverall(List<Map<String, Object>> steps, String overall, Object rejectReason,
                                  Object rejectedAt, Object rejectedBy) {
        if (steps.isEmpty()) return;
        if ("REJECTED".equals(overall)) {
            for (Map<String, Object> s : steps) {
                if (!"APPROVED".equals(s.get("status")) && !"REJECTED".equals(s.get("status"))) {
                    s.put("status", "REJECTED");
                    s.put("statusLabel", "已驳回");
                    s.put("decidedAt", rejectedAt);
                    s.put("comment", rejectReason);
                    s.put("decidedBy", rejectedBy);
                    break;
                }
            }
        } else if ("APPROVED".equals(overall)) {
            for (Map<String, Object> s : steps) {
                if ("PENDING".equals(s.get("status"))) {
                    s.put("status", "APPROVED");
                    s.put("statusLabel", "已通过");
                }
            }
        } else if ("CANCELLED".equals(overall)) {
            for (Map<String, Object> s : steps) {
                if ("PENDING".equals(s.get("status"))) {
                    s.put("status", "SKIPPED");
                    s.put("statusLabel", "已跳过");
                }
            }
        }
        // 仅保留当前待办步骤为 current；已处理/终态步骤不保留
        boolean anyCurrent = steps.stream().anyMatch(s -> Boolean.TRUE.equals(s.get("current"))
                && "PENDING".equals(s.get("status")));
        if (!anyCurrent) {
            for (Map<String, Object> s : steps) {
                s.put("current", false);
            }
        }
    }

    private Map<String, Object> step(int stepNo, String roleLabel, String approverName, String status,
                                     Object decidedAt, String comment, boolean current, String expected,
                                     boolean canAct, String decidedBy) {
        String normalizedStatus = status == null ? "PENDING" : status.trim().toUpperCase(Locale.ROOT);
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("stepNo", stepNo);
        s.put("roleLabel", roleLabel);
        s.put("approverName", approverName == null ? roleLabel : approverName);
        s.put("status", normalizedStatus);
        s.put("statusLabel", stepStatusLabel(normalizedStatus));
        s.put("decidedAt", decidedAt);
        s.put("comment", comment);
        s.put("current", current && "PENDING".equals(normalizedStatus));
        s.put("expected", expected == null ? roleLabel : expected);
        s.put("canAct", canAct && "PENDING".equals(normalizedStatus));
        s.put("decidedBy", decidedBy);
        return s;
    }

    private void attachChain(Map<String, Object> m, List<Map<String, Object>> steps, String overallStatus,
                             String role, Long actorUserId, Long actorEmployeeId,
                             boolean adminFallbackAllowed, boolean selfForbidden) {
        m.put("steps", steps);
        String status = overallStatus;
        m.put("statusLabel", statusLabel(status));
        Map<String, Object> current = null;
        for (Map<String, Object> s : steps) {
            if (Boolean.TRUE.equals(s.get("current"))) {
                current = s;
                break;
            }
        }
        if (current != null) {
            m.put("currentStep", current.get("stepNo"));
            m.put("currentApproverName", current.get("approverName") == null ? ""
                    : String.valueOf(current.get("approverName")));
            m.put("currentStepLabel", current.get("roleLabel") + "审批");
        } else {
            String approver = normalizeApprover(m.get("approver"));
            m.put("currentApproverName", approver);
            m.put("currentStepLabel", statusLabel(status));
        }
        boolean canApprove = steps.stream().anyMatch(s -> Boolean.TRUE.equals(s.get("canAct")));
        if (!canApprove && adminFallbackAllowed && "ADMIN".equals(role) && isPendingStatus(status)
                && !selfForbidden) {
            canApprove = true;
        }
        m.put("canApprove", canApprove);
    }

    private ApprovalChainLookup.Approver finance(Map<String, Object> cache) {
        Object v = cache.get("finance");
        if (v instanceof ApprovalChainLookup.Approver a) return a;
        ApprovalChainLookup.Approver a = ApprovalChainLookup.financeManager(jdbcTemplate);
        cache.put("finance", a);
        return a;
    }

    private ApprovalChainLookup.Approver management(Map<String, Object> cache) {
        Object v = cache.get("management");
        if (v instanceof ApprovalChainLookup.Approver a) return a;
        ApprovalChainLookup.Approver a = ApprovalChainLookup.management(jdbcTemplate);
        cache.put("management", a);
        return a;
    }

    private ApprovalChainLookup.Approver deptApprover(Map<String, Object> cache, Long repId) {
        String key = "dept:" + repId;
        Object v = cache.get(key);
        if (v instanceof ApprovalChainLookup.Approver a) return a;
        ApprovalChainLookup.Approver a = ApprovalChainLookup.deptApproverForRep(jdbcTemplate, repId);
        cache.put(key, a);
        return a;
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
            case "PENDING", "PENDING_DIRECT_MANAGER", "PENDING_DEPT_MANAGER", "PENDING_FINANCE",
                 "PENDING_MANAGEMENT", "PENDING_DEPT", "PENDING_SHAREHOLDER_CEO",
                 "PENDING_PAYROLL" -> "审批中";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "CANCELLED" -> "已取消";
            case "PAID" -> "已发放";
            case "DISPATCHED" -> "已投送";
            case "FAILED" -> "发放失败";
            case "DRAFT" -> "草稿";
            default -> status;
        };
    }

    private String stepStatusLabel(String status) {
        if (status == null) return "未知";
        return switch (status) {
            case "PENDING" -> "待审批";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "CANCELLED" -> "已取消";
            case "SKIPPED" -> "已跳过";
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
            case "PERFORMANCE" -> "绩效评级调整";
            default -> type;
        };
    }

    private String oaType(String type) {
        if (type == null) return "OA申请";
        return switch (type) {
            case "LEAVE" -> "请假申请";
            case "PERMISSION" -> "权限申请";
            case "PROMOTION" -> "晋升申请";
            case "SALARY_ADJUST" -> "调薪申请";
            case "OTHER" -> "其他申请";
            default -> "OA申请";
        };
    }

    private String roleLabel(String roleCode) {
        if (roleCode == null || roleCode.isBlank()) return "审批";
        String code = roleCode.trim().toUpperCase(Locale.ROOT);
        return switch (code) {
            case "MANAGER" -> "直属上级";
            case "DEPT_HEAD", "DEPT" -> "部门主管";
            case "MANAGEMENT" -> "管理层";
            case "VP_CEO" -> "VP/CEO";
            case "CEO" -> "CEO";
            case "SHAREHOLDER" -> "股东会决议";
            case "SHAREHOLDER_CEO" -> "股东会+CEO";
            case "FINANCE" -> "财务主管";
            case "HR" -> "HR";
            case "IT_ADMIN" -> "IT管理员";
            case "HQ" -> "集团总部";
            default -> roleCode;
        };
    }

    private String normalizeApprover(Object value) {
        if (value == null) return "";
        return switch (String.valueOf(value).trim().toUpperCase(Locale.ROOT)) {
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
            case "PAYROLL", "BUDGET", "ANNUAL_BONUS", "EXPENSE", "PAYROLL_BATCH" -> "财务主管";
            case "RATING" -> "部门/大区负责人/财务主管";
            case "OA" -> "部门主管";
            default -> "待分配";
        };
    }

    private boolean isPendingStatus(String status) {
        return status != null && status.startsWith("PENDING");
    }

    private static boolean notBlank(Object o) {
        return o != null && !String.valueOf(o).isBlank();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String firstNonBlank(Object... values) {
        for (Object v : values) {
            if (v != null && !String.valueOf(v).isBlank()) {
                return String.valueOf(v);
            }
        }
        return "";
    }

    private static Long asLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int intVal(Object o, int fallback) {
        if (o == null) return fallback;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
