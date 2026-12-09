-- V17 重建演示发票链，修正 V14/V16 叠加造成的层级虚增
TRUNCATE TABLE tw.invoice_chain;

INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT w.batch_ym, w.terminal, w.product, w.upstreams,
       '中华人康医药', w.upstreams, 'INV-BASE-A-' || w.id, DATE '2026-11-05',
       w.cur_qty, 'SALES_INVOICE', 'SEED'
FROM public.terminal_warning_record w;

INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT w.batch_ym, w.terminal, w.product, w.upstreams,
       w.upstreams, w.terminal, 'INV-BASE-B-' || w.id, DATE '2026-11-06',
       w.cur_qty, 'SALES_INVOICE', 'SEED'
FROM public.terminal_warning_record w;

-- 明确的三票无豁免样例：仁泽医院 / HC-003
DELETE FROM tw.invoice_chain WHERE terminal = '仁泽医院' AND product = 'HC-003';
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
VALUES
('202611', '仁泽医院', 'HC-003', '中华人康医药商业集团', '中华人康医药', '中华人康医药商业集团', 'INV-THREE-001', DATE '2026-11-03', 12600, 'SALES_INVOICE', 'SEED'),
('202611', '仁泽医院', 'HC-003', '中华人康医药·华南二区', '中华人康医药商业集团', '中华人康医药·华南二区', 'INV-THREE-002', DATE '2026-11-04', 12600, 'SALES_INVOICE', 'SEED'),
('202611', '仁泽医院', 'HC-003', '仁泽医院', '中华人康医药·华南二区', '仁泽医院', 'INV-THREE-003', DATE '2026-11-05', 12600, 'SALES_INVOICE', 'SEED');

-- 委托配送样例：安和堂药房 / HC-004，物流单不计销售发票层级
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
VALUES
('202611', '安和堂药房', 'HC-004', '中华人康医药商业集团', '中华人康医药商业集团', '安和堂药房',
 'LOGISTICS-DEMO-001', DATE '2026-11-06', 11800, 'LOGISTICS_ONLY', 'SEED');
