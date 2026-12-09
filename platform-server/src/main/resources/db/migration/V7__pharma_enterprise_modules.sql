-- ============================================================
-- V7 药企综合管理平台：主数据、财务、供应链、管理层、审批
-- 演示企业：中华人康医药（虚构）
-- ============================================================

-- ---------- 1. 药品主数据（复用 sales.product，补充药企字段） ----------
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS generic_name VARCHAR(120);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS dosage_form VARCHAR(50);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS specification VARCHAR(80);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS unit VARCHAR(20);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS manufacturer VARCHAR(120);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS shelf_life_months INT;
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS storage_condition VARCHAR(80);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS therapeutic_area VARCHAR(50);
ALTER TABLE sales.product ADD COLUMN IF NOT EXISTS gmp_certified BOOLEAN DEFAULT TRUE;

UPDATE sales.product p
SET name = v.name,
    category = v.category,
    sku_code = v.sku,
    generic_name = v.generic_name,
    dosage_form = v.dosage_form,
    specification = v.spec,
    unit = v.unit,
    manufacturer = '中华人康医药股份有限公司',
    shelf_life_months = v.shelf_life,
    storage_condition = v.storage,
    therapeutic_area = v.area,
    gmp_certified = TRUE,
    unit_price = v.price,
    cost = v.cost,
    status = 'ACTIVE'
FROM (VALUES
    (1, '阿莫西林胶囊', '抗感染', 'PH-0001', '阿莫西林', '胶囊剂', '0.25g*24粒', '盒', 24, '常温', '抗感染', 28.00, 15.50),
    (2, '头孢克肟片', '抗感染', 'PH-0002', '头孢克肟', '片剂', '100mg*12片', '盒', 24, '常温', '抗感染', 46.00, 26.00),
    (3, '阿奇霉素分散片', '抗感染', 'PH-0003', '阿奇霉素', '片剂', '0.25g*6片', '盒', 24, '常温', '抗感染', 32.00, 18.00),
    (4, '布洛芬缓释胶囊', '解热镇痛', 'PH-0004', '布洛芬', '胶囊剂', '0.3g*20粒', '盒', 36, '常温', '解热镇痛', 21.00, 11.00),
    (5, '对乙酰氨基酚片', '解热镇痛', 'PH-0005', '对乙酰氨基酚', '片剂', '0.5g*20片', '盒', 36, '常温', '解热镇痛', 12.00, 6.00),
    (6, '奥美拉唑肠溶胶囊', '消化系统', 'PH-0006', '奥美拉唑', '胶囊剂', '20mg*14粒', '盒', 24, '常温', '消化系统', 35.00, 19.00),
    (7, '盐酸二甲双胍片', '糖尿病', 'PH-0007', '二甲双胍', '片剂', '0.5g*30片', '盒', 36, '常温', '内分泌', 18.00, 9.50),
    (8, '阿托伐他汀钙片', '心血管', 'PH-0008', '阿托伐他汀钙', '片剂', '20mg*14片', '盒', 24, '常温', '心血管', 42.00, 23.00),
    (9, '硝苯地平控释片', '心血管', 'PH-0009', '硝苯地平', '控释片', '30mg*7片', '盒', 24, '常温', '心血管', 38.00, 20.00),
    (10, '氯沙坦钾片', '心血管', 'PH-0010', '氯沙坦钾', '片剂', '50mg*14片', '盒', 24, '常温', '心血管', 36.00, 19.00),
    (11, '蒙脱石散', '消化系统', 'PH-0011', '蒙脱石', '散剂', '3g*10袋', '盒', 36, '常温', '消化系统', 24.00, 13.00),
    (12, '连花清瘟胶囊', '中成药', 'PH-0012', '连花清瘟', '胶囊剂', '0.35g*24粒', '盒', 24, '常温', '中成药', 26.00, 14.00),
    (13, '藿香正气口服液', '中成药', 'PH-0013', '藿香正气', '口服液', '10ml*10支', '盒', 24, '常温', '中成药', 22.00, 12.00),
    (14, '复方甘草片', '呼吸系统', 'PH-0014', '复方甘草', '片剂', '100片', '瓶', 36, '常温', '呼吸系统', 16.00, 8.00),
    (15, '布地奈德吸入气雾剂', '呼吸系统', 'PH-0015', '布地奈德', '气雾剂', '200揿', '支', 24, '常温', '呼吸系统', 68.00, 38.00),
    (16, '维生素C片', '维矿', 'PH-0016', '维生素C', '片剂', '100mg*100片', '瓶', 36, '常温', '维矿', 9.00, 4.50),
    (17, '碳酸钙D3片', '维矿', 'PH-0017', '碳酸钙D3', '片剂', '600mg*60片', '瓶', 36, '常温', '维矿', 30.00, 16.00),
    (18, '生理盐水注射液', '输液', 'PH-0018', '氯化钠', '注射液', '500ml', '瓶', 24, '常温', '输液', 6.00, 3.00),
    (19, '葡萄糖注射液', '输液', 'PH-0019', '葡萄糖', '注射液', '500ml:25g', '瓶', 24, '常温', '输液', 7.00, 3.50),
    (20, '一次性使用无菌注射器', '医疗器械', 'PH-0020', '注射器', '医疗器械', '5ml', '支', 60, '常温', '医疗器械', 2.50, 1.20)
) AS v(id, name, category, sku, generic_name, dosage_form, spec, unit, shelf_life, storage, area, price, cost)
WHERE p.id = v.id;

