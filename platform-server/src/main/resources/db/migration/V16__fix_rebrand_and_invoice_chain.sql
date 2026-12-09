-- V16 修正品牌替换产生的双重词，并补齐缺失的发票链演示数据
UPDATE public.terminal_warning_record
SET terminal = replace(replace(terminal, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院'),
    terminal_raw = replace(replace(terminal_raw, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院'),
    upstreams = replace(replace(upstreams, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE terminal LIKE '%中华人康医药药房%' OR terminal LIKE '%中华人康医药医院%'
   OR terminal_raw LIKE '%中华人康医药药房%' OR terminal_raw LIKE '%中华人康医药医院%'
   OR upstreams LIKE '%中华人康医药药房%' OR upstreams LIKE '%中华人康医药医院%';

UPDATE public.md_customer
SET name = replace(replace(name, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE name LIKE '%中华人康医药药房%' OR name LIKE '%中华人康医药医院%';

UPDATE public.terminal_rank
SET terminal = replace(replace(terminal, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE terminal LIKE '%中华人康医药药房%' OR terminal LIKE '%中华人康医药医院%';

UPDATE public.raw_ddi_daily_flow
SET terminal = replace(replace(terminal, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院'),
    upstreams = replace(replace(upstreams, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE terminal LIKE '%中华人康医药药房%' OR terminal LIKE '%中华人康医药医院%';

UPDATE public.raw_ogn_monthly_flow
SET terminal = replace(replace(terminal, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE terminal LIKE '%中华人康医药药房%' OR terminal LIKE '%中华人康医药医院%';

UPDATE public.raw_scan_detail
SET terminal = replace(replace(terminal, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE terminal LIKE '%中华人康医药药房%' OR terminal LIKE '%中华人康医药医院%';

UPDATE tw.invoice_chain
SET terminal = replace(replace(terminal, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院'),
    invoice_from = replace(replace(invoice_from, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院'),
    invoice_to = replace(replace(invoice_to, '中华人康医药药房', '中华人康药房'), '中华人康医药医院', '中华人康医院')
WHERE terminal LIKE '%中华人康医药药房%' OR terminal LIKE '%中华人康医药医院%'
   OR invoice_from LIKE '%中华人康医药药房%' OR invoice_from LIKE '%中华人康医药医院%'
   OR invoice_to LIKE '%中华人康医药药房%' OR invoice_to LIKE '%中华人康医药医院%';

-- 对所有缺少发票链的终端/产品补两层演示链
INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT w.batch_ym, w.terminal, w.product, w.upstreams,
       '中华人康医药', w.upstreams, 'INV-FIX-A-' || w.id, DATE '2026-11-05',
       w.cur_qty, 'SALES_INVOICE', 'SEED'
FROM public.terminal_warning_record w
WHERE NOT EXISTS (
    SELECT 1 FROM tw.invoice_chain c
    WHERE c.batch_ym = w.batch_ym AND c.terminal = w.terminal AND c.product = w.product
);

INSERT INTO tw.invoice_chain
(batch_ym, terminal, product, upstream_name, invoice_from, invoice_to, invoice_no, invoice_date, amount, invoice_type, evidence_source)
SELECT w.batch_ym, w.terminal, w.product, w.upstreams,
       w.upstreams, w.terminal, 'INV-FIX-B-' || w.id, DATE '2026-11-06',
       w.cur_qty, 'SALES_INVOICE', 'SEED'
FROM public.terminal_warning_record w
WHERE NOT EXISTS (
    SELECT 1 FROM tw.invoice_chain c
    WHERE c.batch_ym = w.batch_ym AND c.terminal = w.terminal AND c.product = w.product
      AND c.invoice_no = 'INV-FIX-B-' || w.id
);
