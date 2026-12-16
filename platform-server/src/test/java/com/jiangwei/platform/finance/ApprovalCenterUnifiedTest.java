package com.jiangwei.platform.finance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("统一审批中心：八类事项 steps/canApprove/视图过滤")
class ApprovalCenterUnifiedTest {

    private Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private Map<String, Object> row(Builder b, String source, Long sourceId) {
        for (Map<String, Object> r : b.rows) {
            if (source.equals(r.get("__source")) && sourceId.equals(r.get("__id"))) {
                return r;
            }
        }
        return null;
    }

    private static final class Builder {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> bizSteps = new ArrayList<>();
        List<Map<String, Object>> oaSteps = new ArrayList<>();
        Map<String, Object> actorEmployee;
        Map<String, Object> deptLeader;
        Map<String, Object> financeEmployee;
        Map<String, Object> ceoEmployee;
        JdbcTemplate jdbc;

        Builder(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        Builder sources() {
            when(jdbc.queryForList(anyString())).thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                List<Map<String, Object>> out = new ArrayList<>();
                if (sql.contains("AS owner_id") && sql.contains("biz_approval_step")) return bizSteps;
                if (sql.contains("AS owner_id") && sql.contains("oa.request_step")) return oaSteps;
                for (Map<String, Object> r : rows) {
                    String src = String.valueOf(r.get("__source"));
                    boolean match = switch (src) {
                        case "GENERIC" -> sql.contains("FROM public.biz_approval b");
                        case "PAYROLL" -> sql.contains("FROM fin.payroll_adjustment a");
                        case "RATING" -> sql.contains("FROM perf.rating_adjustment r");
                        case "ANNUAL_BONUS" -> sql.contains("FROM perf.annual_bonus a");
                        case "BUDGET" -> sql.contains("FROM fin.budget_proposal p");
                        case "OA" -> sql.contains("FROM oa.request r");
                        case "EXPENSE" -> sql.contains("FROM public.fin_expense e");
                        case "PAYROLL_BATCH" -> sql.contains("FROM fin.payroll_batch b");
                        default -> false;
                    };
                    if (match) out.add(r);
                }
                return out;
            });
            when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                Object[] args = inv.getArguments();
                Object arg = args.length > 1 ? args[1] : null;
                if (sql.contains("WHERE user_id = ? AND COALESCE(e.status")) {
                    return actorEmployee == null ? List.of() : List.of(actorEmployee);
                }
                if (sql.contains("WHERE employee_no = ?")) {
                    if ("E-FIN-01".equals(arg)) {
                        return financeEmployee == null ? List.of() : List.of(financeEmployee);
                    }
                    if ("E-EXEC-01".equals(arg)) {
                        return ceoEmployee == null ? List.of() : List.of(ceoEmployee);
                    }
                    return List.of();
                }
                if (sql.contains("JOIN org.employee e ON e.id = d.leader_employee_id")) {
                    return deptLeader == null ? List.of() : List.of(deptLeader);
                }
                if (sql.contains("AND se.role = 'SALES_MANAGER'")) return List.of();
                return List.of();
            });
            return this;
        }
    }

    private JdbcTemplate baseActor(Builder b) {
        b.financeEmployee = map("id", 1L, "name", "陈静", "user_id", 20L, "status", "ACTIVE");
        b.ceoEmployee = map("id", 9L, "name", "刘建国", "user_id", 22L, "status", "ACTIVE");
        b.deptLeader = map("id", 3L, "name", "李明", "user_id", 1L, "status", "ACTIVE");
        return b.jdbc;
    }

    private void addAllSources(Builder b) {
        b.rows.add(map("__source", "GENERIC", "__id", 100L, "id", 100L, "approval_no", "AP-100",
                "type", "CREDIT_LIMIT", "title", "信用额度调整", "applicant", "小A", "amount", 100000,
                "status", "PENDING", "current_step", 1, "total_steps", 2, "submitted_at", "2026-12-10 10:00:00",
                "approver", "刘建国", "approved_at", null, "info", null));
        b.bizSteps.add(map("approval_id", 100L, "step_no", 1, "step_role", "MANAGER", "approver", "刘建国",
                "approver_id", 9L, "status", "PENDING", "comment", null, "decided_at", null));
        b.bizSteps.add(map("approval_id", 100L, "step_no", 2, "step_role", "FINANCE", "approver", "陈静",
                "approver_id", 1L, "status", "PENDING", "comment", null, "decided_at", null));
        b.rows.add(map("__source", "PAYROLL", "__id", 200L, "id", 200L, "adjustment_no", "PA-202612-001",
                "employee_id", 8L, "employee_no", "E-DEMO-X", "applicant", "张磊", "reason", "奖金调整",
                "amount", 1200, "status", "PENDING_DIRECT_MANAGER", "submitted_at", "2026-12-09 09:00:00",
                "direct_approver_employee_id", 9L, "direct_approver_name", "刘建国",
                "direct_approved_by", null, "direct_approved_at", null,
                "dept_approver_employee_id", 3L, "dept_approver_name", "李明",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null,
                "management_approved_by", null, "management_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "RATING", "__id", 300L, "id", 300L, "rep_id", 8L, "applicant", "张磊",
                "reason", "评级调整", "old_grade", "B", "new_grade", "A", "status", "PENDING_DEPT",
                "created_at", "2026-12-08 08:00:00", "submitted_at", "2026-12-08 08:00:00",
                "created_by", "陈静", "created_by_user_id", 20L, "created_by_name", "陈静（财务经理）",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "ANNUAL_BONUS", "__id", 400L, "id", 400L, "rep_id", 8L, "year", 2026,
                "applicant", "张磊", "annual_grade", "A", "amount", 5000, "status", "PENDING_DEPT",
                "submitted_at", "2026-12-07 08:00:00",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null,
                "management_approved_by", null, "management_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "BUDGET", "__id", 500L, "id", 500L, "budget_year", 2027,
                "proposed_budget", 800000, "applicant", "陈静", "status", "PENDING_FINANCE",
                "submitted_at", "2026-12-06 08:00:00",
                "finance_approved_by", null, "finance_approved_at", null,
                "management_approved_by", null, "management_approved_at", null,
                "shareholder_ceo_approved_by", null, "shareholder_ceo_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "OA", "__id", 600L, "id", 600L, "request_no", "OA-2026-001",
                "request_type", "PROMOTION", "title", "晋升申请", "applicant", "小A",
                "status", "PENDING", "current_step", 1, "total_steps", 2,
                "submitted_at", "2026-12-05 08:00:00", "finished_at", null,
                "applicant_id", 99L, "applicant_employee_id", 88L,
                "writeback_type", null, "writeback_ref_id", null, "writeback_status", null,
                "writeback_detail", null, "writeback_at", null, "approver", "刘建国"));
        b.oaSteps.add(map("request_id", 600L, "step_no", 1, "step_role", "MANAGER", "approver", "刘建国",
                "approver_id", 9L, "status", "PENDING", "comment", null, "decided_at", null));
        b.oaSteps.add(map("request_id", 600L, "step_no", 2, "step_role", "DEPT_HEAD", "approver", "李明",
                "approver_id", 3L, "status", "PENDING", "comment", null, "decided_at", null));
        b.rows.add(map("__source", "EXPENSE", "__id", 700L, "id", 700L, "expense_no", "EXP-2026-001",
                "department_code", "FIN", "category", "TRAVEL", "amount", 800, "submitted_at", "2026-12-04",
                "applicant", "张磊", "status", "PENDING", "approved_by", null, "approved_at", null,
                "reject_reason", null, "created_by_user_id", 8L));
        b.rows.add(map("__source", "PAYROLL_BATCH", "__id", 800L, "id", 800L, "batch_no", "PAYB-202612-001",
                "period_month", "2026-12", "total_amount", 30000, "line_count", 28,
                "applicant", "陈静", "status", "PENDING_FINANCE", "submitted_at", "2026-12-03 08:00:00",
                "finance_approved_by", null, "finance_approved_at", null,
                "reject_reason", null));
    }

    @Test
    @DisplayName("ADMIN 视角覆盖八类来源，均有 steps/中文节点/可审批标记")
    void adminSeesAllSourcesWithStepsAndCanApprove() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Builder b = new Builder(jdbc);
        addAllSources(b);
        baseActor(b);
        b.sources();
        ApprovalCenterService service = new ApprovalCenterService(jdbc);
        List<Map<String, Object>> rows = service.allForRole("ADMIN");
        assertEquals(8, rows.size());
        for (Map<String, Object> r : rows) {
            assertNotNull(r.get("steps"), "steps missing for " + r.get("source"));
            assertNotNull(r.get("statusLabel"), "statusLabel missing for " + r.get("source"));
            assertNotNull(r.get("currentStepLabel"), "currentStepLabel missing for " + r.get("source"));
            assertTrue(r.containsKey("currentApproverName"));
            assertEquals(Boolean.TRUE, r.get("canApprove"), "pending row should be approvable by ADMIN: " + r.get("source"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> steps = (List<Map<String, Object>>) r.get("steps");
            assertFalse(steps.isEmpty());
        }
        Map<String, Object> payroll = row(b, "PAYROLL", 200L);
        Map<String, Object> payrollRow = rows.stream().filter(r -> "PAYROLL".equals(r.get("source"))).findFirst().orElseThrow();
        assertEquals("直属上级审批", payrollRow.get("currentStepLabel"));
        assertEquals("刘建国", payrollRow.get("currentApproverName"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> payrollSteps = (List<Map<String, Object>>) payrollRow.get("steps");
        assertEquals(3, payrollSteps.size());
        assertEquals("直属上级", payrollSteps.get(0).get("roleLabel"));
        assertEquals("部门主管", payrollSteps.get(1).get("roleLabel"));
        assertEquals("财务主管", payrollSteps.get(2).get("roleLabel"));
        assertEquals(Boolean.TRUE, payrollSteps.get(0).get("current"));
        assertEquals("刘建国", payrollSteps.get(0).get("approverName"));

        Map<String, Object> ratingRow = rows.stream().filter(r -> "RATING".equals(r.get("source"))).findFirst().orElseThrow();
        assertEquals("陈静（财务经理）", ratingRow.get("createdByName"));
        assertEquals("李明", ratingRow.get("deptApproverName"));
        assertEquals("陈静", ratingRow.get("financeApproverName"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ratingSteps = (List<Map<String, Object>>) ratingRow.get("steps");
        assertEquals(2, ratingSteps.size());
        assertEquals("部门/大区负责人", ratingSteps.get(0).get("roleLabel"));
        assertEquals("李明", ratingSteps.get(0).get("approverName"));
        assertEquals(Boolean.TRUE, ratingSteps.get(0).get("current"));
        assertEquals("财务主管", ratingSteps.get(1).get("roleLabel"));

        Map<String, Object> oaRow = rows.stream().filter(r -> "OA".equals(r.get("source"))).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> oaSteps = (List<Map<String, Object>>) oaRow.get("steps");
        assertEquals("直属上级", oaSteps.get(0).get("roleLabel"));
        assertEquals("部门主管", oaSteps.get(1).get("roleLabel"));

        Map<String, Object> batchRow = rows.stream().filter(r -> "PAYROLL_BATCH".equals(r.get("source"))).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> batchSteps = (List<Map<String, Object>>) batchRow.get("steps");
        assertEquals(1, batchSteps.size());
        assertEquals("财务主管", batchSteps.get(0).get("roleLabel"));
        assertEquals(Boolean.TRUE, batchSteps.get(0).get("current"));
    }

    @Test
    @DisplayName("FINANCE 视角：财务节点/费用/批次可审批，直属上级节点不可审批；view=performance 仅看评级")
    void financeCanApproveOnlyFinanceNodes() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Builder b = new Builder(jdbc);
        b.actorEmployee = map("id", 1L, "name", "陈静", "user_id", 20L);
        baseActor(b);
        b.rows.add(map("__source", "PAYROLL", "__id", 201L, "id", 201L, "adjustment_no", "PA-201",
                "employee_id", 8L, "employee_no", "E-DEMO-X", "applicant", "张磊", "reason", "奖金",
                "amount", 1200, "status", "PENDING_FINANCE", "submitted_at", "2026-12-09 09:00:00",
                "direct_approver_employee_id", 9L, "direct_approver_name", "刘建国",
                "direct_approved_by", "刘建国", "direct_approved_at", "2026-12-09 10:00:00",
                "dept_approver_employee_id", 3L, "dept_approver_name", "李明",
                "dept_approved_by", "李明", "dept_approved_at", "2026-12-09 11:00:00",
                "finance_approved_by", null, "finance_approved_at", null,
                "management_approved_by", null, "management_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "PAYROLL", "__id", 202L, "id", 202L, "adjustment_no", "PA-202",
                "employee_id", 8L, "employee_no", "E-DEMO-X", "applicant", "张磊", "reason", "奖金",
                "amount", 800, "status", "PENDING_DIRECT_MANAGER", "submitted_at", "2026-12-09 08:00:00",
                "direct_approver_employee_id", 9L, "direct_approver_name", "刘建国",
                "direct_approved_by", null, "direct_approved_at", null,
                "dept_approver_employee_id", 3L, "dept_approver_name", "李明",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null,
                "management_approved_by", null, "management_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "RATING", "__id", 301L, "id", 301L, "rep_id", 8L, "applicant", "张磊",
                "reason", "评级调整", "status", "PENDING_FINANCE", "submitted_at", "2026-12-08 08:00:00",
                "created_by", "李明", "created_by_user_id", 1L, "created_by_name", "李明",
                "dept_approved_by", "李明", "dept_approved_at", "2026-12-08 09:00:00",
                "finance_approved_by", null, "finance_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "RATING", "__id", 302L, "id", 302L, "rep_id", 8L, "applicant", "张磊",
                "reason", "评级调整", "status", "PENDING_DEPT", "submitted_at", "2026-12-08 07:00:00",
                "created_by", "陈静", "created_by_user_id", 20L, "created_by_name", "陈静（财务经理）",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.rows.add(map("__source", "EXPENSE", "__id", 702L, "id", 702L, "expense_no", "EXP-702",
                "department_code", "FIN", "category", "TRAVEL", "amount", 500, "submitted_at", "2026-12-04",
                "applicant", "张磊", "status", "PENDING", "approved_by", null, "approved_at", null,
                "reject_reason", null));
        b.rows.add(map("__source", "PAYROLL_BATCH", "__id", 802L, "id", 802L, "batch_no", "PAYB-802",
                "period_month", "2026-12", "total_amount", 10000, "line_count", 9,
                "applicant", "陈静", "status", "PENDING_FINANCE", "submitted_at", "2026-12-03 08:00:00",
                "finance_approved_by", null, "finance_approved_at", null, "reject_reason", null));
        b.sources();
        ApprovalCenterService service = new ApprovalCenterService(jdbc);
        List<Map<String, Object>> rows = service.allForRole("FINANCE", 20L, null, null, null);
        Map<Long, Boolean> byId = new HashMap<>();
        for (Map<String, Object> r : rows) {
            byId.put((Long) r.get("sourceId"), (Boolean) r.get("canApprove"));
        }
        assertEquals(Boolean.TRUE, byId.get(201L), "财务节点应由 FINANCE 审批");
        assertEquals(Boolean.FALSE, byId.get(202L), "直属上级节点 FINANCE 不可审批");
        assertEquals(Boolean.TRUE, byId.get(301L), "评级财务节点应由 FINANCE 审批");
        assertEquals(Boolean.FALSE, byId.get(302L), "评级部门节点 FINANCE 不可审批（非预期审批人）");
        assertEquals(Boolean.TRUE, byId.get(702L));
        assertEquals(Boolean.TRUE, byId.get(802L));

        List<Map<String, Object>> perfView = service.allForRole("FINANCE", 20L, "performance", null, null);
        assertTrue(perfView.stream().allMatch(r -> "PERFORMANCE".equals(r.get("category"))));
        assertEquals(2, perfView.size());

        List<Map<String, Object>> financeView = service.allForRole("FINANCE", 20L, "finance", null, null);
        assertTrue(financeView.stream().allMatch(r -> "FINANCE".equals(r.get("category"))));
        assertEquals(4, financeView.size());

        List<Map<String, Object>> pendingPayroll = service.allForRole("FINANCE", 20L, "finance",
                "PAYROLL", "PENDING_DIRECT_MANAGER");
        assertEquals(1, pendingPayroll.size());
        assertEquals(202L, pendingPayroll.get(0).get("sourceId"));
    }

    @Test
    @DisplayName("评级创建人不能审批自己的申请：即使是 ADMIN，canApprove 也为 false")
    void creatorCannotApproveOwnRatingEvenAsAdmin() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Builder b = new Builder(jdbc);
        b.actorEmployee = map("id", 1L, "name", "陈静", "user_id", 20L);
        baseActor(b);
        b.rows.add(map("__source", "RATING", "__id", 310L, "id", 310L, "rep_id", 8L, "applicant", "张磊",
                "reason", "评级调整", "status", "PENDING_DEPT", "submitted_at", "2026-12-08 08:00:00",
                "created_by", "陈静", "created_by_user_id", 20L, "created_by_name", "陈静（财务经理）",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null,
                "reject_reason", null, "rejected_by", null, "rejected_at", null));
        b.sources();
        ApprovalCenterService service = new ApprovalCenterService(jdbc);
        List<Map<String, Object>> rows = service.allForRole("ADMIN", 20L, null, null, null);
        assertEquals(1, rows.size());
        assertEquals(Boolean.FALSE, rows.get(0).get("canApprove"));
    }
}
