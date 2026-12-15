-- V45 Batch2 财务 P1：部门奖金最小闭环（统一公式快照、审批状态、真实审批人、推送工资调整）
ALTER TABLE perf.department_bonus
    ADD COLUMN IF NOT EXISTS formula VARCHAR(300),
    ADD COLUMN IF NOT EXISTS generated_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS created_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS approved_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS rejected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS payroll_adjustment_id BIGINT,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'chk_department_bonus_status'
                     AND conrelid = 'perf.department_bonus'::regclass) THEN
        ALTER TABLE perf.department_bonus
            ADD CONSTRAINT chk_department_bonus_status
                CHECK (status IN ('CALCULATED', 'PENDING_FINANCE', 'APPROVED', 'PENDING_PAYROLL',
                                  'PAID', 'REJECTED', 'CANCELLED'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_department_bonus_status
    ON perf.department_bonus (status, period_month);
