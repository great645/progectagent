-- V40 WP1.4 工资支付 P0：单一支付账本、来源唯一、扣款方向、真实审批人、编号序列、数据修复
-- 说明：fin.payment_plan 自本版本起停止新写入，历史数据只读兼容。

-- 1) 调整单字段：方向 / 真实审批人 / 驳回取消 / 创建人
ALTER TABLE fin.payroll_adjustment
    ADD COLUMN IF NOT EXISTS direction VARCHAR(10) NOT NULL DEFAULT 'INCOME',
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS created_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS finance_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS management_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS cancelled_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS cancel_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

-- 2) 支付批次字段：真实审批人 / 驳回取消 / 发放回执 / 失败
ALTER TABLE fin.payroll_batch
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS created_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS submitted_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS finance_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS cancelled_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS cancel_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS dispatched_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS dispatched_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS paid_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS paid_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS failed_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS failed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

-- 3) 批次明细：科目快照（SALARY/BONUS），用于财务批准时幂等入账
ALTER TABLE fin.payroll_batch_line
    ADD COLUMN IF NOT EXISTS category VARCHAR(30);

-- 4) 负金额/扣款方向归一：amount 存正数金额，direction 表方向
UPDATE fin.payroll_adjustment
SET direction = 'DEDUCTION'
WHERE amount < 0 AND direction = 'INCOME';
UPDATE fin.payroll_adjustment
SET amount = ABS(amount)
WHERE amount < 0;
UPDATE fin.payroll_adjustment
SET direction = 'DEDUCTION'
WHERE adjustment_type IN ('CLAWBACK', 'DEDUCTION', 'RECOVERY') AND direction <> 'DEDUCTION';

-- 5) 约束：金额/方向/状态白名单（历史脏数据先清理后再加）
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'chk_payroll_adjustment_amount'
                     AND conrelid = 'fin.payroll_adjustment'::regclass) THEN
        ALTER TABLE fin.payroll_adjustment
            ADD CONSTRAINT chk_payroll_adjustment_amount CHECK (amount > 0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'chk_payroll_adjustment_direction'
                     AND conrelid = 'fin.payroll_adjustment'::regclass) THEN
        ALTER TABLE fin.payroll_adjustment
            ADD CONSTRAINT chk_payroll_adjustment_direction CHECK (direction IN ('INCOME', 'DEDUCTION'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'chk_payroll_adjustment_status'
                     AND conrelid = 'fin.payroll_adjustment'::regclass) THEN
        ALTER TABLE fin.payroll_adjustment
            ADD CONSTRAINT chk_payroll_adjustment_status
                CHECK (status IN ('DRAFT', 'PENDING', 'PENDING_FINANCE', 'PENDING_MANAGEMENT',
                                  'APPROVED', 'REJECTED', 'CANCELLED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'chk_payroll_batch_status'
                     AND conrelid = 'fin.payroll_batch'::regclass) THEN
        ALTER TABLE fin.payroll_batch
            ADD CONSTRAINT chk_payroll_batch_status
                CHECK (status IN ('DRAFT', 'PENDING_FINANCE', 'APPROVED', 'DISPATCHED', 'PAID',
                                  'REJECTED', 'CANCELLED', 'FAILED'));
    END IF;
END $$;

-- 6) 编号改为数据库序列，格式 PA-YYYYMM-000001 / PAYB-YYYYMM-000001，避免 currentTimeMillis 碰撞
CREATE SEQUENCE IF NOT EXISTS fin.payroll_adjustment_no_seq START WITH 10001;
CREATE SEQUENCE IF NOT EXISTS fin.payroll_batch_no_seq START WITH 10001;

-- 7) rep_id 统一按 employee_id -> org.employee.user_id 映射（修复周涛/周丽错位）
UPDATE fin.payroll_adjustment a
SET rep_id = e.user_id
FROM org.employee e
WHERE e.id = a.employee_id;

-- 8) 旧审批人常量替换为演示真实姓名
UPDATE fin.payroll_adjustment SET finance_approved_by = '陈静'
WHERE finance_approved_by IN ('finance', '财务主管');
UPDATE fin.payroll_adjustment SET management_approved_by = '刘建国'
WHERE management_approved_by IN ('management', '管理层');
UPDATE fin.payroll_batch SET finance_approved_by = '陈静'
WHERE finance_approved_by IN ('finance', '财务主管');
UPDATE fin.payroll_batch SET submitted_by = '陈静'
WHERE submitted_by IN ('finance', '财务主管');

-- 9) 批次明细来源唯一：先清理历史重复，再建唯一索引
DELETE FROM fin.payroll_batch_line a
USING fin.payroll_batch_line b
WHERE a.source_type = b.source_type
  AND a.source_id = b.source_id
  AND a.source_id IS NOT NULL
  AND a.id > b.id;

CREATE UNIQUE INDEX IF NOT EXISTS uq_payroll_batch_line_source
    ON fin.payroll_batch_line (source_type, source_id);
CREATE INDEX IF NOT EXISTS idx_payroll_batch_line_batch
    ON fin.payroll_batch_line (batch_id);
CREATE INDEX IF NOT EXISTS idx_payroll_adjustment_period
    ON fin.payroll_adjustment (period_month);

-- 10) 批次明细金额按方向对齐、补科目快照
UPDATE fin.payroll_batch_line l
SET amount = CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END
FROM fin.payroll_adjustment a
WHERE l.source_type = 'ADJUSTMENT' AND l.source_id = a.id;

UPDATE fin.payroll_batch_line l
SET category = CASE WHEN a.adjustment_type = 'BONUS' THEN 'BONUS' ELSE 'SALARY' END
FROM fin.payroll_adjustment a
WHERE l.source_type = 'ADJUSTMENT' AND l.source_id = a.id
  AND (l.category IS NULL OR l.category = '');

-- 11) 历史只读 payment_plan 明细金额按方向对齐，仅做数据修复，不再新增写入
UPDATE fin.payment_plan_line l
SET amount = CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END
FROM fin.payroll_adjustment a
WHERE l.payroll_adjustment_id = a.id;

UPDATE fin.payment_plan p
SET total_amount = s.total
FROM (SELECT plan_id, SUM(amount) AS total FROM fin.payment_plan_line GROUP BY plan_id) s
WHERE p.id = s.plan_id;
