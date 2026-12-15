-- V44 供应链生产/质量/召回/补货/退货 P1
-- 目标：
--   1) 批次主数据 sc.batch、库存单位/批次引用与效期约束
--   2) BOM（sc.bom）与报工多原料数量 NUMERIC，支持 BOM 原料扣减
--   3) 召回状态机 NOTIFIED/RECALLING 字段与通知/回收记录
--   4) 退货单 CREATED→QUARANTINE→INSPECTED→RESTOCKED/DESTROYED→CLOSED 字段
--   5) 补货计划动态刷新字段与幂等唯一键

-- ========== 1. 批次主数据 ==========
CREATE TABLE IF NOT EXISTS sc.batch (
    id BIGSERIAL PRIMARY KEY,
    batch_no VARCHAR(60) NOT NULL,
    batch_type VARCHAR(20) NOT NULL DEFAULT 'FINISHED',
    product_id BIGINT REFERENCES sales.product(id),
    material_id BIGINT REFERENCES sc.material(id),
    production_date DATE,
    expiry_date DATE,
    quality_status VARCHAR(20) DEFAULT 'PENDING',
    source_type VARCHAR(30),
    source_id BIGINT,
    created_at TIMESTAMP DEFAULT now(),
    updated_at TIMESTAMP DEFAULT now(),
    UNIQUE (batch_no, batch_type)
);

INSERT INTO sc.batch
(batch_no, batch_type, product_id, material_id, production_date, expiry_date, quality_status, source_type)
SELECT DISTINCT ON (i.batch_no)
       i.batch_no, 'FINISHED', i.drug_id, NULL, i.production_date, i.expiry_date,
       COALESCE(i.quality_status, 'AVAILABLE'), 'INVENTORY'
FROM public.sc_inventory i
ORDER BY i.batch_no, i.id
ON CONFLICT (batch_no, batch_type) DO NOTHING;

INSERT INTO sc.batch
(batch_no, batch_type, product_id, material_id, production_date, expiry_date, quality_status, source_type)
SELECT DISTINCT ON (l.batch_no)
       l.batch_no, 'MATERIAL', NULL, l.material_id, l.production_date, l.expiry_date,
       CASE WHEN l.quality_status = 'RELEASED' THEN 'RELEASED' ELSE 'QUARANTINE' END,
       'GRN'
FROM sc.inbound_receipt_line l
WHERE l.material_id IS NOT NULL
ORDER BY l.batch_no, l.id
ON CONFLICT (batch_no, batch_type) DO NOTHING;

ALTER TABLE public.sc_inventory
    ADD COLUMN IF NOT EXISTS unit VARCHAR(20),
    ADD COLUMN IF NOT EXISTS batch_id BIGINT REFERENCES sc.batch(id);

ALTER TABLE sc.inbound_receipt_line
    ADD COLUMN IF NOT EXISTS batch_id BIGINT REFERENCES sc.batch(id);

UPDATE public.sc_inventory i
SET unit = COALESCE(p.unit, '盒')
FROM sales.product p
WHERE p.id = i.drug_id AND i.unit IS NULL;
UPDATE public.sc_inventory SET unit = '盒' WHERE unit IS NULL;

UPDATE public.sc_inventory i
SET batch_id = b.id
FROM sc.batch b
WHERE b.batch_type = 'FINISHED' AND b.batch_no = i.batch_no AND i.batch_id IS NULL;

UPDATE sc.inbound_receipt_line l
SET batch_id = b.id
FROM sc.batch b
WHERE b.batch_type = 'MATERIAL' AND b.batch_no = l.batch_no AND l.batch_id IS NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_sc_inventory_expiry_after_production'
          AND conrelid = 'public.sc_inventory'::regclass
    ) AND NOT EXISTS (
        SELECT 1 FROM public.sc_inventory
        WHERE production_date IS NOT NULL AND expiry_date <= production_date
    ) THEN
        ALTER TABLE public.sc_inventory
            ADD CONSTRAINT ck_sc_inventory_expiry_after_production
            CHECK (production_date IS NULL OR expiry_date > production_date);
    END IF;
END $$;

