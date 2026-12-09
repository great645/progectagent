-- V23 工资调整示例与当前奖金试算对齐（张磊 2026-11 奖金 462 元）
UPDATE fin.payroll_adjustment SET amount = 462 WHERE adjustment_no = 'PA-2026-11-001';
UPDATE fin.payment_plan SET total_amount = 462 WHERE plan_no = 'PP-2026-11-001';
UPDATE fin.payment_plan_line SET amount = 462
WHERE plan_id = (SELECT id FROM fin.payment_plan WHERE plan_no = 'PP-2026-11-001');