-- ---------- 2. 用户：财务 / 供应链 / 管理层 ----------
INSERT INTO public.sys_user (username, display_name, password_hash, department_id, role, email, pending_promotion, created_at, updated_at)
VALUES
    ('finance01', '陈静（财务经理）', '$2a$10$kBlUlV8mmBV3GjH.KNhtteM5Ur5.pn.9iQVbjlURznqCUf1XLVY5q', 'FIN', 'FINANCE', 'finance01@zhonghuarenkang-demo.com', FALSE, now(), now()),
    ('supply01', '王强（供应链经理）', '$2a$10$kBlUlV8mmBV3GjH.KNhtteM5Ur5.pn.9iQVbjlURznqCUf1XLVY5q', 'SCM', 'SUPPLY_CHAIN', 'supply01@zhonghuarenkang-demo.com', FALSE, now(), now()),
    ('manager01', '刘建国（总经理）', '$2a$10$kBlUlV8mmBV3GjH.KNhtteM5Ur5.pn.9iQVbjlURznqCUf1XLVY5q', 'EXEC', 'MANAGEMENT', 'manager01@zhonghuarenkang-demo.com', FALSE, now(), now())
ON CONFLICT (username) DO NOTHING;

SELECT setval(pg_get_serial_sequence('public.sys_user', 'id'),
              GREATEST((SELECT MAX(id) FROM public.sys_user), 1), true);

