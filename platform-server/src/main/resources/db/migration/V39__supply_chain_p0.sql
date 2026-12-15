-- V39 供应链 P0：批次/FEFO/质量/原料/预警/召回
-- 目标：
--   1) 质量状态与效期状态分离（status 只表示效期维度，quality_status 只表示质量维度）
--   2) 修复 V30 错链的 quality_trace，按实际出库批次重建
--   3) 补齐演示批次的生产报工/检验放行数据，保留 1471/1472/1473 演示可用
--   4) 原料批次校验数据结构（production_report_material 多对多）与隔离原料一致性
--   5) 预警种子修正、处理人/时间/原因列、召回质量化与冻结
-- 约束：本迁移仅使用 IF NOT EXISTS / ON CONFLICT / 条件 UPDATE，可在当前库与空库重复执行。

-- ========== 1. 列与约束 ==========
ALTER TABLE sc.inventory_alert
    ADD COLUMN IF NOT EXISTS handled_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS handled_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS handle_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

ALTER TABLE sc.recall_task
    ADD COLUMN IF NOT EXISTS recall_type VARCHAR(20) DEFAULT 'QUALITY',
    ADD COLUMN IF NOT EXISTS trigger_source VARCHAR(100),
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS closed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS closed_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS close_note VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

ALTER TABLE sc.outbound_delivery
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80);

-- 同一销售订单只允许一条有效出库单（CANCELLED 后可重新分配）
CREATE UNIQUE INDEX IF NOT EXISTS ux_outbound_delivery_active_order
    ON sc.outbound_delivery (sales_order_id)
    WHERE sales_order_id IS NOT NULL AND status <> 'CANCELLED';

-- 同一工单+批号只允许一条报工记录；批次唯一性在服务层再校验
CREATE UNIQUE INDEX IF NOT EXISTS ux_production_report_order_batch
    ON sc.production_report (order_no, batch_no);

-- 同一批次只允许一条有效召回任务（CLOSED 后可重新发起）
CREATE UNIQUE INDEX IF NOT EXISTS ux_recall_task_active_batch
    ON sc.recall_task (batch_no)
    WHERE batch_no IS NOT NULL AND COALESCE(status, 'OPEN') <> 'CLOSED';

-- 库存非负与锁定数量约束（现有数据满足）
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_sc_inventory_quantity_nonnegative'
          AND conrelid = 'public.sc_inventory'::regclass
    ) THEN
        ALTER TABLE public.sc_inventory
            ADD CONSTRAINT ck_sc_inventory_quantity_nonnegative CHECK (quantity >= 0);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_sc_inventory_locked_nonnegative'
          AND conrelid = 'public.sc_inventory'::regclass
    ) THEN
        ALTER TABLE public.sc_inventory
            ADD CONSTRAINT ck_sc_inventory_locked_nonnegative CHECK (COALESCE(locked_qty, 0) >= 0);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_sc_inventory_locked_le_quantity'
          AND conrelid = 'public.sc_inventory'::regclass
    ) THEN
        ALTER TABLE public.sc_inventory
            ADD CONSTRAINT ck_sc_inventory_locked_le_quantity
                CHECK (quantity >= COALESCE(locked_qty, 0));
    END IF;
END $$;

-- 报工多原料关联（P0 最小多对多；保留 production_report.material_batch_no 兼容旧字段）
CREATE TABLE IF NOT EXISTS sc.production_report_material (
    id BIGSERIAL PRIMARY KEY,
    report_id BIGINT NOT NULL REFERENCES sc.production_report(id) ON DELETE CASCADE,
    material_batch_no VARCHAR(60) NOT NULL,
    quantity INT,
    created_at TIMESTAMP DEFAULT now(),
    UNIQUE (report_id, material_batch_no)
);

-- ========== 2. 演示生产/检验数据补齐（保持旧演示可重复） ==========
INSERT INTO sc.production_order
(order_no, product_id, planned_qty, reported_qty, workshop, status, planned_date)
VALUES
    ('MO-2026-005', 12, 4000, 3800, '口服液车间', 'PARTIAL', DATE '2026-11-10'),
    ('MO-2026-006', 7, 6000, 5400, '固体制剂一车间', 'PARTIAL', DATE '2026-11-12'),
    ('MO-2026-007', 3, 10000, 9800, '固体制剂二车间', 'PARTIAL', DATE '2026-11-15')
ON CONFLICT (order_no) DO NOTHING;

