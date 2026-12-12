-- V28 财务与绩效拆分：工资支付批次、绩效评级/月度/年终奖、年度预算、收支口径
ALTER TABLE fin.payroll_adjustment
    ADD COLUMN IF NOT EXISTS finance_approved_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS finance_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS management_approved_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS management_approved_at TIMESTAMP;

CREATE TABLE IF NOT EXISTS fin.payroll_batch (
    id BIGSERIAL PRIMARY KEY,
    batch_no VARCHAR(50) NOT NULL UNIQUE,
    period_month DATE NOT NULL,
    total_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    line_count INT NOT NULL DEFAULT 0,
    status VARCHAR(30) NOT NULL DEFAULT 'DRAFT',
    submitted_by VARCHAR(50),
    submitted_at TIMESTAMP,
    finance_approved_by VARCHAR(50),
    finance_approved_at TIMESTAMP,
    dispatched_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS fin.payroll_batch_line (
    id BIGSERIAL PRIMARY KEY,
    batch_id BIGINT NOT NULL REFERENCES fin.payroll_batch(id),
    employee_id BIGINT REFERENCES org.employee(id),
    rep_id BIGINT,
    region_id BIGINT,
    department_id BIGINT,
    amount NUMERIC(14,2) NOT NULL,
    payee VARCHAR(80),
    source_type VARCHAR(30) NOT NULL,
    source_id BIGINT,
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS perf.rating_adjustment (
    id BIGSERIAL PRIMARY KEY,
    rep_id BIGINT NOT NULL,
    period_month DATE NOT NULL,
    old_grade VARCHAR(2),
    new_grade VARCHAR(2) NOT NULL,
    reason VARCHAR(300),
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_DEPT',
    dept_approved_by VARCHAR(50),
    dept_approved_at TIMESTAMP,
    finance_approved_by VARCHAR(50),
    finance_approved_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS perf.monthly_bonus (
    id BIGSERIAL PRIMARY KEY,
    period_month DATE NOT NULL,
    rep_id BIGINT NOT NULL,
    sales_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    collection_rate NUMERIC(6,2),
    gross_margin NUMERIC(6,2),
    grade VARCHAR(2),
    base_rate NUMERIC(6,4),
    collection_factor NUMERIC(6,4),
    grade_factor NUMERIC(6,4),
    bonus_amount NUMERIC(14,2),
    status VARCHAR(30) DEFAULT 'CALCULATED',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS perf.annual_bonus (
    id BIGSERIAL PRIMARY KEY,
    year INT NOT NULL,
    rep_id BIGINT NOT NULL,
    sales_amount NUMERIC(14,2),
    gross_profit NUMERIC(14,2),
    annual_grade VARCHAR(2),
    months INT DEFAULT 12,
    sales_rate NUMERIC(6,4) DEFAULT 0.0020,
    profit_rate NUMERIC(6,4) DEFAULT 0.0100,
    amount NUMERIC(14,2),
    dept_status VARCHAR(30) DEFAULT 'PENDING',
    finance_status VARCHAR(30) DEFAULT 'PENDING',
    management_status VARCHAR(30) DEFAULT 'PENDING',
    status VARCHAR(30) DEFAULT 'PENDING_DEPT',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS fin.budget_proposal (
    id BIGSERIAL PRIMARY KEY,
    budget_year INT NOT NULL,
    prior_net_profit NUMERIC(14,2) NOT NULL DEFAULT 0,
    prior_revenue NUMERIC(14,2) NOT NULL DEFAULT 0,
    proposed_budget NUMERIC(14,2) NOT NULL,
    formula VARCHAR(300),
    status VARCHAR(30) DEFAULT 'PENDING_FINANCE',
    finance_approved_by VARCHAR(50),
    management_approved_by VARCHAR(50),
    shareholder_ceo_approved_by VARCHAR(50),
    created_by VARCHAR(50),
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS fin.budget_proposal_line (
    id BIGSERIAL PRIMARY KEY,
    proposal_id BIGINT NOT NULL REFERENCES fin.budget_proposal(id),
    department_code VARCHAR(20),
    category VARCHAR(30),
    amount NUMERIC(14,2) NOT NULL,
    basis VARCHAR(300)
);

CREATE INDEX IF NOT EXISTS idx_payroll_batch_period ON fin.payroll_batch(period_month);
CREATE INDEX IF NOT EXISTS idx_rating_period ON perf.rating_adjustment(period_month);
CREATE INDEX IF NOT EXISTS idx_annual_year ON perf.annual_bonus(year);
CREATE INDEX IF NOT EXISTS idx_budget_year ON fin.budget_proposal(budget_year);

-- 收支口径演示：工资/奖金/研发/所得税与其他费用分开
INSERT INTO public.fin_expense (expense_no, department_code, category, amount, expense_date, status, submitted_by)
VALUES
('EXP-2026-SALARY', 'ALL', 'SALARY', 280000, DATE '2026-12-05', 'APPROVED', '陈静'),
('EXP-2026-BONUS', 'SLS', 'BONUS', 40000, DATE '2026-12-06', 'APPROVED', '陈静'),
('EXP-2026-RND', 'RND', 'RND', 300000, DATE '2026-12-07', 'APPROVED', '陈静'),
('EXP-2026-TAX', 'FIN', 'INCOME_TAX', 120000, DATE '2026-12-08', 'APPROVED', '陈静')
ON CONFLICT (expense_no) DO NOTHING;

-- 绩效评级调整演示：先部门主管，再财务主管
INSERT INTO perf.rating_adjustment (rep_id, period_month, old_grade, new_grade, reason, status)
SELECT 8, DATE '2026-11-01', 'B', 'A', '2026-11 重点医院覆盖和回款改善，部门申请上调评级', 'PENDING_DEPT'
WHERE NOT EXISTS (
    SELECT 1 FROM perf.rating_adjustment
    WHERE rep_id = 8 AND to_char(period_month, 'YYYY-MM') = '2026-11'
);
