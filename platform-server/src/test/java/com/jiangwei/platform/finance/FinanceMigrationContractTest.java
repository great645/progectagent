package com.jiangwei.platform.finance;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 迁移契约测试：锁定 WP1.4/1.5/1.6 必需的唯一约束、序列、状态与种子清理，防止后续迁移误删。
 */
class FinanceMigrationContractTest {

    private String read(String resource) throws Exception {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "missing resource " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void v40EnforcesSinglePayrollLedgerSourceUniquenessAndSequences() throws Exception {
        String sql = read("db/migration/V40__payroll_payment_p0.sql");
        assertTrue(sql.contains("uq_payroll_batch_line_source"));
        assertTrue(sql.contains("ON fin.payroll_batch_line (source_type, source_id)"));
        assertTrue(sql.contains("fin.payroll_adjustment_no_seq"));
        assertTrue(sql.contains("fin.payroll_batch_no_seq"));
        assertTrue(sql.contains("chk_payroll_adjustment_direction"));
        assertTrue(sql.contains("chk_payroll_batch_status"));
        assertTrue(sql.contains("'PAID'"));
        assertTrue(sql.contains("'CANCELLED'"));
        assertTrue(sql.contains("'REJECTED'"));
        assertTrue(sql.contains("'FAILED'"));
        assertTrue(sql.contains("direction = 'DEDUCTION'"));
    }

    @Test
    void v41EnforcesBonusBudgetExpenseUniquesAndCleansFakeAuditSeeds() throws Exception {
        String sql = read("db/migration/V41__bonus_budget_p0.sql");
        assertTrue(sql.contains("uq_monthly_bonus_period_rep"));
        assertTrue(sql.contains("ON perf.monthly_bonus (period_month, rep_id)"));
        assertTrue(sql.contains("uq_annual_bonus_year_rep"));
        assertTrue(sql.contains("ON perf.annual_bonus (year, rep_id)"));
        assertTrue(sql.contains("uq_rating_active_period_rep"));
        assertTrue(sql.contains("uq_budget_proposal_current"));
        assertTrue(sql.contains("uq_fin_expense_source"));
        assertTrue(sql.contains("ON public.fin_expense (source_type, source_id)"));
        assertTrue(sql.contains("uq_payroll_adjustment_source"));
        assertTrue(sql.contains("perf.bonus_clawback_ledger"));
        assertTrue(sql.contains("generate_series(1, 12)"));
        assertTrue(sql.contains("DELETE FROM audit.operation_log"));
        assertTrue(sql.contains("'EXP-2026-SALARY'"));
        assertTrue(sql.contains("'EXP-2026-BONUS'"));
        assertTrue(sql.contains("'PA-2026-11-001'"));
        assertTrue(sql.contains("'E-SALES-05'"));
    }

    @Test
    void v45AddsDepartmentBonusApprovalAndPayrollLinkColumns() throws Exception {
        String sql = read("db/migration/V45__department_bonus_closure.sql");
        assertTrue(sql.contains("ALTER TABLE perf.department_bonus"));
        assertTrue(sql.contains("approved_by_user_id"));
        assertTrue(sql.contains("rejected_by_user_id"));
        assertTrue(sql.contains("payroll_adjustment_id"));
        assertTrue(sql.contains("chk_department_bonus_status"));
        assertTrue(sql.contains("'PENDING_FINANCE'"));
        assertTrue(sql.contains("'PENDING_PAYROLL'"));
        assertTrue(sql.contains("'APPROVED'"));
        assertTrue(sql.contains("idx_department_bonus_status"));
    }

    @Test
    void v48AddsApThreeWayMatchPaymentsBatchLinksAndReturnCreditNotes() throws Exception {
        String sql = read("db/migration/V48__finance_supply_chain_closure.sql");
        assertTrue(sql.contains("ALTER TABLE fin.ap_payable"));
        assertTrue(sql.contains("grn_line_id"));
        assertTrue(sql.contains("match_status"));
        assertTrue(sql.contains("chk_ap_payable_match_status"));
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS fin.ap_payment"));
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS fin.credit_note"));
        assertTrue(sql.contains("fin.credit_note_no_seq"));
        assertTrue(sql.contains("fin.ap_payment_no_seq"));
        assertTrue(sql.contains("uq_clawback_ledger_source"));
        assertTrue(sql.contains("uq_ap_payable_grn_line"));
        assertTrue(sql.contains("SET invoice_id = i.id"));
        assertTrue(sql.contains("SET outbound_delivery_id = d.id"));
        assertTrue(sql.contains("'AP-GRN-' || rl.id"));
    }

    @Test
    void v51AddsPayrollApprovalChainColumnsAndStatuses() throws Exception {
        String sql = read("db/migration/V51__approval_chains_v2.sql");
        assertTrue(sql.contains("direct_approver_employee_id"));
        assertTrue(sql.contains("direct_approver_name"));
        assertTrue(sql.contains("direct_approved_by"));
        assertTrue(sql.contains("direct_approved_user_id"));
        assertTrue(sql.contains("direct_approved_at"));
        assertTrue(sql.contains("dept_approver_employee_id"));
        assertTrue(sql.contains("dept_approver_name"));
        assertTrue(sql.contains("dept_approved_by"));
        assertTrue(sql.contains("dept_approved_user_id"));
        assertTrue(sql.contains("dept_approved_at"));
        assertTrue(sql.contains("chk_payroll_adjustment_status"));
        assertTrue(sql.contains("PENDING_DIRECT_MANAGER"));
        assertTrue(sql.contains("PENDING_DEPT_MANAGER"));
        assertTrue(sql.contains("PENDING_FINANCE"));
        assertTrue(sql.contains("PENDING_MANAGEMENT"));
    }

    @Test
    void v52SeedsTwentyEightIdempotentApprovedPayrollDemoRows() throws Exception {
        String sql = read("db/migration/V52__payroll_payment_demo_v2.sql");
        assertTrue(sql.contains("DEMO_PAYROLL_202612"));
        assertTrue(sql.contains("'演示数据'"));
        assertTrue(sql.contains("'PA-DEMO-202612-01'"));
        assertTrue(sql.contains("'PA-DEMO-202612-28'"));
        assertTrue(sql.contains("WHERE a.source_type = 'DEMO_PAYROLL_202612' AND a.source_id = v.source_id"));
        assertTrue(sql.contains("ON CONFLICT (adjustment_no) DO NOTHING"));
        long demoRows = sql.lines().filter(l -> l.contains("'E-DEMO-")).count();
        assertTrue(demoRows >= 24 && demoRows <= 30, "demo rows should be 24-30, was " + demoRows);
    }
}
