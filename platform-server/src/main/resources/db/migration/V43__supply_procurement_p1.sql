-- V43 供应链采购/验收/供应商 P1
-- 目标：
--   1) PO 支持原料/成品行项目（sc.purchase_order_line），保留现有成品 PO 兼容
--   2) PO 审批/资质快照/特批留痕字段
--   3) GRN 收货/放行/驳回字段与行项目关联 PO 行
--   4) 原料批次库存台账 sc.material_inventory（放行后增加，供生产 BOM 扣减与低库存规则使用）
--   5) 供应商资质/绩效唯一约束与参数化周期基础

-- ========== 1. 采购订单头扩展 ==========
ALTER TABLE public.sc_purchase_order
    ADD COLUMN IF NOT EXISTS purchase_type VARCHAR(20) DEFAULT 'FINISHED',
    ADD COLUMN IF NOT EXISTS material_id BIGINT REFERENCES sc.material(id),
    ADD COLUMN IF NOT EXISTS warehouse_id BIGINT REFERENCES public.md_warehouse(id),
    ADD COLUMN IF NOT EXISTS approval_status VARCHAR(20) DEFAULT 'APPROVED',
    ADD COLUMN IF NOT EXISTS approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS special_approval BOOLEAN DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS special_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now(),
    ADD COLUMN IF NOT EXISTS closed_at TIMESTAMP;

-- 原料 PO 不需要成品 drug_id
ALTER TABLE public.sc_purchase_order ALTER COLUMN drug_id DROP NOT NULL;
UPDATE public.sc_purchase_order SET purchase_type = 'FINISHED' WHERE purchase_type IS NULL;
UPDATE public.sc_purchase_order SET approval_status = 'APPROVED' WHERE approval_status IS NULL;

