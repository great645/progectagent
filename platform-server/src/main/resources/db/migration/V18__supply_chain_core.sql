-- V18 供应链协同：首营资质、批次、出库批次、补货、退货召回、供应商绩效

CREATE SCHEMA IF NOT EXISTS sc;

ALTER TABLE public.sc_inventory
    ADD COLUMN IF NOT EXISTS zone_type VARCHAR(20) DEFAULT 'NORMAL',
    ADD COLUMN IF NOT EXISTS quality_status VARCHAR(20) DEFAULT 'AVAILABLE',
    ADD COLUMN IF NOT EXISTS locked_qty INT DEFAULT 0,
    ADD COLUMN IF NOT EXISTS supplier_id BIGINT REFERENCES public.md_supplier(id);

ALTER TABLE public.sc_purchase_order
    ADD COLUMN IF NOT EXISTS grn_status VARCHAR(20) DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS invoice_match_status VARCHAR(20) DEFAULT 'UNMATCHED',
    ADD COLUMN IF NOT EXISTS qualification_snapshot VARCHAR(20);

CREATE TABLE IF NOT EXISTS sc.supplier_qualification (
    id BIGSERIAL PRIMARY KEY,
    supplier_id BIGINT NOT NULL REFERENCES public.md_supplier(id),
    license_type VARCHAR(40) NOT NULL,
    license_no VARCHAR(60),
    issue_date DATE,
    expiry_date DATE,
    status VARCHAR(20) DEFAULT 'VALID',
    file_url VARCHAR(300),
    verified_by VARCHAR(50),
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.outbound_delivery (
    id BIGSERIAL PRIMARY KEY,
    delivery_no VARCHAR(50) NOT NULL UNIQUE,
    sales_order_id BIGINT REFERENCES sales.sales_order(id),
    invoice_id BIGINT REFERENCES public.fin_invoice(id),
    warehouse_id BIGINT REFERENCES public.md_warehouse(id),
    delivery_date DATE NOT NULL DEFAULT CURRENT_DATE,
    status VARCHAR(20) DEFAULT 'DELIVERED',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.outbound_delivery_batch (
    id BIGSERIAL PRIMARY KEY,
    delivery_id BIGINT NOT NULL REFERENCES sc.outbound_delivery(id),
    inventory_id BIGINT NOT NULL REFERENCES public.sc_inventory(id),
    batch_no VARCHAR(50) NOT NULL,
    quantity INT NOT NULL,
    unit_cost NUMERIC(12,2) NOT NULL,
    expiry_date DATE
);

CREATE TABLE IF NOT EXISTS sc.return_order (
    id BIGSERIAL PRIMARY KEY,
    return_no VARCHAR(50) NOT NULL UNIQUE,
    original_delivery_id BIGINT REFERENCES sc.outbound_delivery(id),
    terminal VARCHAR(200),
    product_id BIGINT REFERENCES sales.product(id),
    batch_no VARCHAR(50),
    quantity INT NOT NULL,
    reason VARCHAR(200),
    status VARCHAR(20) DEFAULT 'QUARANTINE',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.recall_task (
    id BIGSERIAL PRIMARY KEY,
    recall_no VARCHAR(50) NOT NULL UNIQUE,
    product_id BIGINT REFERENCES sales.product(id),
    batch_no VARCHAR(50),
    reason VARCHAR(200),
    status VARCHAR(20) DEFAULT 'OPEN',
    affected_customers INT DEFAULT 0,
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.replenishment_plan (
    id BIGSERIAL PRIMARY KEY,
    product_id BIGINT REFERENCES sales.product(id),
    warehouse_id BIGINT REFERENCES public.md_warehouse(id),
    current_qty INT,
    avg_monthly_sales NUMERIC(12,2),
    suggested_qty INT,
    basis VARCHAR(300),
    status VARCHAR(20) DEFAULT 'SUGGESTED',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.supplier_eval (
    id BIGSERIAL PRIMARY KEY,
    supplier_id BIGINT NOT NULL REFERENCES public.md_supplier(id),
    period_month VARCHAR(7) NOT NULL,
    otd_rate NUMERIC(5,2),
    otif_rate NUMERIC(5,2),
    quality_pass_rate NUMERIC(5,2),
    price_variance NUMERIC(5,2),
    score NUMERIC(5,2),
    grade VARCHAR(2),
    created_at TIMESTAMP DEFAULT now()
);

-- 首营资质演示：有的有效、有的临期、有的过期
INSERT INTO sc.supplier_qualification
(supplier_id, license_type, license_no, issue_date, expiry_date, status)
SELECT s.id, 'GSP', 'GSP-' || s.code, DATE '2024-01-01',
       CASE WHEN s.id = 3 THEN DATE '2026-10-01'
            WHEN s.id = 4 THEN DATE '2027-02-01'
            ELSE DATE '2028-12-31' END,
       CASE WHEN s.id = 3 THEN 'EXPIRED'
            WHEN s.id = 4 THEN 'EXPIRING'
            ELSE 'VALID' END
FROM public.md_supplier s
WHERE NOT EXISTS (SELECT 1 FROM sc.supplier_qualification q WHERE q.supplier_id = s.id AND q.license_type = 'GSP');

INSERT INTO sc.supplier_qualification
(supplier_id, license_type, license_no, issue_date, expiry_date, status)
SELECT s.id, 'QUALITY_AGREEMENT', 'QA-' || s.code, DATE '2025-01-01', DATE '2027-12-31', 'VALID'
FROM public.md_supplier s
WHERE NOT EXISTS (SELECT 1 FROM sc.supplier_qualification q WHERE q.supplier_id = s.id AND q.license_type = 'QUALITY_AGREEMENT');

UPDATE public.sc_inventory
SET zone_type = CASE WHEN drug_id IN (2, 6, 8) THEN 'COLD' WHEN batch_no LIKE '%2026%' THEN 'NEAR_EXPIRY' ELSE 'NORMAL' END,
    quality_status = CASE WHEN status = 'NEAR_EXPIRY' THEN 'NEAR_EXPIRY' ELSE 'AVAILABLE' END,
    supplier_id = 1
WHERE supplier_id IS NULL;

UPDATE public.sc_purchase_order
SET grn_status = CASE WHEN status = 'RECEIVED' THEN 'RECEIVED' WHEN received_qty > 0 THEN 'PARTIAL' ELSE 'PENDING' END
WHERE grn_status IS NULL;

-- 给销售订单 1470 做一笔 FEFO 出库演示（产品 1，数量 2）
INSERT INTO sc.outbound_delivery (delivery_no, sales_order_id, warehouse_id, delivery_date, status)
SELECT 'OUT-DEMO-1470', o.id, 1, DATE '2026-11-10', 'DELIVERED'
FROM sales.sales_order o WHERE o.id = 1470
ON CONFLICT (delivery_no) DO NOTHING;

INSERT INTO sc.outbound_delivery_batch (delivery_id, inventory_id, batch_no, quantity, unit_cost, expiry_date)
SELECT d.id, i.id, i.batch_no, LEAST(o.quantity, i.quantity), i.unit_cost, i.expiry_date
FROM sc.outbound_delivery d
JOIN sales.sales_order o ON o.id = d.sales_order_id
JOIN public.sc_inventory i ON i.drug_id = o.product_id AND i.quantity > 0
WHERE d.delivery_no = 'OUT-DEMO-1470'
  AND NOT EXISTS (SELECT 1 FROM sc.outbound_delivery_batch b WHERE b.delivery_id = d.id)
ORDER BY i.expiry_date
LIMIT 1;

UPDATE public.sc_inventory i
SET quantity = i.quantity - b.quantity
FROM sc.outbound_delivery_batch b
JOIN sc.outbound_delivery d ON d.id = b.delivery_id
WHERE i.id = b.inventory_id AND d.delivery_no = 'OUT-DEMO-1470' AND i.quantity >= b.quantity;

-- 补货建议
INSERT INTO sc.replenishment_plan
(product_id, warehouse_id, current_qty, avg_monthly_sales, suggested_qty, basis, status)
SELECT i.drug_id, i.warehouse_id, SUM(i.quantity), 0, GREATEST(500, 2000 - SUM(i.quantity)),
       '低库存规则：当前库存低于安全库存 2000，建议补货', 'SUGGESTED'
FROM public.sc_inventory i
GROUP BY i.drug_id, i.warehouse_id
HAVING SUM(i.quantity) < 2000
ON CONFLICT DO NOTHING;

-- 供应商绩效
INSERT INTO sc.supplier_eval
(supplier_id, period_month, otd_rate, otif_rate, quality_pass_rate, price_variance, score, grade)
SELECT s.id, '2026-11',
       96.0 - (s.id % 3), 94.0 - (s.id % 4), 99.0 - (s.id % 2),
       1.0 + (s.id % 3), 95.0 - (s.id % 5),
       CASE WHEN s.id % 7 = 0 THEN 'C' WHEN s.id % 4 = 0 THEN 'B' ELSE 'A' END
FROM public.md_supplier s
WHERE NOT EXISTS (SELECT 1 FROM sc.supplier_eval e WHERE e.supplier_id = s.id AND e.period_month = '2026-11');

-- 召回样例
INSERT INTO sc.recall_task (recall_no, product_id, batch_no, reason, status, affected_customers)
SELECT 'RECALL-DEMO-001', 8, 'B20260201', '近效期批次模拟召回', 'OPEN', 2
WHERE NOT EXISTS (SELECT 1 FROM sc.recall_task WHERE recall_no = 'RECALL-DEMO-001');
