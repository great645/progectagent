-- V9 终端客户异常预警报告数据模型（合成演示数据，不含真实客户/终端/业务数据）

CREATE TABLE IF NOT EXISTS public.terminal_warning_record (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6) NOT NULL,
    level VARCHAR(4) NOT NULL,
    terminal VARCHAR(200) NOT NULL,
    terminal_raw VARCHAR(200),
    product VARCHAR(50) NOT NULL,
    cur_qty NUMERIC(14,0),
    upstreams VARCHAR(200),
    y25_avg NUMERIC(14,0),
    y25_n INT,
    y25_max NUMERIC(14,0),
    y26_avg NUMERIC(14,0),
    y26_n INT,
    y26_max NUMERIC(14,0),
    scan_type VARCHAR(50),
    scan_avg NUMERIC(14,0),
    scan_n INT,
    scan_cur NUMERIC(14,0),
    r25 NUMERIC(10,2),
    r26 NUMERIC(10,2),
    rs NUMERIC(10,2),
    r25max NUMERIC(10,2),
    r26max NUMERIC(10,2),
    trigger VARCHAR(200),
    party_id VARCHAR(30),
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.terminal_rank (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6) NOT NULL,
    rank_no INT NOT NULL,
    terminal VARCHAR(200) NOT NULL,
    cust_type VARCHAR(30),
    party_id VARCHAR(30),
    province VARCHAR(30),
    amount2026 NUMERIC(14,2),
    amount2025 NUMERIC(14,2),
    yoy NUMERIC(8,2),
    monthly_json JSONB
);

CREATE TABLE IF NOT EXISTS public.sku_rank (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6) NOT NULL,
    rank_no INT NOT NULL,
    product VARCHAR(80) NOT NULL,
    category VARCHAR(50),
    amount2026 NUMERIC(14,2),
    amount2025 NUMERIC(14,2),
    yoy NUMERIC(8,2),
    terminal_count INT
);

CREATE TABLE IF NOT EXISTS public.raw_ddi_daily_flow (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6),
    terminal VARCHAR(200),
    product VARCHAR(50),
    qty NUMERIC(14,0),
    upstreams VARCHAR(200),
    party_id VARCHAR(30)
);

CREATE TABLE IF NOT EXISTS public.raw_ogn_monthly_flow (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6),
    terminal VARCHAR(200),
    product VARCHAR(50),
    sls_year VARCHAR(4),
    mo INT,
    qty NUMERIC(14,0)
);

CREATE TABLE IF NOT EXISTS public.raw_scan_detail (
    id BIGSERIAL PRIMARY KEY,
    batch_ym VARCHAR(6),
    terminal VARCHAR(200),
    product VARCHAR(50),
    scan_type VARCHAR(50),
    scan_tot NUMERIC(14,0),
    scan_n INT,
    scan_cur NUMERIC(14,0)
);

INSERT INTO public.terminal_warning_record
(batch_ym, level, terminal, terminal_raw, product, cur_qty, upstreams,
 y25_avg, y25_n, y25_max, y26_avg, y26_n, y26_max,
 scan_type, scan_avg, scan_n, scan_cur, r25, r26, rs, r25max, r26max, trigger, party_id)