INSERT INTO sc.production_report
(order_no, product_id, batch_no, report_qty, material_batch_no, operator, report_date, quality_status)
VALUES
    ('MO-2026-005', 12, 'B20260325', 3800, 'M-RM-004-2026', '赵师傅', DATE '2026-11-20', 'RELEASED'),
    ('MO-2026-006', 7, 'B20260310', 5400, 'M-RM-001-2026', '孙师傅', DATE '2026-11-22', 'RELEASED'),
    ('MO-2026-007', 3, 'B20260120', 9800, 'M-RM-002-2026', '周师傅', DATE '2026-11-25', 'RELEASED')
ON CONFLICT (order_no, batch_no) DO NOTHING;

-- B20260201：检验 HOLD，报工状态与质量状态保持一致（禁止按已放行销售）
UPDATE sc.production_report
SET quality_status = 'HOLD'
WHERE batch_no = 'B20260201' AND quality_status <> 'HOLD';

-- 为没有检验记录且未过期的库存批次补录 PASS 放行（B20260201 已有 HOLD 不会被补 PASS）
INSERT INTO sc.quality_inspection
(inspection_no, batch_no, product_id, inspection_type, result, inspected_by, inspected_at, note)
SELECT DISTINCT ON (i.batch_no)
       'QC-V39-' || LEFT(i.batch_no, 43), i.batch_no, i.drug_id, 'RELEASE', 'PASS',
       '质量部-系统补录', now(), 'V39 补录：历史演示批次放行记录'
FROM public.sc_inventory i
WHERE i.expiry_date > CURRENT_DATE
  AND NOT EXISTS (SELECT 1 FROM sc.quality_inspection q WHERE q.batch_no = i.batch_no)
ORDER BY i.batch_no, i.id
ON CONFLICT (inspection_no) DO NOTHING;

-- 隔离原料一致性：M-RM-003-2026 保持 QUARANTINE（不得投产）
UPDATE sc.inbound_receipt_line
SET quality_status = 'QUARANTINE'
WHERE batch_no = 'M-RM-003-2026';
UPDATE sc.inbound_receipt
SET quality_status = 'QUARANTINE'
WHERE receipt_no = 'GRN-2026-003';

-- 回填报工-原料关联
INSERT INTO sc.production_report_material (report_id, material_batch_no)
SELECT r.id, r.material_batch_no
FROM sc.production_report r
WHERE r.material_batch_no IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sc.production_report_material m
      WHERE m.report_id = r.id AND m.material_batch_no = r.material_batch_no
  )
ON CONFLICT (report_id, material_batch_no) DO NOTHING;

-- ========== 3. 召回：演示数据质量化 + 冻结库存 ==========
UPDATE sc.recall_task r
SET recall_type = 'QUALITY',
    reason = '质量检验不合格：稳定性数据复核异常（演示质量召回）',
    trigger_source = 'QUALITY_INSPECTION',
    affected_customers = (
        SELECT COUNT(DISTINCT so.customer_name)
        FROM sc.outbound_delivery_batch b
        JOIN sc.outbound_delivery d ON d.id = b.delivery_id
        JOIN sales.sales_order so ON so.id = d.sales_order_id
        WHERE b.batch_no = r.batch_no AND d.status <> 'CANCELLED'
    ),
    updated_at = now()
WHERE recall_no = 'RECALL-DEMO-001';

-- 有效召回冻结库存（quality_status=RECALLED，FEFO 排除）
UPDATE public.sc_inventory i
SET quality_status = 'RECALLED'
WHERE EXISTS (
    SELECT 1 FROM sc.recall_task r
    WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
);

-- ========== 4. 库存状态归一：效期与质量分离 ==========
-- zone_type 修复：仅冷链品种 2/6/8 为 COLD
UPDATE public.sc_inventory
SET zone_type = CASE WHEN drug_id IN (2, 6, 8) THEN 'COLD' ELSE 'NORMAL' END;

-- status 只保留效期维度
UPDATE public.sc_inventory
SET status = CASE
    WHEN expiry_date <= CURRENT_DATE THEN 'EXPIRED'
    WHEN expiry_date <= CURRENT_DATE + 90 THEN 'NEAR_EXPIRY'
    ELSE 'AVAILABLE'
END;

-- quality_status 只保留质量维度：历史把 NEAR_EXPIRY 写进质量状态，这里归一回 AVAILABLE
UPDATE public.sc_inventory
SET quality_status = 'AVAILABLE'
WHERE quality_status IS NULL OR quality_status IN ('NEAR_EXPIRY', 'AVAILABLE');

