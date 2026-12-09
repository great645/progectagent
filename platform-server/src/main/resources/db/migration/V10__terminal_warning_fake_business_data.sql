-- V10 把 V9 的脱敏占位文案替换为业务化假数据，并统一中文显示
UPDATE public.terminal_warning_record
SET terminal = CASE terminal
        WHEN '示例终端 A' THEN '中华人康医药·华东一区'
        WHEN '示例终端 B' THEN '中华人康医药·华南二区'
        WHEN '示例终端 C' THEN '仁泽医院'
        WHEN '示例终端 D' THEN '安和堂药房'
        WHEN '示例终端 E' THEN '云川医药'
        WHEN '示例终端 F' THEN '星海医疗'
        WHEN '示例终端 G' THEN '康宁医院'
        WHEN '示例终端 H' THEN '远山医药'
        ELSE terminal END,
    terminal_raw = CASE terminal
        WHEN '示例终端 A' THEN '中华人康医药·华东一区'
        WHEN '示例终端 B' THEN '中华人康医药·华南二区'
        WHEN '示例终端 C' THEN '仁泽医院'
        WHEN '示例终端 D' THEN '安和堂药房'
        WHEN '示例终端 E' THEN '云川医药'
        WHEN '示例终端 F' THEN '星海医疗'
        WHEN '示例终端 G' THEN '康宁医院'
        WHEN '示例终端 H' THEN '远山医药'
        ELSE terminal_raw END,
    product = replace(product, 'DEMO-', 'HC-'),
    upstreams = '中华人康医药商业集团',
    scan_type = '销售出库',
    trigger = replace(trigger, 'DEMO', '中华人康'),
    party_id = replace(party_id, 'DEMO-90-', 'HC-90-');

UPDATE public.terminal_rank
SET terminal = CASE terminal
        WHEN '示例终端 A' THEN '中华人康医药·华东一区'
        WHEN '示例终端 B' THEN '中华人康医药·华南二区'
        WHEN '示例终端 C' THEN '仁泽医院'
        WHEN '示例终端 D' THEN '安和堂药房'
        WHEN '示例终端 E' THEN '云川医药'
        WHEN '示例终端 F' THEN '星海医疗'
        WHEN '示例终端 G' THEN '康宁医院'
        WHEN '示例终端 H' THEN '远山医药'
        ELSE terminal END,
    party_id = replace(party_id, 'DEMO-90-', 'HC-90-');

UPDATE public.sku_rank SET product = replace(product, 'DEMO-', 'HC-');

TRUNCATE public.raw_ddi_daily_flow, public.raw_ogn_monthly_flow, public.raw_scan_detail;

INSERT INTO public.raw_ddi_daily_flow (batch_ym, terminal, product, qty, upstreams, party_id)
SELECT batch_ym, terminal, product, cur_qty, upstreams, party_id FROM public.terminal_warning_record;

INSERT INTO public.raw_ogn_monthly_flow (batch_ym, terminal, product, sls_year, mo, qty)
SELECT batch_ym, terminal, product, '2025', 10, y25_avg
FROM public.terminal_warning_record WHERE y25_avg IS NOT NULL;

INSERT INTO public.raw_scan_detail (batch_ym, terminal, product, scan_type, scan_tot, scan_n, scan_cur)
SELECT batch_ym, terminal, product, scan_type, COALESCE(scan_avg, 0) * COALESCE(scan_n, 0), scan_n, scan_cur
FROM public.terminal_warning_record;
