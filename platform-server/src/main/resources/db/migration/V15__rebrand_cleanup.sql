-- V15 清理历史数据中的中华人康/中华人康医院命名，统一为中华人康医药
UPDATE public.terminal_warning_record
SET terminal = replace(replace(replace(terminal, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'), '中华人康', '中华人康医药'),
    terminal_raw = replace(replace(replace(terminal_raw, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'), '中华人康', '中华人康医药'),
    upstreams = replace(replace(replace(upstreams, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'), '中华人康', '中华人康医药'),
    trigger = replace(trigger, '中华人康', '中华人康')
WHERE terminal LIKE '%中华人康%' OR terminal_raw LIKE '%中华人康%' OR upstreams LIKE '%中华人康%' OR trigger LIKE '%中华人康%';

UPDATE public.terminal_rank
SET terminal = replace(replace(terminal, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%';

UPDATE public.raw_ddi_daily_flow
SET terminal = replace(replace(terminal, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'),
    upstreams = replace(replace(upstreams, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%' OR upstreams LIKE '%中华人康%';

UPDATE public.raw_ogn_monthly_flow
SET terminal = replace(replace(terminal, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%';

UPDATE public.raw_scan_detail
SET terminal = replace(replace(terminal, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%';

UPDATE public.md_customer
SET name = replace(replace(name, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE name LIKE '%中华人康%';

UPDATE public.md_terminal_alias
SET alias_name = replace(replace(alias_name, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE alias_name LIKE '%中华人康%';

UPDATE tw.invoice_chain
SET terminal = replace(replace(terminal, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'),
    upstream_name = replace(replace(upstream_name, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'),
    invoice_from = replace(replace(invoice_from, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药'),
    invoice_to = replace(replace(invoice_to, '中华人康医院', '中华人康医院'), '中华人康医药', '中华人康医药')
WHERE terminal LIKE '%中华人康%' OR upstream_name LIKE '%中华人康%' OR invoice_from LIKE '%中华人康%' OR invoice_to LIKE '%中华人康%';

UPDATE public.md_department
SET manager = replace(manager, '中华人康', '中华人康')
WHERE manager LIKE '%中华人康%';
