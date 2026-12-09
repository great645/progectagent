-- V22 修正绩效目标过于整齐的问题：不同销售代表使用不同目标系数，使达成率/评级有差异
UPDATE perf.sales_target_plan t
SET target_revenue = ROUND(target_revenue * CASE (rep_id % 5)
        WHEN 0 THEN 1.00
        WHEN 1 THEN 1.15
        WHEN 2 THEN 0.92
        WHEN 3 THEN 1.25
        ELSE 1.05 END, 2),
    target_profit = ROUND(target_profit * CASE (rep_id % 5)
        WHEN 0 THEN 1.00
        WHEN 1 THEN 1.15
        WHEN 2 THEN 0.92
        WHEN 3 THEN 1.25
        ELSE 1.05 END, 2),
    target_collection = ROUND(target_collection * CASE (rep_id % 5)
        WHEN 0 THEN 1.00
        WHEN 1 THEN 1.15
        WHEN 2 THEN 0.92
        WHEN 3 THEN 1.25
        ELSE 1.05 END, 2)
WHERE to_char(period_month, 'YYYY-MM') = '2026-11';

-- 让工资调整单与绩效奖金示例对齐（张磊，rep_id=8，奖金按规则试算约 500 元）
INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, hire_date, status)
SELECT 'E-SALES-05', '张磊', u.id, 1, 3, d.id, 6, 1, DATE '2022-07-01', 'ACTIVE'
FROM public.sys_user u LEFT JOIN public.md_department d ON d.code = 'SLS'
WHERE u.username = 'zhanglei'
  AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.employee_no = 'E-SALES-05');

UPDATE fin.payroll_adjustment
SET employee_id = (SELECT id FROM org.employee WHERE employee_no = 'E-SALES-05'),
    rep_id = 8,
    amount = 500,
    reason = '2026-11 销售绩效奖金试算（张磊，待财务复核）'
WHERE adjustment_no = 'PA-2026-11-001';

UPDATE fin.payment_plan SET total_amount = 500 WHERE plan_no = 'PP-2026-11-001';
UPDATE fin.payment_plan_line SET amount = 500 WHERE plan_id = (SELECT id FROM fin.payment_plan WHERE plan_no = 'PP-2026-11-001');
