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
}
