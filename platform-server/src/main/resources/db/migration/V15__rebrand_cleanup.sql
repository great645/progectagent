-- V15 清理历史数据中的华康/华康医院命名，统一为中华人康医药
UPDATE public.terminal_warning_record
SET terminal = replace(replace(replace(terminal, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'), '华康', '中华人康医药'),
    terminal_raw = replace(replace(replace(terminal_raw, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'), '华康', '中华人康医药'),
    upstreams = replace(replace(replace(upstreams, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'), '华康', '中华人康医药'),
    trigger = replace(trigger, '华康', '中华人康')
WHERE terminal LIKE '%华康%' OR terminal_raw LIKE '%华康%' OR upstreams LIKE '%华康%' OR trigger LIKE '%华康%';

UPDATE public.terminal_rank
SET terminal = replace(replace(terminal, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE terminal LIKE '%华康%';

UPDATE public.raw_ddi_daily_flow
SET terminal = replace(replace(terminal, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'),
    upstreams = replace(replace(upstreams, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE terminal LIKE '%华康%' OR upstreams LIKE '%华康%';

UPDATE public.raw_ogn_monthly_flow
SET terminal = replace(replace(terminal, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE terminal LIKE '%华康%';

UPDATE public.raw_scan_detail
SET terminal = replace(replace(terminal, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE terminal LIKE '%华康%';

UPDATE public.md_customer
SET name = replace(replace(name, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE name LIKE '%华康%';

UPDATE public.md_terminal_alias
SET alias_name = replace(replace(alias_name, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE alias_name LIKE '%华康%';

UPDATE tw.invoice_chain
SET terminal = replace(replace(terminal, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'),
    upstream_name = replace(replace(upstream_name, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'),
    invoice_from = replace(replace(invoice_from, '华康医院', '中华人康医院'), '华康医药', '中华人康医药'),
    invoice_to = replace(replace(invoice_to, '华康医院', '中华人康医院'), '华康医药', '中华人康医药')
WHERE terminal LIKE '%华康%' OR upstream_name LIKE '%华康%' OR invoice_from LIKE '%华康%' OR invoice_to LIKE '%华康%';

UPDATE public.md_department
SET manager = replace(manager, '华康', '中华人康')
WHERE manager LIKE '%华康%';
