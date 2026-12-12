-- V29 工资支付演示：保留一条已审批但尚未进入支付批次的调整单
INSERT INTO fin.payroll_adjustment
(adjustment_no, employee_id, rep_id, period_month, adjustment_type, amount, reason, status,
 finance_approved_by, finance_approved_at, management_approved_by, management_approved_at)
SELECT 'PA-2026-11-002', e.id, 9, DATE '2026-11-01', 'SALARY', 800,
       '2026-11 销售支持岗位工资补发（已走完财务/管理层审批，待支付）', 'APPROVED',
       'finance', now(), 'management', now()
FROM org.employee e
WHERE e.employee_no = 'E-SALES-03'
  AND NOT EXISTS (SELECT 1 FROM fin.payroll_adjustment a WHERE a.adjustment_no = 'PA-2026-11-002');
