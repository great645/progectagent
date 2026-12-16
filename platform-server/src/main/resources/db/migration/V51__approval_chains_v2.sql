-- V51 审批链 v2：
-- 1) 工资调整由“直属上级 -> 部门主管 -> 财务主管”三级动态链审批，新增预期审批人与逐级审批字段；
-- 2) 状态机新增 PENDING_DIRECT_MANAGER / PENDING_DEPT_MANAGER，保留旧 PENDING_MANAGEMENT 兼容历史单据；
-- 3) 仅新增字段/约束，不修改 V1-V50，语句可重复执行。
ALTER TABLE fin.payroll_adjustment
    ADD COLUMN IF NOT EXISTS direct_approver_employee_id BIGINT,
    ADD COLUMN IF NOT EXISTS direct_approver_name VARCHAR(80),
    ADD COLUMN IF NOT EXISTS direct_approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS direct_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS direct_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS dept_approver_employee_id BIGINT,
    ADD COLUMN IF NOT EXISTS dept_approver_name VARCHAR(80),
    ADD COLUMN IF NOT EXISTS dept_approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS dept_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS dept_approved_at TIMESTAMP;

ALTER TABLE fin.payroll_adjustment
    DROP CONSTRAINT IF EXISTS chk_payroll_adjustment_status;

ALTER TABLE fin.payroll_adjustment
    ADD CONSTRAINT chk_payroll_adjustment_status CHECK (status::text = ANY (ARRAY[
        'DRAFT'::character varying,
        'PENDING'::character varying,
        'PENDING_DIRECT_MANAGER'::character varying,
        'PENDING_DEPT_MANAGER'::character varying,
        'PENDING_FINANCE'::character varying,
        'PENDING_MANAGEMENT'::character varying,
        'APPROVED'::character varying,
        'REJECTED'::character varying,
        'CANCELLED'::character varying
    ]::text[]));

CREATE INDEX IF NOT EXISTS idx_payroll_adjustment_status
    ON fin.payroll_adjustment (status);
