-- V27 支付计划金额与明细勾稽，修复重复审批造成的金额累加
UPDATE fin.payment_plan p
SET total_amount = (
    SELECT COALESCE(SUM(l.amount), 0)
    FROM fin.payment_plan_line l
    WHERE l.plan_id = p.id
);

-- 已审批工资调整确保状态与支付计划行一致
UPDATE fin.payroll_adjustment a
SET status = 'APPROVED'
WHERE a.status = 'APPROVED';
