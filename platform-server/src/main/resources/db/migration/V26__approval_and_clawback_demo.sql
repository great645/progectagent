-- V26 审批流与跨期奖金追回台账演示
ALTER TABLE public.biz_approval
    ADD COLUMN IF NOT EXISTS biz_type VARCHAR(30),
    ADD COLUMN IF NOT EXISTS biz_id BIGINT,
    ADD COLUMN IF NOT EXISTS current_step INT DEFAULT 1,
    ADD COLUMN IF NOT EXISTS total_steps INT DEFAULT 1,
    ADD COLUMN IF NOT EXISTS snapshot_json JSONB;

INSERT INTO public.biz_approval
(approval_no, type, title, applicant, department_code, amount, status, priority, submitted_at,
 biz_type, biz_id, current_step, total_steps)
SELECT 'AP-PAYROLL-2026-11-001', 'PAYROLL_ADJ', '2026-11 销售奖金工资调整审批', '李明', 'SLS',
       462, 'PENDING', 'NORMAL', now(), 'PAYROLL_ADJ', a.id, 1, 2
FROM fin.payroll_adjustment a
WHERE a.adjustment_no = 'PA-2026-11-001'
  AND NOT EXISTS (SELECT 1 FROM public.biz_approval b WHERE b.approval_no = 'AP-PAYROLL-2026-11-001');

UPDATE fin.payroll_adjustment a
SET approval_id = b.id
FROM public.biz_approval b
WHERE b.approval_no = 'AP-PAYROLL-2026-11-001' AND a.adjustment_no = 'PA-2026-11-001'
  AND a.approval_id IS NULL;

INSERT INTO public.biz_approval_step (approval_id, step_no, step_role, status)
SELECT b.id, 1, 'FINANCE', 'PENDING'
FROM public.biz_approval b
WHERE b.approval_no = 'AP-PAYROLL-2026-11-001'
  AND NOT EXISTS (SELECT 1 FROM public.biz_approval_step s WHERE s.approval_id = b.id AND s.step_no = 1);

INSERT INTO public.biz_approval_step (approval_id, step_no, step_role, status)
SELECT b.id, 2, 'MANAGEMENT', 'PENDING'
FROM public.biz_approval b
WHERE b.approval_no = 'AP-PAYROLL-2026-11-001'
  AND NOT EXISTS (SELECT 1 FROM public.biz_approval_step s WHERE s.approval_id = b.id AND s.step_no = 2);

INSERT INTO perf.bonus_clawback_ledger (rep_id, origin_period, clawback_amount, reason, status)
SELECT 8, DATE '2026-10-01', 120.00, '跨期退货：上期奖金已发，本期发生退货，待下期奖金抵扣', 'PENDING'
WHERE NOT EXISTS (SELECT 1 FROM perf.bonus_clawback_ledger WHERE rep_id = 8 AND origin_period = DATE '2026-10-01');