-- ---------- 3. 客户主数据 ----------
CREATE TABLE IF NOT EXISTS public.md_customer (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    type VARCHAR(30) NOT NULL,        -- HOSPITAL / PHARMACY / DISTRIBUTOR
    region VARCHAR(30),
    credit_limit NUMERIC(14,2) DEFAULT 0,
    payment_terms_days INT DEFAULT 30,
    contact VARCHAR(50),
    phone VARCHAR(30),
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO public.md_customer (id, code, name, type, region, credit_limit, payment_terms_days, contact, phone)
VALUES
    (1, 'C-001', '北京协和医院', 'HOSPITAL', '华北', 3000000, 60, '李主任', '010-6915****'),
    (2, 'C-002', '上海瑞金医院', 'HOSPITAL', '华东', 2800000, 60, '张主任', '021-6437****'),
    (3, 'C-003', '广州中山一院', 'HOSPITAL', '华南', 2200000, 45, '陈主任', '020-8775****'),
    (4, 'C-004', '成都华西医院', 'HOSPITAL', '西南', 2400000, 60, '王主任', '028-8542****'),
    (5, 'C-005', '武汉同济医院', 'HOSPITAL', '华中', 1800000, 45, '刘主任', '027-8366****'),
    (6, 'C-006', '南京鼓楼医院', 'HOSPITAL', '华东', 1600000, 45, '赵主任', '025-8310****'),
    (7, 'C-007', '杭州浙一医院', 'HOSPITAL', '华东', 1500000, 45, '钱主任', '0571-8723****'),
    (8, 'C-008', '西安交大一院', 'HOSPITAL', '西北', 1200000, 60, '孙主任', '029-8532****'),
    (9, 'C-009', '国药控股北京有限公司', 'DISTRIBUTOR', '华北', 5000000, 30, '周经理', '010-6655****'),
    (10, 'C-010', '华润医药商业集团', 'DISTRIBUTOR', '华南', 4500000, 30, '吴经理', '020-3860****'),
    (11, 'C-011', '九州通医药集团', 'DISTRIBUTOR', '华中', 3800000, 30, '郑经理', '027-8466****'),
    (12, 'C-012', '上海医药分销控股', 'DISTRIBUTOR', '华东', 3500000, 30, '林经理', '021-6374****')
ON CONFLICT (id) DO NOTHING;

-- ---------- 4. 供应商主数据 ----------
CREATE TABLE IF NOT EXISTS public.md_supplier (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    type VARCHAR(30) NOT NULL,        -- API / PACKAGING / LOGISTICS
    contact VARCHAR(50),
    phone VARCHAR(30),
    rating NUMERIC(3,1) DEFAULT 4.5,
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO public.md_supplier (id, code, name, type, contact, phone, rating)
VALUES
    (1, 'S-001', '华北原料药业有限公司', 'API', '马经理', '0311-8899****', 4.8),
    (2, 'S-002', '华东医药辅料有限公司', 'PACKAGING', '朱经理', '021-5799****', 4.6),
    (3, 'S-003', '华南包装材料有限公司', 'PACKAGING', '胡经理', '020-8222****', 4.3),
    (4, 'S-004', '九州通冷链物流有限公司', 'LOGISTICS', '郭经理', '027-8333****', 4.7),
    (5, 'S-005', '上海医药物流中心', 'LOGISTICS', '何经理', '021-6444****', 4.5),
    (6, 'S-006', '成都西部原料药有限公司', 'API', '高经理', '028-8555****', 4.2),
    (7, 'S-007', '南京医药包装有限公司', 'PACKAGING', '罗经理', '025-8666****', 4.4),
    (8, 'S-008', '北京华卫冷链有限公司', 'LOGISTICS', '梁经理', '010-6777****', 4.6)
ON CONFLICT (id) DO NOTHING;

-- ---------- 5. 仓库与部门主数据 ----------
CREATE TABLE IF NOT EXISTS public.md_warehouse (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(30) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    location VARCHAR(120),
    type VARCHAR(30),                 -- CENTRAL / REGIONAL / COLD
    capacity INT,
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

INSERT INTO public.md_warehouse (id, code, name, location, type, capacity)
VALUES
    (1, 'W-001', '北京中心仓', '北京大兴', 'CENTRAL', 120000),
    (2, 'W-002', '上海区域仓', '上海青浦', 'REGIONAL', 80000),
    (3, 'W-003', '广州区域仓', '广州白云', 'REGIONAL', 60000),
    (4, 'W-004', '成都区域仓', '成都双流', 'REGIONAL', 50000)
ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.md_department (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    type VARCHAR(30) NOT NULL,
    manager VARCHAR(50),
    cost_center VARCHAR(30),
    headcount INT DEFAULT 0
);

INSERT INTO public.md_department (id, code, name, type, manager, cost_center, headcount)
VALUES
    (1, 'FIN', '财务中心', 'FINANCE', '陈静', 'CC-FIN-001', 18),
    (2, 'SLS', '销售中心', 'SALES', '黄总', 'CC-SLS-001', 86),
    (3, 'SCM', '供应链中心', 'SUPPLY_CHAIN', '王强', 'CC-SCM-001', 42),
    (4, 'EXEC', '管理层', 'MANAGEMENT', '刘建国', 'CC-EXEC-001', 8)
ON CONFLICT (id) DO NOTHING;

-- ---------- 6. 财务：发票、回款、费用、预算 ----------
CREATE TABLE IF NOT EXISTS public.fin_invoice (
    id BIGSERIAL PRIMARY KEY,
    invoice_no VARCHAR(40) NOT NULL UNIQUE,
    customer_id BIGINT NOT NULL REFERENCES public.md_customer(id),
    drug_id BIGINT NOT NULL REFERENCES sales.product(id),
    amount NUMERIC(14,2) NOT NULL,
    tax_amount NUMERIC(14,2) DEFAULT 0,
    issue_date DATE NOT NULL,
    due_date DATE NOT NULL,
    paid_amount NUMERIC(14,2) DEFAULT 0,
    status VARCHAR(20) NOT NULL,      -- ISSUED / PARTIAL / PAID / OVERDUE
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO public.fin_invoice (invoice_no, customer_id, drug_id, amount, tax_amount, issue_date, due_date, paid_amount, status)
VALUES
    ('INV-2026-001', 1, 1, 186000, 24180, '2026-01-12', '2026-03-13', 186000, 'PAID'),
    ('INV-2026-002', 2, 2, 245000, 31850, '2026-01-18', '2026-03-19', 120000, 'PARTIAL'),
    ('INV-2026-003', 3, 8, 320000, 41600, '2026-01-25', '2026-03-11', 0, 'OVERDUE'),
    ('INV-2026-004', 9, 4, 152000, 19760, '2026-02-05', '2026-03-07', 152000, 'PAID'),
    ('INV-2026-005', 4, 15, 198000, 25740, '2026-02-10', '2026-04-11', 80000, 'PARTIAL'),
    ('INV-2026-006', 5, 6, 96000, 12480, '2026-02-16', '2026-03-18', 96000, 'PAID'),
    ('INV-2026-007', 10, 7, 210000, 27300, '2026-02-22', '2026-03-24', 0, 'OVERDUE'),
    ('INV-2026-008', 6, 9, 135000, 17550, '2026-03-03', '2026-04-17', 135000, 'PAID'),
    ('INV-2026-009', 7, 10, 168000, 21840, '2026-03-08', '2026-04-22', 60000, 'PARTIAL'),
    ('INV-2026-010', 11, 12, 78000, 10140, '2026-03-15', '2026-04-14', 78000, 'PAID'),
    ('INV-2026-011', 1, 5, 92000, 11960, '2026-03-20', '2026-05-19', 0, 'OVERDUE'),
    ('INV-2026-012', 12, 11, 118000, 15340, '2026-03-26', '2026-04-25', 118000, 'PAID'),
    ('INV-2026-013', 2, 3, 142000, 18460, '2026-04-02', '2026-06-01', 70000, 'PARTIAL'),
    ('INV-2026-014', 3, 14, 64000, 8320, '2026-04-09', '2026-05-24', 0, 'OVERDUE'),
    ('INV-2026-015', 4, 16, 56000, 7280, '2026-04-14', '2026-06-13', 56000, 'PAID'),
    ('INV-2026-016', 5, 17, 88000, 11440, '2026-04-18', '2026-06-17', 0, 'OVERDUE'),
    ('INV-2026-017', 9, 18, 30000, 3900, '2026-04-25', '2026-05-25', 30000, 'PAID'),
    ('INV-2026-018', 10, 19, 42000, 5460, '2026-05-04', '2026-06-03', 0, 'ISSUED'),
    ('INV-2026-019', 1, 20, 28000, 3640, '2026-05-08', '2026-06-22', 0, 'ISSUED'),
    ('INV-2026-020', 2, 13, 76000, 9880, '2026-05-12', '2026-06-26', 0, 'ISSUED'),
    ('INV-2026-021', 3, 1, 112000, 14560, '2026-05-16', '2026-07-15', 0, 'ISSUED'),
    ('INV-2026-022', 4, 8, 156000, 20280, '2026-05-20', '2026-07-04', 0, 'ISSUED'),
    ('INV-2026-023', 11, 15, 96000, 12480, '2026-05-24', '2026-06-23', 0, 'ISSUED'),
    ('INV-2026-024', 12, 6, 84000, 10920, '2026-05-28', '2026-06-27', 0, 'ISSUED')
ON CONFLICT (invoice_no) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.fin_payment (
    id BIGSERIAL PRIMARY KEY,
    payment_no VARCHAR(40) NOT NULL UNIQUE,
    invoice_id BIGINT NOT NULL REFERENCES public.fin_invoice(id),
    amount NUMERIC(14,2) NOT NULL,
    payment_date DATE NOT NULL,
    method VARCHAR(20) DEFAULT 'BANK'
);

INSERT INTO public.fin_payment (payment_no, invoice_id, amount, payment_date, method)
VALUES
    ('PAY-2026-001', 1, 186000, '2026-02-20', 'BANK'),
    ('PAY-2026-002', 2, 120000, '2026-02-26', 'BANK'),
    ('PAY-2026-003', 4, 152000, '2026-02-28', 'BANK'),
    ('PAY-2026-004', 6, 96000, '2026-03-12', 'BANK'),
    ('PAY-2026-005', 8, 135000, '2026-04-02', 'BANK'),
    ('PAY-2026-006', 10, 78000, '2026-04-01', 'BANK'),
    ('PAY-2026-007', 12, 118000, '2026-04-15', 'BANK'),
    ('PAY-2026-008', 15, 56000, '2026-05-10', 'BANK'),
    ('PAY-2026-009', 17, 30000, '2026-05-18', 'BANK')
ON CONFLICT (payment_no) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.fin_expense (
    id BIGSERIAL PRIMARY KEY,
    expense_no VARCHAR(40) NOT NULL UNIQUE,
    department_code VARCHAR(20) NOT NULL,
    category VARCHAR(30) NOT NULL,    -- TRAVEL / MARKETING / R&D / LOGISTICS / OFFICE
    amount NUMERIC(14,2) NOT NULL,
    expense_date DATE NOT NULL,
    status VARCHAR(20) DEFAULT 'APPROVED',
    submitted_by VARCHAR(50)
);

INSERT INTO public.fin_expense (expense_no, department_code, category, amount, expense_date, status, submitted_by)
VALUES
    ('EXP-2026-001', 'SLS', 'TRAVEL', 46000, '2026-01-20', 'APPROVED', '黄总'),
    ('EXP-2026-002', 'SLS', 'MARKETING', 128000, '2026-02-14', 'APPROVED', '黄总'),
    ('EXP-2026-003', 'SCM', 'LOGISTICS', 86000, '2026-02-25', 'APPROVED', '王强'),
    ('EXP-2026-004', 'FIN', 'OFFICE', 18000, '2026-03-05', 'APPROVED', '陈静'),
    ('EXP-2026-005', 'SLS', 'TRAVEL', 52000, '2026-03-18', 'APPROVED', '黄总'),
    ('EXP-2026-006', 'SCM', 'LOGISTICS', 94000, '2026-03-28', 'APPROVED', '王强'),
    ('EXP-2026-007', 'SLS', 'MARKETING', 156000, '2026-04-08', 'APPROVED', '黄总'),
    ('EXP-2026-008', 'SCM', 'LOGISTICS', 72000, '2026-04-16', 'APPROVED', '王强'),
    ('EXP-2026-009', 'FIN', 'OFFICE', 22000, '2026-04-22', 'APPROVED', '陈静'),
    ('EXP-2026-010', 'SLS', 'TRAVEL', 61000, '2026-05-06', 'APPROVED', '黄总'),
    ('EXP-2026-011', 'SCM', 'LOGISTICS', 88000, '2026-05-15', 'PENDING', '王强'),
    ('EXP-2026-012', 'SLS', 'MARKETING', 132000, '2026-05-22', 'PENDING', '黄总')
ON CONFLICT (expense_no) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.fin_budget (
    id BIGSERIAL PRIMARY KEY,
    department_code VARCHAR(20) NOT NULL,
    period_month DATE NOT NULL,
    category VARCHAR(30) NOT NULL,
    budget_amount NUMERIC(14,2) NOT NULL,
    UNIQUE (department_code, period_month, category)
);

INSERT INTO public.fin_budget (department_code, period_month, category, budget_amount)
VALUES
    ('SLS', '2026-05-01', 'TRAVEL', 80000),
    ('SLS', '2026-05-01', 'MARKETING', 180000),
    ('SCM', '2026-05-01', 'LOGISTICS', 120000),
    ('FIN', '2026-05-01', 'OFFICE', 30000),
    ('SLS', '2026-04-01', 'TRAVEL', 80000),
    ('SLS', '2026-04-01', 'MARKETING', 150000),
    ('SCM', '2026-04-01', 'LOGISTICS', 100000),
    ('FIN', '2026-04-01', 'OFFICE', 30000)
ON CONFLICT (department_code, period_month, category) DO NOTHING;

-- ---------- 7. 供应链：库存、采购订单 ----------
CREATE TABLE IF NOT EXISTS public.sc_inventory (
    id BIGSERIAL PRIMARY KEY,
    warehouse_id BIGINT NOT NULL REFERENCES public.md_warehouse(id),
    drug_id BIGINT NOT NULL REFERENCES sales.product(id),
    batch_no VARCHAR(50) NOT NULL,
    quantity INT NOT NULL,
    unit_cost NUMERIC(12,2) NOT NULL,
    production_date DATE,
    expiry_date DATE NOT NULL,
    status VARCHAR(20) DEFAULT 'AVAILABLE',
    UNIQUE (warehouse_id, drug_id, batch_no)
);

INSERT INTO public.sc_inventory (warehouse_id, drug_id, batch_no, quantity, unit_cost, production_date, expiry_date, status)
VALUES
    (1, 1, 'B20260101', 12000, 15.50, '2026-01-01', '2027-12-31', 'AVAILABLE'),
    (1, 2, 'B20260115', 8600, 26.00, '2026-01-15', '2027-01-14', 'AVAILABLE'),
    (1, 8, 'B20260201', 4200, 23.00, '2026-02-01', '2026-12-31', 'NEAR_EXPIRY'),
    (1, 15, 'B20260210', 2600, 38.00, '2026-02-10', '2027-02-09', 'AVAILABLE'),
    (2, 3, 'B20260120', 9800, 18.00, '2026-01-20', '2027-01-19', 'AVAILABLE'),
    (2, 6, 'B20260205', 7600, 19.00, '2026-02-05', '2027-02-04', 'AVAILABLE'),
    (2, 9, 'B20260301', 3100, 20.00, '2026-03-01', '2026-11-30', 'NEAR_EXPIRY'),
    (2, 16, 'B20260308', 15000, 4.50, '2026-03-08', '2027-03-07', 'AVAILABLE'),
    (3, 4, 'B20260212', 6800, 11.00, '2026-02-12', '2027-02-11', 'AVAILABLE'),
    (3, 7, 'B20260310', 5400, 9.50, '2026-03-10', '2027-03-09', 'AVAILABLE'),
    (3, 11, 'B20260318', 2600, 13.00, '2026-03-18', '2026-12-15', 'NEAR_EXPIRY'),
    (3, 17, 'B20260401', 3300, 16.00, '2026-04-01', '2027-03-31', 'AVAILABLE'),
    (4, 5, 'B20260220', 18000, 6.00, '2026-02-20', '2027-02-19', 'AVAILABLE'),
    (4, 10, 'B20260305', 4200, 19.00, '2026-03-05', '2027-03-04', 'AVAILABLE'),
    (4, 12, 'B20260325', 3800, 14.00, '2026-03-25', '2027-03-24', 'AVAILABLE'),
    (4, 13, 'B20260410', 2900, 12.00, '2026-04-10', '2027-04-09', 'AVAILABLE'),
    (4, 14, 'B20260420', 2100, 8.00, '2026-04-20', '2026-12-31', 'NEAR_EXPIRY'),
    (1, 18, 'B20260501', 22000, 3.00, '2026-05-01', '2028-04-30', 'AVAILABLE'),
    (2, 19, 'B20260508', 18000, 3.50, '2026-05-08', '2028-05-07', 'AVAILABLE'),
    (3, 20, 'B20260515', 60000, 1.20, '2026-05-15', '2029-05-14', 'AVAILABLE')
ON CONFLICT (warehouse_id, drug_id, batch_no) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.sc_purchase_order (
    id BIGSERIAL PRIMARY KEY,
    po_no VARCHAR(40) NOT NULL UNIQUE,
    supplier_id BIGINT NOT NULL REFERENCES public.md_supplier(id),
    drug_id BIGINT NOT NULL REFERENCES sales.product(id),
    quantity INT NOT NULL,
    unit_cost NUMERIC(12,2) NOT NULL,
    order_date DATE NOT NULL,
    expected_date DATE,
    received_qty INT DEFAULT 0,
    status VARCHAR(20) DEFAULT 'OPEN', -- OPEN / PARTIAL / RECEIVED / CANCELLED
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO public.sc_purchase_order (po_no, supplier_id, drug_id, quantity, unit_cost, order_date, expected_date, received_qty, status)
VALUES
    ('PO-2026-001', 1, 1, 20000, 15.50, '2026-10-08', '2026-11-08', 12000, 'PARTIAL'),
    ('PO-2026-002', 2, 2, 12000, 26.00, '2026-10-15', '2026-11-15', 12000, 'RECEIVED'),
    ('PO-2026-003', 3, 3, 10000, 18.00, '2026-10-20', '2026-11-20', 0, 'OPEN'),
    ('PO-2026-004', 4, 8, 6000, 23.00, '2026-10-25', '2026-11-25', 3000, 'PARTIAL'),
    ('PO-2026-005', 5, 15, 5000, 38.00, '2026-11-01', '2026-12-01', 0, 'OPEN'),
    ('PO-2026-006', 6, 6, 9000, 19.00, '2026-11-05', '2026-12-05', 0, 'OPEN'),
    ('PO-2026-007', 7, 11, 15000, 13.00, '2026-11-08', '2026-12-08', 0, 'OPEN'),
    ('PO-2026-008', 8, 18, 30000, 3.00, '2026-11-10', '2026-12-10', 18000, 'PARTIAL'),
    ('PO-2026-009', 1, 8, 8000, 23.00, '2026-09-20', '2026-10-20', 8000, 'RECEIVED'),
    ('PO-2026-010', 2, 9, 7000, 20.00, '2026-09-25', '2026-10-25', 7000, 'RECEIVED')
ON CONFLICT (po_no) DO NOTHING;

-- ---------- 8. 管理层：审批中心 ----------
CREATE TABLE IF NOT EXISTS public.biz_approval (
    id BIGSERIAL PRIMARY KEY,
    approval_no VARCHAR(40) NOT NULL UNIQUE,
    type VARCHAR(30) NOT NULL,        -- CREDIT_LIMIT / PRICE_DISCOUNT / PURCHASE_ORDER / EXPENSE
    title VARCHAR(200) NOT NULL,
    applicant VARCHAR(50),
    department_code VARCHAR(20),
    amount NUMERIC(14,2),
    status VARCHAR(20) DEFAULT 'PENDING',
    priority VARCHAR(20) DEFAULT 'NORMAL',
    submitted_at TIMESTAMP DEFAULT now()
);

INSERT INTO public.biz_approval (approval_no, type, title, applicant, department_code, amount, status, priority, submitted_at)
VALUES
    ('AP-2026-001', 'CREDIT_LIMIT', '北京协和医院临时提高信用额度 200 万', '黄总', 'SLS', 2000000, 'PENDING', 'HIGH', '2026-11-25 09:20:00'),
    ('AP-2026-002', 'PRICE_DISCOUNT', '上海瑞金医院阿托伐他汀 8% 折让申请', '李明', 'SLS', 120000, 'PENDING', 'NORMAL', '2026-11-25 14:10:00'),
    ('AP-2026-003', 'PURCHASE_ORDER', '华北原料药业阿莫西林原料追加采购', '王强', 'SCM', 620000, 'PENDING', 'HIGH', '2026-11-26 10:05:00'),
    ('AP-2026-004', 'EXPENSE', '华东区学术推广会费用追加', '黄总', 'SLS', 86000, 'PENDING', 'NORMAL', '2026-11-26 16:30:00'),
    ('AP-2026-005', 'CREDIT_LIMIT', '国药控股北京授信额度调整', '陈静', 'FIN', 500000, 'APPROVED', 'HIGH', '2026-11-20 11:00:00'),
    ('AP-2026-006', 'PRICE_DISCOUNT', '广州中山一院连花清瘟批量折让', '李明', 'SLS', 45000, 'APPROVED', 'NORMAL', '2026-11-19 15:30:00'),
    ('AP-2026-007', 'PURCHASE_ORDER', '冷链物流承运商年度框架续签', '王强', 'SCM', 380000, 'APPROVED', 'NORMAL', '2026-11-18 09:40:00'),
    ('AP-2026-008', 'EXPENSE', '财务共享中心系统服务费', '陈静', 'FIN', 24000, 'APPROVED', 'LOW', '2026-11-17 13:20:00')
ON CONFLICT (approval_no) DO NOTHING;