-- 检验 HOLD/FAIL/REJECTED -> 库存 HOLD
UPDATE public.sc_inventory i
SET quality_status = 'HOLD'
WHERE i.quality_status = 'AVAILABLE'
  AND EXISTS (
      SELECT 1 FROM sc.quality_inspection q
      WHERE q.batch_no = i.batch_no AND q.result IN ('HOLD', 'FAIL', 'REJECTED')
  );

-- 报工 HOLD/REJECTED -> 库存 HOLD
UPDATE public.sc_inventory i
SET quality_status = 'HOLD'
WHERE i.quality_status = 'AVAILABLE'
  AND EXISTS (
      SELECT 1 FROM sc.production_report r
      WHERE r.batch_no = i.batch_no AND r.quality_status IN ('HOLD', 'REJECTED')
  );

-- 召回优先级最高，重新冻结（覆盖前面 HOLD）
UPDATE public.sc_inventory i
SET quality_status = 'RECALLED'
WHERE EXISTS (
    SELECT 1 FROM sc.recall_task r
    WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
);

-- ========== 5. 质量追溯：清理错链、按实际出库批次重建 ==========
-- 删除出库单中不存在对应出库批次的错链（V30 的 B20260115 -> 订单 1471）
DELETE FROM sc.quality_trace t
WHERE t.outbound_delivery_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sc.outbound_delivery_batch b
      WHERE b.delivery_id = t.outbound_delivery_id AND b.batch_no = t.batch_no
  );

-- 去重后建立业务唯一索引
DELETE FROM sc.quality_trace a
USING sc.quality_trace b
WHERE a.id > b.id
  AND a.batch_no = b.batch_no
  AND a.outbound_delivery_id IS NOT DISTINCT FROM b.outbound_delivery_id;

CREATE UNIQUE INDEX IF NOT EXISTS ux_quality_trace_batch_delivery
    ON sc.quality_trace (batch_no, outbound_delivery_id)
    WHERE outbound_delivery_id IS NOT NULL;

-- 终端由销售订单客户派生，修正硬编码终端
UPDATE sc.quality_trace t
SET terminal = so.customer_name
FROM sc.outbound_delivery d
JOIN sales.sales_order so ON so.id = d.sales_order_id
WHERE t.outbound_delivery_id = d.id
  AND (t.terminal IS DISTINCT FROM so.customer_name);

-- 按实际出库批次重建缺失追溯（B20260325/B20260310/B20260120 等）
INSERT INTO sc.quality_trace
(batch_no, material_batch_no, production_batch_no, outbound_delivery_id, terminal, trace_level)
SELECT DISTINCT ON (b.batch_no, d.id)
       b.batch_no,
       (SELECT r.material_batch_no FROM sc.production_report r
        WHERE r.batch_no = b.batch_no ORDER BY r.id LIMIT 1),
       (SELECT r.order_no FROM sc.production_report r
        WHERE r.batch_no = b.batch_no ORDER BY r.id LIMIT 1),
       d.id,
       so.customer_name,
       'FINISHED'
FROM sc.outbound_delivery_batch b
JOIN sc.outbound_delivery d ON d.id = b.delivery_id
LEFT JOIN sales.sales_order so ON so.id = d.sales_order_id
WHERE d.status <> 'CANCELLED'
  AND NOT EXISTS (
      SELECT 1 FROM sc.quality_trace t
      WHERE t.batch_no = b.batch_no AND t.outbound_delivery_id = d.id
  )
ORDER BY b.batch_no, d.id, b.id
ON CONFLICT DO NOTHING;

-- ========== 6. 预警种子修正与规则数据 ==========
-- 旧种子重键到确定性业务键（与 SupplyChainService.syncAlerts 一致）
UPDATE sc.inventory_alert
SET alert_no = 'ALT-NEAR-B20260201'
WHERE alert_no = 'ALT-2026-001'
  AND NOT EXISTS (SELECT 1 FROM sc.inventory_alert x WHERE x.alert_no = 'ALT-NEAR-B20260201');
DELETE FROM sc.inventory_alert
WHERE alert_no = 'ALT-2026-001'
  AND EXISTS (SELECT 1 FROM sc.inventory_alert x WHERE x.alert_no = 'ALT-NEAR-B20260201');

