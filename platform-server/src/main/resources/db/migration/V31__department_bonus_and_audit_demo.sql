-- V31 非销售部门绩效奖金 + 操作日志演示
CREATE TABLE IF NOT EXISTS perf.department_bonus (
    id BIGSERIAL PRIMARY KEY,
    period_month DATE NOT NULL,
    department_code VARCHAR(20) NOT NULL,
    department_name VARCHAR(80) NOT NULL,
    employee_name VARCHAR(50),
    kpi_score NUMERIC(6,2),
    coefficient NUMERIC(6,4) DEFAULT 1.0,
    base_amount NUMERIC(14,2),
    amount NUMERIC(14,2),
    status VARCHAR(20) DEFAULT 'CALCULATED',
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO perf.department_bonus
(period_month, department_code, department_name, employee_name, kpi_score, coefficient, base_amount, amount, status)
SELECT DATE '2026-11-01', 'FIN', '财务中心', '陈静', 96, 1.00, 3000, 2880, 'CALCULATED'
WHERE NOT EXISTS (SELECT 1 FROM perf.department_bonus WHERE period_month = DATE '2026-11-01' AND department_code = 'FIN');

INSERT INTO perf.department_bonus
(period_month, department_code, department_name, employee_name, kpi_score, coefficient, base_amount, amount, status)
SELECT DATE '2026-11-01', 'SCM', '供应链中心', '王强', 92, 0.95, 2800, 2450, 'CALCULATED'
WHERE NOT EXISTS (SELECT 1 FROM perf.department_bonus WHERE period_month = DATE '2026-11-01' AND department_code = 'SCM');

INSERT INTO perf.department_bonus
(period_month, department_code, department_name, employee_name, kpi_score, coefficient, base_amount, amount, status)
SELECT DATE '2026-11-01', 'RND', '研发中心', '研发团队', 88, 0.90, 3600, 2851.2, 'CALCULATED'
WHERE NOT EXISTS (SELECT 1 FROM perf.department_bonus WHERE period_month = DATE '2026-11-01' AND department_code = 'RND');

INSERT INTO perf.department_bonus
(period_month, department_code, department_name, employee_name, kpi_score, coefficient, base_amount, amount, status)
SELECT DATE '2026-11-01', 'EXEC', '管理层', '刘建国', 95, 1.00, 5000, 4750, 'CALCULATED'
WHERE NOT EXISTS (SELECT 1 FROM perf.department_bonus WHERE period_month = DATE '2026-11-01' AND department_code = 'EXEC');

CREATE INDEX IF NOT EXISTS idx_department_bonus_period ON perf.department_bonus(period_month);
CREATE INDEX IF NOT EXISTS idx_operation_log_created ON audit.operation_log(created_at);

INSERT INTO audit.operation_log (user_id, username, role, operation, resource, resource_id, detail, trace_id, created_at)
VALUES
(1003, 'admin', 'ADMIN', 'LOGIN', 'auth', NULL, '{"message":"管理员登录系统"}'::jsonb, 'seed-1', now() - interval '2 hour'),
(20, 'finance01', 'FINANCE', 'PAYROLL_APPROVE', 'fin.payroll_adjustment', '1', '{"message":"财务主管审批工资调整 PA-2026-11-001"}'::jsonb, 'seed-2', now() - interval '90 minutes'),
(22, 'manager01', 'MANAGEMENT', 'PAYROLL_MANAGEMENT_APPROVE', 'fin.payroll_adjustment', '1', '{"message":"管理层批准工资调整 PA-2026-11-001"}'::jsonb, 'seed-3', now() - interval '80 minutes'),
(20, 'finance01', 'FINANCE', 'BUDGET_PROPOSE', 'fin.budget_proposal', '1', '{"message":"生成 2027 年度预算建议"}'::jsonb, 'seed-4', now() - interval '60 minutes')
ON CONFLICT DO NOTHING;