VALUES
('202611','高','示例终端 A','示例终端 A','DEMO-001',16800,'示例上游企业',583,10,9000,5400,9,15600,'示例销售出库',5200,9,0,29,3,3,29,3,'25DEMO月均≥20倍；破25年最高；破26年最高','DEMO-90-001'),
('202611','高','示例终端 D','示例终端 D','DEMO-004',11800,'示例上游企业',500,10,8000,6600,9,17400,'示例销售出库',5800,9,0,24,2,2,24,2,'25DEMO月均≥20倍；破25年最高','DEMO-90-004'),
('202611','高','示例终端 G','示例终端 G','DEMO-007',-12000,'示例上游企业',1250,10,18000,7800,9,19200,'示例销售出库',6400,9,0,-10,-2,-2,-10,-2,'大规模退货','DEMO-90-007'),
('202611','中','示例终端 B','示例终端 B','DEMO-002',14200,'示例上游企业',1000,10,15000,5800,9,16200,'示例销售出库',5400,9,0,14,2,2,14,2,'25DEMO月均≥10倍','DEMO-90-002'),
('202611','中','示例终端 C','示例终端 C','DEMO-003',12600,'示例上游企业',833,10,12000,6200,9,16800,'示例销售出库',5600,9,0,15,2,2,15,2,'25DEMO月均≥10倍；破25年最高','DEMO-90-003'),
('202611','中','示例终端 H','示例终端 H','DEMO-008',11200,'示例上游企业',667,10,10000,8200,9,19800,'示例销售出库',6600,9,0,17,1,1,17,1,'25DEMO月均≥10倍；破25年最高','DEMO-90-008'),
('202611','低','示例终端 E','示例终端 E','DEMO-005',10400,'示例上游企业',1667,10,24000,7000,9,18000,'示例销售出库',6000,9,0,6,1,1,6,1,'—','DEMO-90-005'),
('202611','低','示例终端 F','示例终端 F','DEMO-006',9800,'示例上游企业',NULL,0,NULL,7400,9,18600,'示例销售出库',6200,9,0,NULL,1,1,NULL,1,'—','DEMO-90-006')
ON CONFLICT DO NOTHING;

INSERT INTO public.terminal_rank
(batch_ym, rank_no, terminal, cust_type, party_id, province, amount2026, amount2025, yoy, monthly_json)
VALUES
('202611',1,'示例终端 H','医院','DEMO-90-001','广东省',93200,0,NULL,'[]'),
('202611',2,'示例终端 F','医院','DEMO-90-002','浙江省',83800,0,NULL,'[]'),
('202611',3,'示例终端 E','医院','DEMO-90-003','上海市',80400,0,NULL,'[]'),
('202611',4,'示例终端 D','医院','DEMO-90-004','北京市',77800,0,NULL,'[]'),
('202611',5,'示例终端 C','医院','DEMO-90-005','江苏省',74600,0,NULL,'[]'),
('202611',6,'示例终端 B','医院','DEMO-90-006','广东省',72200,0,NULL,'[]'),
('202611',7,'示例终端 A','医院','DEMO-90-007','四川省',70800,0,NULL,'[]'),
('202611',8,'示例终端 G','医院','DEMO-90-008','四川省',66000,0,NULL,'[]')
ON CONFLICT DO NOTHING;

INSERT INTO public.sku_rank
(batch_ym, rank_no, product, category, amount2026, amount2025, yoy, terminal_count)
VALUES
('202611',1,'DEMO-001','示例品类','186000',150000,24.0,8),
('202611',2,'DEMO-002','示例品类','172000',160000,7.5,7),
('202611',3,'DEMO-003','示例品类','154000',138000,11.6,6),
('202611',4,'DEMO-004','示例品类','146000',149000,-2.0,7),
('202611',5,'DEMO-005','示例品类','132000',110000,20.0,5),
('202611',6,'DEMO-006','示例品类','118000',106000,11.3,4),
('202611',7,'DEMO-007','示例品类','104000',98000,6.1,4),
('202611',8,'DEMO-008','示例品类','96000',102000,-5.9,3)
ON CONFLICT DO NOTHING;

INSERT INTO public.raw_ddi_daily_flow (batch_ym, terminal, product, qty, upstreams, party_id)
SELECT batch_ym, terminal, product, cur_qty, upstreams, party_id FROM public.terminal_warning_record;
INSERT INTO public.raw_ogn_monthly_flow (batch_ym, terminal, product, sls_year, mo, qty)
SELECT batch_ym, terminal, product, '2025', 10, y25_avg FROM public.terminal_warning_record WHERE y25_avg IS NOT NULL;
INSERT INTO public.raw_scan_detail (batch_ym, terminal, product, scan_type, scan_tot, scan_n, scan_cur)
SELECT batch_ym, terminal, product, scan_type, scan_avg * scan_n, scan_n, scan_cur FROM public.terminal_warning_record;