UPDATE sc.inventory_alert
SET alert_no = 'ALT-HOLD-B20260201'
WHERE alert_no = 'ALT-2026-002'
  AND NOT EXISTS (SELECT 1 FROM sc.inventory_alert x WHERE x.alert_no = 'ALT-HOLD-B20260201');
DELETE FROM sc.inventory_alert
WHERE alert_no = 'ALT-2026-002'
  AND EXISTS (SELECT 1 FROM sc.inventory_alert x WHERE x.alert_no = 'ALT-HOLD-B20260201');

-- V30 的 RM-001 低库存种子错误（在库 1100 > 安全库存 800），删除
DELETE FROM sc.inventory_alert WHERE alert_no = 'ALT-2026-003';

UPDATE sc.inventory_alert
SET alert_no = 'ALT-QUAL-3'
WHERE alert_no = 'ALT-2026-004'
  AND NOT EXISTS (SELECT 1 FROM sc.inventory_alert x WHERE x.alert_no = 'ALT-QUAL-3');
DELETE FROM sc.inventory_alert
WHERE alert_no = 'ALT-2026-004'
  AND EXISTS (SELECT 1 FROM sc.inventory_alert x WHERE x.alert_no = 'ALT-QUAL-3');

-- 修正旧种子消息
UPDATE sc.inventory_alert SET message = '近效期批次 B20260201 距到期不足 90 天，需优先出库/处置'
WHERE alert_no = 'ALT-NEAR-B20260201';
UPDATE sc.inventory_alert SET message = '质量放行状态 HOLD/RECALLED，禁止销售出库'
WHERE alert_no = 'ALT-HOLD-B20260201';
UPDATE sc.inventory_alert SET message = '供应商首营资质过期，采购/收货需阻断'
WHERE alert_no = 'ALT-QUAL-3';

-- 过期库存预警
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-EXP-' || LEFT(x.batch_no, 42), 'EXPIRED', x.batch_no, x.product_id, NULL, 'HIGH', 'OPEN',
       '批次 ' || x.batch_no || ' 已过期（有效期 ' || x.expiry_date || '），禁止销售出库'
FROM (
    SELECT i.batch_no, MIN(i.drug_id) AS product_id, MIN(i.expiry_date) AS expiry_date
    FROM public.sc_inventory i
    WHERE i.expiry_date <= CURRENT_DATE AND i.quantity > 0
    GROUP BY i.batch_no
) x
ON CONFLICT (alert_no) DO NOTHING;

-- 近效期预警（90 天内，含锁定/待处理批次）
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-NEAR-' || LEFT(x.batch_no, 41), 'NEAR_EXPIRY', x.batch_no, x.product_id, NULL,
       CASE WHEN x.expiry_date <= CURRENT_DATE + 30 THEN 'HIGH' ELSE 'MEDIUM' END, 'OPEN',
       '批次 ' || x.batch_no || ' 距到期不足 90 天（有效期 ' || x.expiry_date || '），需优先出库/处置'
FROM (
    SELECT i.batch_no, MIN(i.drug_id) AS product_id, MIN(i.expiry_date) AS expiry_date
    FROM public.sc_inventory i
    WHERE i.expiry_date > CURRENT_DATE
      AND i.expiry_date <= CURRENT_DATE + 90
      AND i.quantity > 0
    GROUP BY i.batch_no
) x
ON CONFLICT (alert_no) DO NOTHING;

-- 成品质量 HOLD/隔离/待检预警
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-HOLD-' || LEFT(x.batch_no, 40), 'QUALITY_HOLD', x.batch_no, x.product_id, NULL, 'HIGH', 'OPEN',
       '批次 ' || x.batch_no || ' 质量状态异常（' || x.state || '），禁止销售出库'
FROM (
    SELECT DISTINCT i.batch_no, i.drug_id AS product_id,
           CASE
               WHEN i.quality_status IN ('HOLD', 'QUARANTINE', 'PENDING', 'REJECTED', 'RECALLED')
                   THEN i.quality_status
               ELSE 'INSPECTION_HOLD'
           END AS state
    FROM public.sc_inventory i
    LEFT JOIN sc.quality_inspection q
        ON q.batch_no = i.batch_no AND q.result IN ('HOLD', 'FAIL', 'REJECTED')
    WHERE i.quantity > 0
      AND (
          COALESCE(i.quality_status, 'AVAILABLE') NOT IN ('AVAILABLE', 'NEAR_EXPIRY')
          OR q.result IS NOT NULL
      )
) x
ON CONFLICT (alert_no) DO NOTHING;

