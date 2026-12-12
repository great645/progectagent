-- V30 供应链扩展：原料、入库验收、生产报工、质量追溯、库存预警

CREATE TABLE IF NOT EXISTS sc.material (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    spec VARCHAR(100),
    unit VARCHAR(20),
    category VARCHAR(30),
    safety_stock INT DEFAULT 0,
    shelf_life_days INT,
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.inbound_receipt (
    id BIGSERIAL PRIMARY KEY,
    receipt_no VARCHAR(50) NOT NULL UNIQUE,
    supplier_id BIGINT REFERENCES public.md_supplier(id),
    purchase_order_id BIGINT REFERENCES public.sc_purchase_order(id),
    warehouse_id BIGINT REFERENCES public.md_warehouse(id),
    receipt_date DATE NOT NULL,
    status VARCHAR(20) DEFAULT 'RECEIVED',
    quality_status VARCHAR(20) DEFAULT 'PENDING',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.inbound_receipt_line (
    id BIGSERIAL PRIMARY KEY,
    receipt_id BIGINT NOT NULL REFERENCES sc.inbound_receipt(id),
    material_id BIGINT NOT NULL REFERENCES sc.material(id),
    batch_no VARCHAR(60) NOT NULL,
    quantity INT NOT NULL,
    unit_cost NUMERIC(12,2),
    production_date DATE,
    expiry_date DATE,
    quality_status VARCHAR(20) DEFAULT 'PENDING'
);

CREATE TABLE IF NOT EXISTS sc.production_order (
    id BIGSERIAL PRIMARY KEY,
    order_no VARCHAR(50) NOT NULL UNIQUE,
    product_id BIGINT REFERENCES sales.product(id),
    planned_qty INT NOT NULL,
    reported_qty INT DEFAULT 0,
    workshop VARCHAR(80),
    status VARCHAR(20) DEFAULT 'PLANNED',
    planned_date DATE,
    completed_date DATE,
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.production_report (
    id BIGSERIAL PRIMARY KEY,
    order_no VARCHAR(50) NOT NULL REFERENCES sc.production_order(order_no),
    product_id BIGINT REFERENCES sales.product(id),
    batch_no VARCHAR(60) NOT NULL,
    report_qty INT NOT NULL,
    material_batch_no VARCHAR(60),
    operator VARCHAR(50),
    report_date DATE NOT NULL,
    quality_status VARCHAR(20) DEFAULT 'PENDING',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.quality_inspection (
    id BIGSERIAL PRIMARY KEY,
    inspection_no VARCHAR(50) NOT NULL UNIQUE,
    batch_no VARCHAR(60) NOT NULL,
    product_id BIGINT REFERENCES sales.product(id),
    inspection_type VARCHAR(30) DEFAULT 'RELEASE',
    result VARCHAR(20) DEFAULT 'PENDING',
    inspected_by VARCHAR(50),
    inspected_at TIMESTAMP,
    note VARCHAR(300)
);

CREATE TABLE IF NOT EXISTS sc.quality_trace (
    id BIGSERIAL PRIMARY KEY,
    batch_no VARCHAR(60) NOT NULL,
    material_batch_no VARCHAR(60),
    production_batch_no VARCHAR(60),
    outbound_delivery_id BIGINT REFERENCES sc.outbound_delivery(id),
    terminal VARCHAR(200),
    trace_level VARCHAR(20) DEFAULT 'FINISHED',
    created_at TIMESTAMP DEFAULT now()
);

CREATE TABLE IF NOT EXISTS sc.inventory_alert (
    id BIGSERIAL PRIMARY KEY,
    alert_no VARCHAR(50) NOT NULL UNIQUE,
    alert_type VARCHAR(30) NOT NULL,
    batch_no VARCHAR(60),
    product_id BIGINT REFERENCES sales.product(id),
    material_id BIGINT REFERENCES sc.material(id),
    severity VARCHAR(20) DEFAULT 'MEDIUM',
    status VARCHAR(20) DEFAULT 'OPEN',
    message VARCHAR(300),
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO sc.material (code, name, spec, unit, category, safety_stock, shelf_life_days)
VALUES
('RM-001', '阿莫西林原料药', 'USP 级', 'kg', '原料药', 800, 730),
('RM-002', '微晶纤维素', 'PH102', 'kg', '辅料', 1200, 1095),
('RM-003', '羟丙甲纤维素', 'E5', 'kg', '辅料', 500, 1095),
('RM-004', '铝塑复合膜', '0.25mm', '卷', '包材', 300, 730),
('RM-005', '药用明胶空心胶囊', '0#', '万粒', '包材', 200, 1095),
('RM-006', '蔗糖', '药用级', 'kg', '辅料', 600, 730),
('RM-007', '对乙酰氨基酚原料', 'USP 级', 'kg', '原料药', 700, 730),
('RM-008', '药用铝箔', '0.02mm', '卷', '包材', 260, 1095)
ON CONFLICT (code) DO NOTHING;

INSERT INTO sc.inbound_receipt (receipt_no, supplier_id, warehouse_id, receipt_date, status, quality_status)
VALUES
('GRN-2026-001', 1, 1, DATE '2026-11-01', 'RECEIVED', 'RELEASED'),
('GRN-2026-002', 2, 2, DATE '2026-11-03', 'RECEIVED', 'RELEASED'),
('GRN-2026-003', 3, 1, DATE '2026-11-05', 'RECEIVED', 'QUARANTINE'),
('GRN-2026-004', 4, 3, DATE '2026-11-08', 'RECEIVED', 'RELEASED')
ON CONFLICT (receipt_no) DO NOTHING;

INSERT INTO sc.inbound_receipt_line (receipt_id, material_id, batch_no, quantity, unit_cost, production_date, expiry_date, quality_status)
SELECT r.id, m.id, 'M-' || m.code || '-2026', 1000 + m.id * 100, 20 + m.id, DATE '2026-10-01', DATE '2028-09-30',
       CASE WHEN r.receipt_no = 'GRN-2026-003' THEN 'QUARANTINE' ELSE 'RELEASED' END
FROM sc.inbound_receipt r
JOIN sc.material m ON m.id = r.id
WHERE NOT EXISTS (SELECT 1 FROM sc.inbound_receipt_line l WHERE l.receipt_id = r.id AND l.material_id = m.id);

INSERT INTO sc.production_order (order_no, product_id, planned_qty, reported_qty, workshop, status, planned_date, completed_date)
VALUES
('MO-2026-001', 1, 12000, 12000, '固体制剂一车间', 'COMPLETED', DATE '2026-10-20', DATE '2026-10-28'),
('MO-2026-002', 2, 9000, 8600, '固体制剂二车间', 'PARTIAL', DATE '2026-10-25', NULL),
('MO-2026-003', 8, 5000, 5000, '口服液车间', 'COMPLETED', DATE '2026-11-01', DATE '2026-11-08'),
('MO-2026-004', 3, 10000, 0, '固体制剂一车间', 'PLANNED', DATE '2026-12-01', NULL)
ON CONFLICT (order_no) DO NOTHING;

INSERT INTO sc.production_report (order_no, product_id, batch_no, report_qty, material_batch_no, operator, report_date, quality_status)
VALUES
('MO-2026-001', 1, 'B20260101', 12000, 'M-RM-001-2026', '张师傅', DATE '2026-10-28', 'RELEASED'),
('MO-2026-002', 2, 'B20260115', 8600, 'M-RM-002-2026', '李师傅', DATE '2026-11-01', 'RELEASED'),
('MO-2026-003', 8, 'B20260201', 5000, 'M-RM-003-2026', '王师傅', DATE '2026-11-08', 'RELEASED')
ON CONFLICT DO NOTHING;

INSERT INTO sc.quality_inspection (inspection_no, batch_no, product_id, inspection_type, result, inspected_by, inspected_at, note)
VALUES
('QC-2026-001', 'B20260101', 1, 'RELEASE', 'PASS', '质量部-陈工', now(), '含量、溶出度、微生物限度符合标准'),
('QC-2026-002', 'B20260115', 2, 'RELEASE', 'PASS', '质量部-陈工', now(), '放行'),
('QC-2026-003', 'B20260201', 8, 'RELEASE', 'HOLD', '质量部-周工', now(), '待稳定性数据复核')
ON CONFLICT (inspection_no) DO NOTHING;

INSERT INTO sc.quality_trace (batch_no, material_batch_no, production_batch_no, outbound_delivery_id, terminal, trace_level)
SELECT 'B20260101', 'M-RM-001-2026', 'MO-2026-001', d.id, '仁泽医院', 'FINISHED'
FROM sc.outbound_delivery d WHERE d.sales_order_id = 1470
  AND NOT EXISTS (SELECT 1 FROM sc.quality_trace t WHERE t.batch_no = 'B20260101' AND t.outbound_delivery_id = d.id);

INSERT INTO sc.quality_trace (batch_no, material_batch_no, production_batch_no, outbound_delivery_id, terminal, trace_level)
SELECT 'B20260115', 'M-RM-002-2026', 'MO-2026-002', d.id, '康宁医院', 'FINISHED'
FROM sc.outbound_delivery d WHERE d.sales_order_id = 1471
  AND NOT EXISTS (SELECT 1 FROM sc.quality_trace t WHERE t.batch_no = 'B20260115' AND t.outbound_delivery_id = d.id);

INSERT INTO sc.inventory_alert (alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
VALUES
('ALT-2026-001', 'NEAR_EXPIRY', 'B20260201', 8, NULL, 'HIGH', 'OPEN', '近效期批次 B20260201 距到期不足 90 天，需优先出库'),
('ALT-2026-002', 'QUALITY_HOLD', 'B20260201', 8, NULL, 'HIGH', 'OPEN', '质量放行状态 HOLD，禁止销售出库'),
('ALT-2026-003', 'LOW_STOCK', NULL, NULL, 1, 'MEDIUM', 'OPEN', '原料药 RM-001 低于安全库存，建议补货'),
('ALT-2026-004', 'EXPIRED_QUALIFICATION', NULL, NULL, NULL, 'HIGH', 'OPEN', '供应商首营资质过期，采购/收货需阻断')
ON CONFLICT (alert_no) DO NOTHING;
