-- V20 财务中心与 ToB 销售绩效：业财指标、绩效评分、奖金与工资调整基础

ALTER TABLE public.fin_invoice
    ADD COLUMN IF NOT EXISTS cost_amount NUMERIC(14,2) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS sales_order_id BIGINT,
    ADD COLUMN IF NOT EXISTS outbound_delivery_id BIGINT,
    ADD COLUMN IF NOT EXISTS rep_id BIGINT,
    ADD COLUMN IF NOT EXISTS region_id BIGINT,
    ADD COLUMN IF NOT EXISTS profit_center_id BIGINT,
    ADD COLUMN IF NOT EXISTS invoice_type VARCHAR(20) DEFAULT 'AR';

CREATE SCHEMA IF NOT EXISTS fin;
CREATE SCHEMA IF NOT EXISTS perf;

CREATE TABLE IF NOT EXISTS fin.ap_payable (
    id BIGSERIAL PRIMARY KEY,
    payable_no VARCHAR(50) NOT NULL UNIQUE,
    supplier_id BIGINT REFERENCES public.md_supplier(id),
    purchase_order_id BIGINT REFERENCES public.sc_purchase_order(id),
    invoice_no VARCHAR(50),
    amount NUMERIC(14,2) NOT NULL,
    paid_amount NUMERIC(14,2) DEFAULT 0,
    due_date DATE,
    status VARCHAR(20) DEFAULT 'OPEN',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS fin.responsibility_center (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    center_type VARCHAR(20) NOT NULL,
    department_id BIGINT REFERENCES public.md_department(id),
    manager VARCHAR(50),
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS fin.payroll_adjustment (
    id BIGSERIAL PRIMARY KEY,
    adjustment_no VARCHAR(50) NOT NULL UNIQUE,
    employee_id BIGINT REFERENCES org.employee(id),
    rep_id BIGINT,
    period_month DATE NOT NULL,
    adjustment_type VARCHAR(30) NOT NULL,
    amount NUMERIC(14,2) NOT NULL,
    reason VARCHAR(300),
    status VARCHAR(20) DEFAULT 'DRAFT',
    approval_id BIGINT REFERENCES public.biz_approval(id),
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS fin.payment_plan (
    id BIGSERIAL PRIMARY KEY,
    plan_no VARCHAR(50) NOT NULL UNIQUE,
    plan_month DATE NOT NULL,
    total_amount NUMERIC(14,2) DEFAULT 0,
    status VARCHAR(20) DEFAULT 'DRAFT',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS fin.payment_plan_line (
    id BIGSERIAL PRIMARY KEY,
    plan_id BIGINT NOT NULL REFERENCES fin.payment_plan(id),
    payroll_adjustment_id BIGINT REFERENCES fin.payroll_adjustment(id),
    payable_id BIGINT REFERENCES fin.ap_payable(id),
    amount NUMERIC(14,2) NOT NULL,
    payee VARCHAR(80),
    status VARCHAR(20) DEFAULT 'PENDING'
);

CREATE TABLE IF NOT EXISTS perf.sales_target_plan (
    id BIGSERIAL PRIMARY KEY,
    period_month DATE NOT NULL,
    region_id BIGINT REFERENCES sales.sales_region(id),
    rep_id BIGINT,
    target_revenue NUMERIC(14,2) NOT NULL DEFAULT 0,
    target_profit NUMERIC(14,2) NOT NULL DEFAULT 0,
    target_collection NUMERIC(14,2) NOT NULL DEFAULT 0,
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS perf.eval_scheme (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    sales_weight NUMERIC(5,2) DEFAULT 40,
    collection_weight NUMERIC(5,2) DEFAULT 30,
    profit_weight NUMERIC(5,2) DEFAULT 20,
    compliance_weight NUMERIC(5,2) DEFAULT 10,
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS perf.scorecard (
    id BIGSERIAL PRIMARY KEY,
    period_month DATE NOT NULL,
    rep_id BIGINT,
    region_id BIGINT,
    sales_amount NUMERIC(14,2),
    target_amount NUMERIC(14,2),
    achievement_rate NUMERIC(6,2),
    collection_rate NUMERIC(6,2),
    gross_margin NUMERIC(6,2),
    score NUMERIC(6,2),
    grade VARCHAR(2),
    status VARCHAR(20) DEFAULT 'DRAFT'
);

CREATE TABLE IF NOT EXISTS perf.bonus_rule (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    base_rate NUMERIC(6,4) DEFAULT 0.005,
    collection_threshold NUMERIC(6,2) DEFAULT 80,
    gross_margin_floor NUMERIC(6,2) DEFAULT 30,
    team_rate NUMERIC(6,4) DEFAULT 0.001,
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS perf.bonus_detail (
    id BIGSERIAL PRIMARY KEY,
    period_month DATE NOT NULL,
    rep_id BIGINT,
    rule_id BIGINT REFERENCES perf.bonus_rule(id),
    sales_amount NUMERIC(14,2),
    bonus_amount NUMERIC(14,2),
    status VARCHAR(20) DEFAULT 'CALCULATED',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS perf.bonus_clawback_ledger (
    id BIGSERIAL PRIMARY KEY,
    rep_id BIGINT,
    origin_period DATE,
    clawback_amount NUMERIC(14,2) NOT NULL,
    reason VARCHAR(300),
    status VARCHAR(20) DEFAULT 'PENDING',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sales.customer_assignment (
    id BIGSERIAL PRIMARY KEY,
    customer_id BIGINT REFERENCES public.md_customer(id),
    rep_id BIGINT,
    region_id BIGINT REFERENCES sales.sales_region(id),
    assignment_role VARCHAR(20) DEFAULT 'OWNER',
    split_ratio NUMERIC(5,2) DEFAULT 100,
    effective_from DATE NOT NULL,
    effective_to DATE
);

-- 发票补业财字段：按客户 region 映射销售大区；按客户和区域分配销售代表
UPDATE public.fin_invoice fi
SET region_id = CASE c.region
        WHEN '华东' THEN 1 WHEN '华南' THEN 2 WHEN '华北' THEN 3 WHEN '西南' THEN 4 ELSE 1 END
FROM public.md_customer c
WHERE c.id = fi.customer_id AND fi.region_id IS NULL;

UPDATE public.fin_invoice
SET rep_id = ((COALESCE(region_id, 1) - 1) * 3) + (customer_id % 3) + 1
WHERE rep_id IS NULL;

UPDATE public.fin_invoice
SET cost_amount = ROUND(amount * 0.6, 2)
WHERE cost_amount IS NULL OR cost_amount = 0;

UPDATE public.fin_invoice
SET profit_center_id = region_id
WHERE profit_center_id IS NULL;

-- 11 月目标：以实际开票收入为基数上浮 10%，保证绩效不是无根据的随机数
INSERT INTO perf.sales_target_plan
(period_month, region_id, rep_id, target_revenue, target_profit, target_collection)
SELECT DATE '2026-11-01', region_id, rep_id,
       ROUND(SUM(amount) * 1.10, 2),
       ROUND(SUM(cost_amount) * 1.12, 2),
       ROUND(SUM(amount) * 0.85, 2)
FROM public.fin_invoice
WHERE issue_date >= DATE '2026-11-01'
GROUP BY region_id, rep_id
ON CONFLICT DO NOTHING;

INSERT INTO perf.eval_scheme (name, sales_weight, collection_weight, profit_weight, compliance_weight, status)
SELECT '2026 年 ToB 销售绩效方案', 40, 30, 20, 10, 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM perf.eval_scheme);

INSERT INTO perf.bonus_rule (name, base_rate, collection_threshold, gross_margin_floor, team_rate, status)
SELECT '回款/毛利驱动奖金规则', 0.005, 80, 30, 0.001, 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM perf.bonus_rule);

INSERT INTO fin.responsibility_center (code, name, center_type, department_id, manager)
VALUES
('CC-FIN', '财务共享中心', 'COST_CENTER', (SELECT id FROM public.md_department WHERE code = 'FIN'), '陈静'),
('PC-EAST', '华东销售利润中心', 'PROFIT_CENTER', (SELECT id FROM public.md_department WHERE code = 'SLS'), '李明'),
('PC-SOUTH', '华南销售利润中心', 'PROFIT_CENTER', (SELECT id FROM public.md_department WHERE code = 'SLS'), '陈强'),
('PC-NORTH', '华北销售利润中心', 'PROFIT_CENTER', (SELECT id FROM public.md_department WHERE code = 'SLS'), '孙磊')
ON CONFLICT (code) DO NOTHING;

INSERT INTO fin.ap_payable (payable_no, supplier_id, purchase_order_id, invoice_no, amount, due_date, status)
SELECT 'AP-DEMO-' || po.id, po.supplier_id, po.id, 'SUP-AP-' || po.id, po.quantity * po.unit_cost,
       po.expected_date, CASE WHEN po.status = 'RECEIVED' THEN 'PAID' ELSE 'OPEN' END
FROM public.sc_purchase_order po
WHERE NOT EXISTS (SELECT 1 FROM fin.ap_payable a WHERE a.purchase_order_id = po.id);

-- 工资调整单演示：由后续奖金审批接口生成；先留空表，避免伪造审批结果
INSERT INTO sales.customer_assignment (customer_id, rep_id, region_id, assignment_role, split_ratio, effective_from)
SELECT c.id, ((CASE c.region WHEN '华东' THEN 1 WHEN '华南' THEN 2 WHEN '华北' THEN 3 WHEN '西南' THEN 4 ELSE 1 END - 1) * 3) + (c.id % 3) + 1,
       CASE c.region WHEN '华东' THEN 1 WHEN '华南' THEN 2 WHEN '华北' THEN 3 WHEN '西南' THEN 4 ELSE 1 END,
       'OWNER', 100, DATE '2026-01-01'
FROM public.md_customer c
WHERE c.type = 'HOSPITAL'
  AND NOT EXISTS (SELECT 1 FROM sales.customer_assignment a WHERE a.customer_id = c.id);