-- ========== 2. 采购订单行 ==========
CREATE TABLE IF NOT EXISTS sc.purchase_order_line (
    id BIGSERIAL PRIMARY KEY,
    po_id BIGINT NOT NULL REFERENCES public.sc_purchase_order(id) ON DELETE CASCADE,
    line_no INT NOT NULL DEFAULT 1,
    line_type VARCHAR(20) NOT NULL DEFAULT 'FINISHED',
    material_id BIGINT REFERENCES sc.material(id),
    drug_id BIGINT REFERENCES sales.product(id),
    quantity NUMERIC(18,4) NOT NULL CHECK (quantity > 0),
    unit_cost NUMERIC(14,4) NOT NULL DEFAULT 0 CHECK (unit_cost >= 0),
    received_qty NUMERIC(18,4) NOT NULL DEFAULT 0 CHECK (received_qty >= 0),
    unit VARCHAR(20),
    expected_date DATE,
    status VARCHAR(20) DEFAULT 'OPEN',
    created_at TIMESTAMP DEFAULT now(),
    updated_at TIMESTAMP DEFAULT now(),
    UNIQUE (po_id, line_no),
    CHECK (
        (line_type = 'MATERIAL' AND material_id IS NOT NULL AND drug_id IS NULL)
        OR (line_type = 'FINISHED' AND drug_id IS NOT NULL AND material_id IS NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_po_line_po ON sc.purchase_order_line(po_id);
CREATE INDEX IF NOT EXISTS idx_po_line_material ON sc.purchase_order_line(material_id);
CREATE INDEX IF NOT EXISTS idx_po_line_drug ON sc.purchase_order_line(drug_id);

-- 兼容现有 PO：每张旧 PO 回填一条成品行
INSERT INTO sc.purchase_order_line
(po_id, line_no, line_type, material_id, drug_id, quantity, unit_cost, received_qty, expected_date, status)
SELECT po.id, 1, 'FINISHED', NULL, po.drug_id, po.quantity, po.unit_cost,
       COALESCE(po.received_qty, 0), po.expected_date,
       CASE WHEN COALESCE(po.received_qty, 0) >= po.quantity THEN 'RECEIVED'
            WHEN COALESCE(po.received_qty, 0) > 0 THEN 'PARTIAL'
            ELSE 'OPEN' END
FROM public.sc_purchase_order po
WHERE po.drug_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sc.purchase_order_line l WHERE l.po_id = po.id)
ON CONFLICT (po_id, line_no) DO NOTHING;

-- ========== 3. 入库验收（GRN）扩展 ==========
ALTER TABLE sc.inbound_receipt
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS received_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS released_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS released_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

ALTER TABLE sc.inbound_receipt_line
    ADD COLUMN IF NOT EXISTS drug_id BIGINT REFERENCES sales.product(id),
    ADD COLUMN IF NOT EXISTS po_line_id BIGINT REFERENCES sc.purchase_order_line(id),
    ADD COLUMN IF NOT EXISTS unit VARCHAR(20),
    ADD COLUMN IF NOT EXISTS accepted_qty NUMERIC(18,4);

-- 原料/包材数量支持小数（kg/卷）
ALTER TABLE sc.inbound_receipt_line
    ALTER COLUMN quantity TYPE NUMERIC(18,4) USING quantity::NUMERIC(18,4);

-- 成品 GRN 行不再强制 material_id
ALTER TABLE sc.inbound_receipt_line ALTER COLUMN material_id DROP NOT NULL;

UPDATE sc.inbound_receipt_line
SET accepted_qty = quantity
WHERE accepted_qty IS NULL AND quality_status = 'RELEASED';

CREATE INDEX IF NOT EXISTS idx_inbound_receipt_po ON sc.inbound_receipt(purchase_order_id);
CREATE INDEX IF NOT EXISTS idx_inbound_line_po_line ON sc.inbound_receipt_line(po_line_id);

-- ========== 4. 原料批次库存台账 ==========
CREATE TABLE IF NOT EXISTS sc.material_inventory (
    id BIGSERIAL PRIMARY KEY,
    material_id BIGINT NOT NULL REFERENCES sc.material(id),
    warehouse_id BIGINT REFERENCES public.md_warehouse(id),
    batch_no VARCHAR(60) NOT NULL,
    receipt_id BIGINT REFERENCES sc.inbound_receipt(id),
    receipt_line_id BIGINT REFERENCES sc.inbound_receipt_line(id),
    quantity NUMERIC(18,4) NOT NULL DEFAULT 0 CHECK (quantity >= 0),
    locked_qty NUMERIC(18,4) NOT NULL DEFAULT 0 CHECK (locked_qty >= 0),
    unit_cost NUMERIC(14,4),
    production_date DATE,
    expiry_date DATE,
    quality_status VARCHAR(20) DEFAULT 'PENDING',
    status VARCHAR(20) DEFAULT 'QUARANTINE',
    supplier_id BIGINT REFERENCES public.md_supplier(id),
    created_at TIMESTAMP DEFAULT now(),
    updated_at TIMESTAMP DEFAULT now(),
    UNIQUE (warehouse_id, material_id, batch_no),
    CHECK (quantity >= locked_qty)
);

CREATE INDEX IF NOT EXISTS idx_material_inventory_batch ON sc.material_inventory(batch_no);
CREATE INDEX IF NOT EXISTS idx_material_inventory_material ON sc.material_inventory(material_id);

-- 由现有入库行初始化原料批次库存（隔离/过期继续不可用）
INSERT INTO sc.material_inventory
(material_id, warehouse_id, batch_no, receipt_id, receipt_line_id, quantity, locked_qty,
 unit_cost, production_date, expiry_date, quality_status, status, supplier_id)
SELECT l.material_id, r.warehouse_id, l.batch_no, r.id, l.id, l.quantity, 0,
       l.unit_cost, l.production_date, l.expiry_date,
       CASE WHEN l.quality_status = 'RELEASED'
                 AND COALESCE(r.quality_status, 'PENDING') = 'RELEASED'
                 AND (l.expiry_date IS NULL OR l.expiry_date > CURRENT_DATE)
            THEN 'RELEASED' ELSE 'QUARANTINE' END,
       CASE WHEN l.quality_status = 'RELEASED'
                 AND COALESCE(r.quality_status, 'PENDING') = 'RELEASED'
                 AND (l.expiry_date IS NULL OR l.expiry_date > CURRENT_DATE)
            THEN 'AVAILABLE' ELSE 'QUARANTINE' END,
       r.supplier_id
FROM sc.inbound_receipt_line l
JOIN sc.inbound_receipt r ON r.id = l.receipt_id
WHERE l.material_id IS NOT NULL
ON CONFLICT (warehouse_id, material_id, batch_no) DO NOTHING;

-- ========== 5. 供应商资质/绩效约束 ==========
CREATE UNIQUE INDEX IF NOT EXISTS ux_supplier_qualification_license
    ON sc.supplier_qualification (supplier_id, license_type, license_no)
    WHERE license_no IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS ux_supplier_eval_period
    ON sc.supplier_eval (supplier_id, period_month);

-- 资质预警 30/60/90 天基础：补充更新时间列
ALTER TABLE sc.supplier_qualification
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();
