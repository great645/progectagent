-- V13 组织/主数据/权限/两票制基础 + 企业名称统一
-- 说明：V7/V10/V12 已应用，不能修改历史迁移；这里用数据更新完成品牌与历史数据统一。

-- ---------- 1. 企业名称与历史数据统一 ----------
UPDATE sales.product
SET manufacturer = '中华人康医药'
WHERE manufacturer LIKE '%中华人康%';

UPDATE public.sys_user
SET email = replace(email, 'zhonghuarenkang-demo.com', 'zhonghuarenkang-demo.com')
WHERE email LIKE '%zhonghuarenkang-demo.com';

UPDATE public.terminal_warning_record
SET terminal = replace(terminal, '中华人康医药', '中华人康医药'),
    terminal_raw = replace(terminal_raw, '中华人康医药', '中华人康医药'),
    upstreams = replace(upstreams, '中华人康医药', '中华人康医药'),
    trigger = replace(trigger, '中华人康', '中华人康')
WHERE terminal LIKE '%中华人康%' OR terminal_raw LIKE '%中华人康%'
   OR upstreams LIKE '%中华人康%' OR trigger LIKE '%中华人康%';

UPDATE public.terminal_rank
SET terminal = replace(terminal, '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%';

UPDATE public.raw_ddi_daily_flow
SET terminal = replace(terminal, '中华人康医药', '中华人康医药'),
    upstreams = replace(upstreams, '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%' OR upstreams LIKE '%中华人康%';

UPDATE public.raw_ogn_monthly_flow
SET terminal = replace(terminal, '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%';

UPDATE public.raw_scan_detail
SET terminal = replace(terminal, '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%';

-- ---------- 2. org schema：组织树 ----------
CREATE SCHEMA IF NOT EXISTS org;

CREATE TABLE IF NOT EXISTS org.company (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    legal_name VARCHAR(160),
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS org.region (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL REFERENCES org.company(id),
    parent_id BIGINT REFERENCES org.region(id),
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    region_type VARCHAR(20) DEFAULT 'SALES',
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS org.position (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    job_level VARCHAR(20),
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS org.title (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    title_type VARCHAR(30),
    license_required BOOLEAN DEFAULT FALSE,
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS org.employee (
    id BIGSERIAL PRIMARY KEY,
    employee_no VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    user_id BIGINT REFERENCES public.sys_user(id),
    company_id BIGINT REFERENCES org.company(id),
    region_id BIGINT REFERENCES org.region(id),
    department_id BIGINT REFERENCES public.md_department(id),
    position_id BIGINT REFERENCES org.position(id),
    title_id BIGINT REFERENCES org.title(id),
    manager_id BIGINT REFERENCES org.employee(id),
    hire_date DATE,
    leave_date DATE,
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now(),
    updated_at TIMESTAMP DEFAULT now()
);

-- ---------- 3. V7 主数据就地扩展 ----------
ALTER TABLE public.md_department
    ADD COLUMN IF NOT EXISTS company_id BIGINT,
    ADD COLUMN IF NOT EXISTS region_id BIGINT,
    ADD COLUMN IF NOT EXISTS parent_dept_id BIGINT,
    ADD COLUMN IF NOT EXISTS org_level INT DEFAULT 2,
    ADD COLUMN IF NOT EXISTS profit_center_code VARCHAR(30);

ALTER TABLE public.md_customer
    ADD COLUMN IF NOT EXISTS partner_role VARCHAR(30),
    ADD COLUMN IF NOT EXISTS terminal_type VARCHAR(30),
    ADD COLUMN IF NOT EXISTS parent_partner_id BIGINT,
    ADD COLUMN IF NOT EXISTS billing_role VARCHAR(30),
    ADD COLUMN IF NOT EXISTS is_manufacturer_affiliate BOOLEAN DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS is_import_agent BOOLEAN DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS province_authorization VARCHAR(120),
    ADD COLUMN IF NOT EXISTS gsp_cert_no VARCHAR(60),
    ADD COLUMN IF NOT EXISTS gsp_expiry_date DATE,
    ADD COLUMN IF NOT EXISTS two_invoice_exempt BOOLEAN DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS exempt_reason VARCHAR(200);

ALTER TABLE public.md_supplier
    ADD COLUMN IF NOT EXISTS gsp_cert_no VARCHAR(60),
    ADD COLUMN IF NOT EXISTS gsp_expiry_date DATE,
    ADD COLUMN IF NOT EXISTS gmp_cert_no VARCHAR(60),
    ADD COLUMN IF NOT EXISTS quality_agreement_no VARCHAR(60),
    ADD COLUMN IF NOT EXISTS qualification_status VARCHAR(20) DEFAULT 'PENDING';

ALTER TABLE public.md_warehouse
    ADD COLUMN IF NOT EXISTS zone_type VARCHAR(20) DEFAULT 'NORMAL',
    ADD COLUMN IF NOT EXISTS temperature_min NUMERIC(5,1),
    ADD COLUMN IF NOT EXISTS temperature_max NUMERIC(5,1),
    ADD COLUMN IF NOT EXISTS gsp_cert_no VARCHAR(60);

-- ---------- 4. 渠道别名与两票制证据 ----------
CREATE TABLE IF NOT EXISTS public.md_terminal_alias (
    id BIGSERIAL PRIMARY KEY,
    alias_name VARCHAR(200) NOT NULL,
    partner_id BIGINT NOT NULL REFERENCES public.md_customer(id),
    source_system VARCHAR(30),
    alias_type VARCHAR(30) DEFAULT 'TERMINAL',
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now()
);

CREATE SCHEMA IF NOT EXISTS tw;

CREATE TABLE IF NOT EXISTS tw.two_invoice_policy (
    id BIGSERIAL PRIMARY KEY,
    province_code VARCHAR(20) NOT NULL DEFAULT 'DEFAULT',
    terminal_type VARCHAR(30) NOT NULL,
    drug_category VARCHAR(60) NOT NULL DEFAULT 'ALL',
    max_invoice_layers INT NOT NULL DEFAULT 2,
    allow_3pl_no_invoice BOOLEAN DEFAULT TRUE,
    allow_group_internal_transfer BOOLEAN DEFAULT TRUE,
    allow_manufacturer_affiliate BOOLEAN DEFAULT TRUE,
    allow_import_agent BOOLEAN DEFAULT TRUE,
    max_internal_invoices INT DEFAULT 1,
    effective_from DATE NOT NULL DEFAULT DATE '2017-01-01',
    effective_to DATE,
    legal_basis VARCHAR(300),
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS tw.invoice_chain (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6),
    terminal VARCHAR(200),
    product VARCHAR(50),
    upstream_name VARCHAR(200),
    invoice_from VARCHAR(200),
    invoice_to VARCHAR(200),
    invoice_no VARCHAR(60),
    invoice_date DATE,
    amount NUMERIC(14,2),
    invoice_type VARCHAR(30) DEFAULT 'SALES_INVOICE',
    evidence_source VARCHAR(80),
    created_at TIMESTAMP DEFAULT now()
);

-- ---------- 5. 审批步骤与审计 ----------
CREATE TABLE IF NOT EXISTS public.biz_approval_step (
    id BIGSERIAL PRIMARY KEY,
    approval_id BIGINT NOT NULL REFERENCES public.biz_approval(id),
    step_no INT NOT NULL,
    step_role VARCHAR(30),
    approver VARCHAR(50),
    status VARCHAR(20) DEFAULT 'PENDING',
    comment VARCHAR(300),
    decided_at TIMESTAMP,
    UNIQUE (approval_id, step_no)
);

CREATE SCHEMA IF NOT EXISTS audit;

CREATE TABLE IF NOT EXISTS audit.operation_log (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT,
    username VARCHAR(50),
    role VARCHAR(30),
    operation VARCHAR(80) NOT NULL,
    resource VARCHAR(120),
    resource_id VARCHAR(60),
    detail JSONB,
    trace_id VARCHAR(64),
    created_at TIMESTAMP DEFAULT now()
);

-- ---------- 6. 组织种子数据 ----------
INSERT INTO org.company (id, code, name, legal_name, status) VALUES
(1, 'ZHRK', '中华人康医药', '中华人康医药（化名，系虚构企业）', 'ACTIVE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO org.region (id, company_id, parent_id, code, name, region_type) VALUES
(1, 1, NULL, 'R-EAST', '华东大区', 'SALES'),
(2, 1, NULL, 'R-SOUTH', '华南大区', 'SALES'),
(3, 1, NULL, 'R-NORTH', '华北大区', 'SALES'),
(4, 1, NULL, 'R-CENTRAL', '华中大区', 'SALES'),
(5, 1, NULL, 'R-SW', '西南大区', 'SALES'),
(6, 1, NULL, 'R-NE', '东北大区', 'SALES'),
(7, 1, NULL, 'R-NW', '西北大区', 'SALES')
ON CONFLICT (id) DO NOTHING;

INSERT INTO org.position (id, code, name, job_level) VALUES
(1, 'P-ADMIN', '平台管理员', 'P5'),
(2, 'P-FIN', '财务经理', 'P6'),
(3, 'P-SCM', '供应链经理', 'P6'),
(4, 'P-SALES-DIR', '销售总监', 'P7'),
(5, 'P-SALES-MGR', '大区经理', 'P6'),
(6, 'P-SALES-REP', '销售代表', 'P4'),
(7, 'P-EXEC', '总经理', 'P8')
ON CONFLICT (id) DO NOTHING;

INSERT INTO org.title (id, code, name, title_type, license_required) VALUES
(1, 'T-NONE', '无职称', 'NONE', FALSE),
(2, 'T-ACCOUNTANT', '会计师', 'FINANCE', FALSE),
(3, 'T-PHARMACIST', '执业药师', 'PHARMA', TRUE),
(4, 'T-SENIOR', '高级职称', 'TECH', FALSE)
ON CONFLICT (id) DO NOTHING;

-- 现有部门补公司/层级
UPDATE public.md_department
SET company_id = 1,
    org_level = CASE WHEN type = 'MANAGEMENT' THEN 1 ELSE 2 END
WHERE company_id IS NULL;

-- 现有客户补渠道角色/终端类型
UPDATE public.md_customer
SET partner_role = CASE WHEN type = 'DISTRIBUTOR' THEN 'TIER1_DISTRIBUTOR' ELSE 'TERMINAL' END,
    terminal_type = CASE
        WHEN type = 'HOSPITAL' THEN 'PUBLIC_HOSPITAL'
        WHEN type = 'PHARMACY' THEN 'RETAIL_PHARMACY'
        ELSE NULL END,
    billing_role = CASE WHEN type = 'DISTRIBUTOR' THEN 'ISSUING' ELSE 'RECEIVING' END
WHERE partner_role IS NULL;

-- 员工种子（与现有登录账号尽量对齐）
INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, hire_date, status)
SELECT 'E-ADMIN', '平台管理员', u.id, 1, NULL, d.id, 1, 1, DATE '2024-01-01', 'ACTIVE'
FROM public.sys_user u LEFT JOIN public.md_department d ON d.code = 'EXEC'
WHERE u.username = 'admin'
ON CONFLICT (employee_no) DO NOTHING;

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, hire_date, status)
SELECT 'E-FIN-01', '陈静', u.id, 1, 1, d.id, 2, 2, DATE '2022-03-01', 'ACTIVE'
FROM public.sys_user u LEFT JOIN public.md_department d ON d.code = 'FIN'
WHERE u.username = 'finance01'
ON CONFLICT (employee_no) DO NOTHING;

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, hire_date, status)
SELECT 'E-SCM-01', '王强', u.id, 1, 1, d.id, 3, 3, DATE '2021-06-01', 'ACTIVE'
FROM public.sys_user u LEFT JOIN public.md_department d ON d.code = 'SCM'
WHERE u.username = 'supply01'
ON CONFLICT (employee_no) DO NOTHING;

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, hire_date, status)
SELECT 'E-SALES-01', '李明', u.id, 1, 1, d.id, 5, 1, DATE '2020-09-01', 'ACTIVE'
FROM public.sys_user u LEFT JOIN public.md_department d ON d.code = 'SLS'
WHERE u.username = 'liming'
ON CONFLICT (employee_no) DO NOTHING;

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, hire_date, status)
VALUES
('E-SALES-02', '赵敏', NULL, 1, 2, (SELECT id FROM public.md_department WHERE code='SLS'), 6, 1, DATE '2023-05-10', 'ACTIVE'),
('E-SALES-03', '周涛', NULL, 1, 3, (SELECT id FROM public.md_department WHERE code='SLS'), 6, 1, DATE '2024-02-18', 'ACTIVE'),
('E-SALES-04', '孙悦', NULL, 1, 1, (SELECT id FROM public.md_department WHERE code='SLS'), 4, 4, DATE '2019-11-01', 'ACTIVE')
ON CONFLICT (employee_no) DO NOTHING;

-- 终端别名示例
INSERT INTO public.md_terminal_alias (alias_name, partner_id, source_system, alias_type)
SELECT '中华人康医药·华东一区', id, 'DDI', 'TERMINAL' FROM public.md_customer WHERE name = '中华人康医药·华东一区'
ON CONFLICT DO NOTHING;

-- 两票制默认策略：公立医院 2 票；院外零售不限制
INSERT INTO tw.two_invoice_policy
(province_code, terminal_type, drug_category, max_invoice_layers, allow_3pl_no_invoice,
 allow_group_internal_transfer, allow_manufacturer_affiliate, allow_import_agent,
 max_internal_invoices, effective_from, legal_basis)
VALUES
('DEFAULT', 'PUBLIC_HOSPITAL', 'ALL', 2, TRUE, TRUE, TRUE, TRUE, 1, DATE '2017-01-01',
 '国办发〔2017〕13号；国医改办发〔2016〕4号；具体以省级细则为准'),
('DEFAULT', 'PRIVATE_HOSPITAL', 'ALL', 99, TRUE, TRUE, TRUE, TRUE, 99, DATE '2017-01-01',
 '院外/民营机构按地方政策配置'),
('DEFAULT', 'RETAIL_PHARMACY', 'ALL', 99, TRUE, TRUE, TRUE, TRUE, 99, DATE '2017-01-01',
 '院外零售多级分销，按地方政策校验'),
('DEFAULT', 'DTP_PHARMACY', 'ALL', 99, TRUE, TRUE, TRUE, TRUE, 99, DATE '2017-01-01',
 '双通道 DTP 按地方政策配置')
ON CONFLICT DO NOTHING;

-- 发票链示例（演示数据；真实数据由上游流向/发票文件导入）
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
VALUES
('202611', '中华人康医药·华东一区', 'HC-001', '中华人康医药商业集团', '中华人康医药', '中华人康医药商业集团', 'INV-DEMO-001', DATE '2026-11-05', 16800, 'SALES_INVOICE', 'DEMO'),
('202611', '中华人康医药·华东一区', 'HC-001', '中华人康医药商业集团', '中华人康医药商业集团', '中华人康医药·华东一区', 'INV-DEMO-002', DATE '2026-11-06', 16800, 'SALES_INVOICE', 'DEMO')
ON CONFLICT DO NOTHING;
