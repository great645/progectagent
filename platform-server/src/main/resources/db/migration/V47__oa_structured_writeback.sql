-- V47 WP2.1：OA 结构化申请字段与终审业务回写
-- 1) 晋升/调薪/权限申请的结构化字段
-- 2) 终审回写结果（供 OA 列表/审批中心展示与审计关联）
-- 3) 员工组织变更历史（晋升回写）
-- 说明：仅新增结构，不改写/物理删除已有审批数据；重复执行安全（幂等）。

ALTER TABLE oa.request
    ADD COLUMN IF NOT EXISTS target_position_id BIGINT,
    ADD COLUMN IF NOT EXISTS target_job_level VARCHAR(20),
    ADD COLUMN IF NOT EXISTS target_amount NUMERIC(14,2),
    ADD COLUMN IF NOT EXISTS adjustment_type VARCHAR(20),
    ADD COLUMN IF NOT EXISTS period_month DATE,
    ADD COLUMN IF NOT EXISTS permission_code VARCHAR(80),
    ADD COLUMN IF NOT EXISTS writeback_type VARCHAR(40),
    ADD COLUMN IF NOT EXISTS writeback_ref_id BIGINT,
    ADD COLUMN IF NOT EXISTS writeback_status VARCHAR(30),
    ADD COLUMN IF NOT EXISTS writeback_detail VARCHAR(500),
    ADD COLUMN IF NOT EXISTS writeback_at TIMESTAMP;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'chk_oa_target_amount' AND conrelid = 'oa.request'::regclass
    ) THEN
        ALTER TABLE oa.request
            ADD CONSTRAINT chk_oa_target_amount CHECK (target_amount IS NULL OR target_amount > 0);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'chk_oa_target_job_level' AND conrelid = 'oa.request'::regclass
    ) THEN
        ALTER TABLE oa.request
            ADD CONSTRAINT chk_oa_target_job_level
                CHECK (target_job_level IS NULL OR target_job_level IN ('P4', 'P5', 'P6', 'P7', 'P8', 'P9'));
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'chk_oa_adjustment_type' AND conrelid = 'oa.request'::regclass
    ) THEN
        ALTER TABLE oa.request
            ADD CONSTRAINT chk_oa_adjustment_type
                CHECK (adjustment_type IS NULL OR adjustment_type IN ('BONUS', 'SALARY', 'CLAWBACK', 'DEDUCTION'));
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'chk_oa_permission_code' AND conrelid = 'oa.request'::regclass
    ) THEN
        ALTER TABLE oa.request
            ADD CONSTRAINT chk_oa_permission_code
                CHECK (permission_code IS NULL OR char_length(permission_code) BETWEEN 2 AND 80);
    END IF;
END $$;

-- 晋升等组织变更历史（before/after 可追溯；按来源单幂等）
CREATE TABLE IF NOT EXISTS org.employee_change (
    id BIGSERIAL PRIMARY KEY,
    employee_id BIGINT NOT NULL REFERENCES org.employee(id),
    change_type VARCHAR(30) NOT NULL,
    before_position_id BIGINT,
    after_position_id BIGINT,
    before_job_level VARCHAR(20),
    after_job_level VARCHAR(20),
    before_manager_id BIGINT,
    after_manager_id BIGINT,
    source_type VARCHAR(30),
    source_id BIGINT,
    reason VARCHAR(500),
    operator_user_id BIGINT,
    operator_name VARCHAR(80),
    created_at TIMESTAMP DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_employee_change_employee
    ON org.employee_change (employee_id, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_employee_change_source
    ON org.employee_change (change_type, source_type, source_id)
    WHERE source_type IS NOT NULL AND source_id IS NOT NULL;

-- 旧演示权限申请补齐权限码（仅补空值，不覆盖用户提交的权限码）
UPDATE oa.request
SET permission_code = 'SC_COST_VIEW'
WHERE request_no = 'OA-2026-002' AND permission_code IS NULL;

UPDATE oa.request
SET permission_code = 'FIN_VOUCHER_EXPORT'
WHERE request_no = 'OA-2026-004' AND permission_code IS NULL;
