-- V14 终端两票制核验、复核与处置工单基础
ALTER TABLE public.terminal_warning_record
    ADD COLUMN IF NOT EXISTS review_status VARCHAR(30) DEFAULT 'UNREVIEWED',
    ADD COLUMN IF NOT EXISTS review_note VARCHAR(500),
    ADD COLUMN IF NOT EXISTS reviewed_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMP;

CREATE TABLE IF NOT EXISTS tw.disposal_ticket (
    id BIGSERIAL PRIMARY KEY,
    warning_id BIGINT NOT NULL REFERENCES public.terminal_warning_record(id),
    assignee_role VARCHAR(30),
    assignee_name VARCHAR(50),
    status VARCHAR(20) DEFAULT 'OPEN',
    note VARCHAR(500),
    created_at TIMESTAMP DEFAULT now(),
    closed_at TIMESTAMP
);

-- 终端档案：给流向终端补齐终端类型；同名不重复插入
-- V7 用显式 id 插入了 md_customer，serial 序列未推进，先对齐序列再插入
SELECT setval(
    pg_get_serial_sequence('public.md_customer', 'id'),
    GREATEST((SELECT COALESCE(MAX(id), 1) FROM public.md_customer), 1),
    true
);

INSERT INTO public.md_customer
(code, name, type, region, status, partner_role, terminal_type, billing_role)
SELECT
    'T-' || lpad(row_number() OVER (ORDER BY t.terminal)::text, 3, '0'),
    t.terminal,
    CASE
        WHEN t.terminal LIKE '%医院%' THEN 'HOSPITAL'
        WHEN t.terminal LIKE '%药房%' THEN 'PHARMACY'
        ELSE 'TERMINAL'
    END,
    '华东',
    'ACTIVE',
    'TERMINAL',
    CASE
        WHEN t.terminal LIKE '%医院%' THEN 'PUBLIC_HOSPITAL'
        WHEN t.terminal LIKE '%药房%' THEN 'RETAIL_PHARMACY'
        ELSE 'OTHER'
    END,
    'RECEIVING'
FROM (SELECT DISTINCT terminal FROM public.terminal_warning_record WHERE terminal IS NOT NULL) t
WHERE NOT EXISTS (SELECT 1 FROM public.md_customer c WHERE c.name = t.terminal);

INSERT INTO tw.two_invoice_policy
(province_code, terminal_type, drug_category, max_invoice_layers, allow_3pl_no_invoice,
 allow_group_internal_transfer, allow_manufacturer_affiliate, allow_import_agent,
 max_internal_invoices, effective_from, legal_basis)
VALUES
('DEFAULT', 'OTHER', 'ALL', 99, TRUE, TRUE, TRUE, TRUE, 99, DATE '2017-01-01',
 '非公立医院/非零售终端的兜底配置；按实际终端类型和省份覆盖')
ON CONFLICT DO NOTHING;

-- 为所有预警记录生成 2 层发票链（演示数据；真实环境由流向/发票导入）
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT w.batch_ym, w.terminal, w.product, w.upstreams,
       '中华人康医药', w.upstreams,
       'INV-SEED-A-' || w.id, DATE '2026-11-05', w.cur_qty, 'SALES_INVOICE', 'SEED'
FROM public.terminal_warning_record w
WHERE NOT EXISTS (
    SELECT 1 FROM tw.invoice_chain c
    WHERE c.batch_ym = w.batch_ym AND c.terminal = w.terminal AND c.product = w.product
);

INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT w.batch_ym, w.terminal, w.product, w.upstreams,
       w.upstreams, w.terminal,
       'INV-SEED-B-' || w.id, DATE '2026-11-06', w.cur_qty, 'SALES_INVOICE', 'SEED'
FROM public.terminal_warning_record w
WHERE NOT EXISTS (
    SELECT 1 FROM tw.invoice_chain c
    WHERE c.batch_ym = w.batch_ym AND c.terminal = w.terminal AND c.product = w.product
      AND c.invoice_no = 'INV-SEED-B-' || w.id
);

-- 做一个明确的“三票无豁免”样例：仁泽医院 HC-003
DELETE FROM tw.invoice_chain WHERE terminal = '仁泽医院' AND product = 'HC-003';
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
VALUES
('202611', '仁泽医院', 'HC-003', '中华人康医药商业集团', '中华人康医药', '中华人康医药商业集团', 'INV-THREE-001', DATE '2026-11-03', 12600, 'SALES_INVOICE', 'SEED'),
('202611', '仁泽医院', 'HC-003', '中华人康医药·华南二区', '中华人康医药商业集团', '中华人康医药·华南二区', 'INV-THREE-002', DATE '2026-11-04', 12600, 'SALES_INVOICE', 'SEED'),
('202611', '仁泽医院', 'HC-003', '仁泽医院', '中华人康医药·华南二区', '仁泽医院', 'INV-THREE-003', DATE '2026-11-05', 12600, 'SALES_INVOICE', 'SEED');

-- 3PL 不增加票据层级样例：安和堂药房 HC-004 增加一条物流证据（不计销售发票）
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT '202611', '安和堂药房', 'HC-004', '中华人康医药商业集团', '中华人康医药商业集团', '安和堂药房',
       'LOGISTICS-DEMO-001', DATE '2026-11-06', 11800, 'LOGISTICS_ONLY', 'SEED'
WHERE NOT EXISTS (
    SELECT 1 FROM tw.invoice_chain WHERE invoice_no = 'LOGISTICS-DEMO-001'
);