-- 有效召回预警
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-RECALL-' || LEFT(r.batch_no, 38), 'RECALL', r.batch_no, r.product_id, NULL, 'HIGH', 'OPEN',
       '批次 ' || r.batch_no || ' 处于质量召回（' || r.recall_no || '），库存冻结并禁止出库'
FROM sc.recall_task r
WHERE COALESCE(r.status, 'OPEN') <> 'CLOSED' AND r.batch_no IS NOT NULL
ON CONFLICT (alert_no) DO NOTHING;

-- 成品低库存预警（按可用库存：未过期、质量可用、未召回、扣除锁定）
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-LOW-P' || p.id, 'LOW_STOCK', NULL, p.id, NULL, 'MEDIUM', 'OPEN',
       '成品 ' || p.name || ' 可用库存 ' || COALESCE(SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)), 0)
           || ' 低于安全库存 6000'
FROM sales.product p
LEFT JOIN public.sc_inventory i
    ON i.drug_id = p.id
   AND i.expiry_date > CURRENT_DATE
   AND COALESCE(i.quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
   AND COALESCE(i.status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
   AND NOT EXISTS (
       SELECT 1 FROM sc.recall_task r
       WHERE r.batch_no = i.batch_no AND COALESCE(r.status, 'OPEN') <> 'CLOSED'
   )
WHERE p.status = 'ACTIVE'
GROUP BY p.id, p.name
HAVING COALESCE(SUM(GREATEST(COALESCE(i.quantity, 0) - COALESCE(i.locked_qty, 0), 0)), 0) < 6000
ON CONFLICT (alert_no) DO NOTHING;

-- 原料低库存预警（按在库已放行未过期量 vs 安全库存）
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-LOW-M' || m.id, 'LOW_STOCK', NULL, NULL, m.id, 'MEDIUM', 'OPEN',
       '原料 ' || m.code || ' ' || m.name || ' 在库可放行量 '
           || COALESCE(SUM(CASE WHEN r.id IS NOT NULL THEN l.quantity ELSE 0 END), 0)
           || ' 低于安全库存 ' || m.safety_stock
FROM sc.material m
LEFT JOIN sc.inbound_receipt_line l
    ON l.material_id = m.id
   AND l.expiry_date > CURRENT_DATE
   AND l.quality_status = 'RELEASED'
LEFT JOIN sc.inbound_receipt r
    ON r.id = l.receipt_id
   AND r.quality_status = 'RELEASED'
   AND COALESCE(r.status, 'RECEIVED') NOT IN ('CANCELLED', 'REJECTED')
WHERE m.status = 'ACTIVE' AND COALESCE(m.safety_stock, 0) > 0
GROUP BY m.id, m.code, m.name, m.safety_stock
HAVING COALESCE(SUM(CASE WHEN r.id IS NOT NULL THEN l.quantity ELSE 0 END), 0) < m.safety_stock
ON CONFLICT (alert_no) DO NOTHING;

-- 原料隔离/未放行预警
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT DISTINCT 'ALT-HOLD-M-' || LEFT(l.batch_no, 38), 'QUALITY_HOLD', l.batch_no, NULL::BIGINT, l.material_id,
       'HIGH', 'OPEN', '原料批次 ' || l.batch_no || ' 未放行/隔离，禁止投产使用'
FROM sc.inbound_receipt_line l
JOIN sc.inbound_receipt r ON r.id = l.receipt_id
WHERE (
        COALESCE(l.quality_status, 'PENDING') <> 'RELEASED'
        OR COALESCE(r.quality_status, 'PENDING') <> 'RELEASED'
      )
  AND COALESCE(r.status, 'RECEIVED') NOT IN ('CANCELLED', 'REJECTED')
  AND l.quantity > 0
ON CONFLICT (alert_no) DO NOTHING;

-- 供应商资质过期预警（按供应商）
INSERT INTO sc.inventory_alert
(alert_no, alert_type, batch_no, product_id, material_id, severity, status, message)
SELECT 'ALT-QUAL-' || q.supplier_id, 'EXPIRED_QUALIFICATION', NULL, NULL, NULL, 'HIGH', 'OPEN',
       '供应商 ' || s.name || ' 首营资质已过期，采购/收货需阻断'
FROM sc.supplier_qualification q
JOIN public.md_supplier s ON s.id = q.supplier_id
WHERE q.expiry_date < CURRENT_DATE
GROUP BY q.supplier_id, s.name
ON CONFLICT (alert_no) DO NOTHING;
