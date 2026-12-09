-- V21 财务与销售绩效演示数据：补充 11 月开票、回款、费用、预算与奖金/工资调整
INSERT INTO public.fin_invoice
(invoice_no, customer_id, drug_id, amount, tax_amount, issue_date, due_date, paid_amount,
 status, cost_amount, region_id, rep_id, profit_center_id, invoice_type)
VALUES
('INV-2026-033', 1, 1, 96000, 12480, DATE '2026-11-15', DATE '2027-01-14', 96000, 'PAID', 57600, 1, 2, 1, 'AR'),
('INV-2026-034', 2, 2, 78000, 10140, DATE '2026-11-16', DATE '2027-01-15', 78000, 'PAID', 46800, 1, 3, 1, 'AR'),
('INV-2026-035', 3, 3, 68000, 8840, DATE '2026-11-17', DATE '2027-01-16', 68000, 'PAID', 40800, 2, 5, 2, 'AR'),
('INV-2026-036', 4, 4, 72000, 9360, DATE '2026-11-18', DATE '2027-01-17', 36000, 'PARTIAL', 43200, 2, 6, 2, 'AR'),
('INV-2026-037', 5, 5, 84000, 10920, DATE '2026-11-19', DATE '2027-01-18', 84000, 'PAID', 50400, 3, 8, 3, 'AR'),
('INV-2026-038', 6, 6, 56000, 7280, DATE '2026-11-20', DATE '2027-01-19', 56000, 'PAID', 33600, 3, 9, 3, 'AR'),
('INV-2026-039', 7, 7, 62000, 8060, DATE '2026-11-21', DATE '2027-01-20', 62000, 'PAID', 37200, 4, 11, 4, 'AR'),
('INV-2026-040', 8, 8, 48000, 6240, DATE '2026-11-22', DATE '2027-01-21', 24000, 'PARTIAL', 28800, 4, 12, 4, 'AR')
ON CONFLICT (invoice_no) DO NOTHING;

INSERT INTO public.fin_expense
(expense_no, department_code, category, amount, expense_date, status, submitted_by)
VALUES
('EXP-2026-101', 'SLS', 'ACADEMIC', 32000, DATE '2026-11-08', 'APPROVED', '李明'),
('EXP-2026-102', 'SLS', 'TRAVEL', 18000, DATE '2026-11-12', 'APPROVED', '陈强'),
('EXP-2026-103', 'SCM', 'LOGISTICS', 26000, DATE '2026-11-15', 'APPROVED', '王强'),
('EXP-2026-104', 'FIN', 'OFFICE', 12000, DATE '2026-11-20', 'APPROVED', '陈静')
ON CONFLICT (expense_no) DO NOTHING;

INSERT INTO public.fin_budget (department_code, period_month, category, budget_amount)
VALUES
('SLS', DATE '2026-11-01', 'ACADEMIC', 60000),
('SLS', DATE '2026-11-01', 'TRAVEL', 30000),
('SCM', DATE '2026-11-01', 'LOGISTICS', 50000),
('FIN', DATE '2026-11-01', 'OFFICE', 20000)
ON CONFLICT (department_code, period_month, category) DO NOTHING;

-- 工资调整/支付计划演示：来源于绩效奖金，但保留审批中状态，不伪造已支付
INSERT INTO fin.payroll_adjustment
(adjustment_no, employee_id, rep_id, period_month, adjustment_type, amount, reason, status)
SELECT 'PA-2026-11-001', e.id, 8, DATE '2026-11-01', 'BONUS', 16800,
       '2026-11 销售绩效奖金（绩效评级 A，回款/毛利达标，待财务复核）', 'PENDING'
FROM org.employee e WHERE e.employee_no = 'E-SALES-01'
  AND NOT EXISTS (SELECT 1 FROM fin.payroll_adjustment a WHERE a.adjustment_no = 'PA-2026-11-001');

INSERT INTO fin.payment_plan (plan_no, plan_month, total_amount, status)
SELECT 'PP-2026-11-001', DATE '2026-11-01', 16800, 'PENDING'
WHERE NOT EXISTS (SELECT 1 FROM fin.payment_plan WHERE plan_no = 'PP-2026-11-001');

INSERT INTO fin.payment_plan_line (plan_id, payroll_adjustment_id, amount, payee, status)
SELECT p.id, a.id, a.amount, '李明', 'PENDING'
FROM fin.payment_plan p, fin.payroll_adjustment a
WHERE p.plan_no = 'PP-2026-11-001' AND a.adjustment_no = 'PA-2026-11-001'
  AND NOT EXISTS (SELECT 1 FROM fin.payment_plan_line l WHERE l.plan_id = p.id AND l.payroll_adjustment_id = a.id);

-- 重新生成 11 月绩效目标：按实际开票收入上浮 10%，不再只有一名销售
DELETE FROM perf.sales_target_plan WHERE to_char(period_month, 'YYYY-MM') = '2026-11';

INSERT INTO perf.sales_target_plan
(period_month, region_id, rep_id, target_revenue, target_profit, target_collection)
SELECT DATE '2026-11-01', region_id, rep_id,
       ROUND(SUM(amount) * 1.10, 2),
       ROUND(SUM(cost_amount) * 1.12, 2),
       ROUND(SUM(amount) * 0.85, 2)
FROM public.fin_invoice
WHERE to_char(issue_date, 'YYYY-MM') = '2026-11' AND rep_id IS NOT NULL
GROUP BY region_id, rep_id;