-- ========== 2. BOM 与报工原料数量 ==========
CREATE TABLE IF NOT EXISTS sc.bom (
    id BIGSERIAL PRIMARY KEY,
    product_id BIGINT NOT NULL REFERENCES sales.product(id),
    material_id BIGINT NOT NULL REFERENCES sc.material(id),
    qty_per_unit NUMERIC(18,6) NOT NULL CHECK (qty_per_unit > 0),
    loss_rate NUMERIC(8,4) NOT NULL DEFAULT 0 CHECK (loss_rate >= 0 AND loss_rate < 1),
    unit VARCHAR(20),
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now(),
    updated_at TIMESTAMP DEFAULT now(),
    UNIQUE (product_id, material_id)
);

-- 演示 BOM 单耗（与现有生产批次产品配套，便于 P1 报工/扣料演示）
INSERT INTO sc.bom (product_id, material_id, qty_per_unit, loss_rate, unit, status)
SELECT v.product_id, v.material_id, v.qty_per_unit, v.loss_rate, m.unit, 'ACTIVE'
FROM (VALUES
    (1, 1, 0.050000, 0.0200),
    (2, 2, 0.080000, 0.0100),
    (3, 2, 0.100000, 0.0100),
    (7, 1, 0.050000, 0.0200),
    (8, 3, 0.100000, 0.0100),
    (12, 4, 0.100000, 0.0100)
) AS v(product_id, material_id, qty_per_unit, loss_rate)
JOIN sc.material m ON m.id = v.material_id
WHERE NOT EXISTS (
    SELECT 1 FROM sc.bom b WHERE b.product_id = v.product_id AND b.material_id = v.material_id
)
ON CONFLICT (product_id, material_id) DO NOTHING;

ALTER TABLE sc.production_report_material
    ALTER COLUMN quantity TYPE NUMERIC(18,4) USING quantity::NUMERIC(18,4);

-- ========== 3. 召回状态机字段 ==========
ALTER TABLE sc.recall_task
    ADD COLUMN IF NOT EXISTS notified_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS notified_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS recalling_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS recalling_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS recovered_qty NUMERIC(18,4) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS recovered_at TIMESTAMP;

-- ========== 4. 退货单流程字段 ==========
ALTER TABLE sc.return_order
    ADD COLUMN IF NOT EXISTS return_type VARCHAR(20) DEFAULT 'SALES_RETURN',
    ADD COLUMN IF NOT EXISTS warehouse_id BIGINT REFERENCES public.md_warehouse(id),
    ADD COLUMN IF NOT EXISTS reason_code VARCHAR(40),
    ADD COLUMN IF NOT EXISTS inspection_result VARCHAR(20),
    ADD COLUMN IF NOT EXISTS inspected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS inspected_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS disposition VARCHAR(20),
    ADD COLUMN IF NOT EXISTS disposed_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS disposed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS refund_amount NUMERIC(14,2) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS finance_status VARCHAR(20) DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS finance_reference VARCHAR(80),
    ADD COLUMN IF NOT EXISTS finance_processed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now(),
    ADD COLUMN IF NOT EXISTS completed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS note VARCHAR(300);

CREATE INDEX IF NOT EXISTS idx_return_order_batch ON sc.return_order(batch_no);
CREATE INDEX IF NOT EXISTS idx_return_order_delivery ON sc.return_order(original_delivery_id);

-- ========== 5. 补货计划动态字段 ==========
ALTER TABLE sc.replenishment_plan
    ADD COLUMN IF NOT EXISTS in_transit_qty NUMERIC(18,4) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS safety_stock_days INT DEFAULT 30,
    ADD COLUMN IF NOT EXISTS lead_time_days INT DEFAULT 7,
    ADD COLUMN IF NOT EXISTS moq NUMERIC(18,4) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS period_sales NUMERIC(18,4) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS last_refreshed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now(),
    ADD COLUMN IF NOT EXISTS po_id BIGINT REFERENCES public.sc_purchase_order(id);

-- 现有静态计划去重后建立业务唯一键
DELETE FROM sc.replenishment_plan a
USING sc.replenishment_plan b
WHERE a.id > b.id
  AND a.product_id = b.product_id
  AND a.warehouse_id = b.warehouse_id;

CREATE UNIQUE INDEX IF NOT EXISTS ux_replenishment_plan_product_wh
    ON sc.replenishment_plan (product_id, warehouse_id);
