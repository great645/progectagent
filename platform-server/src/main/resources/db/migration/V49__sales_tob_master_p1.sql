-- V49 Batch 2 P1 销售/ToB/主数据/终端报告最小闭环（WP2.8/2.9，D6/D9/D11）
-- 说明：
-- 1) 本迁移只新增/规范结构与演示元数据，不删除真实业务单据；
-- 2) 不修改 V1-V48；语句在空库全量迁移与当前库均可重复执行；
-- 3) 退货复用 sc.return_order + fin.credit_note（V44/V48），不重复造退货/贷项表。

-- ============================================================
-- 1. 主数据字段与别名映射
-- ============================================================
ALTER TABLE public.md_customer
    ADD COLUMN IF NOT EXISTS credit_hold BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS credit_hold_reason VARCHAR(200),
    ADD COLUMN IF NOT EXISTS party_id VARCHAR(30),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

ALTER TABLE public.md_supplier
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

ALTER TABLE sales.product
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

CREATE INDEX IF NOT EXISTS idx_sales_product_status ON sales.product (status);
CREATE INDEX IF NOT EXISTS idx_md_supplier_status ON public.md_supplier (status);
CREATE INDEX IF NOT EXISTS idx_md_customer_status ON public.md_customer (status);

-- 终端 SKU（HC-*）→ 药品主数据（sales.product）映射
CREATE TABLE IF NOT EXISTS public.md_product_alias (
    id BIGSERIAL PRIMARY KEY,
    alias_code VARCHAR(60) NOT NULL UNIQUE,
    product_id BIGINT NOT NULL REFERENCES sales.product(id),
    source_system VARCHAR(30) DEFAULT 'DDI',
    alias_type VARCHAR(30) DEFAULT 'TERMINAL_SKU',
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT now()
);

INSERT INTO public.md_product_alias (alias_code, product_id, source_system, alias_type)
SELECT 'HC-' || lpad(n::text, 3, '0'), ((n - 1) % 20) + 1, 'DDI', 'TERMINAL_SKU'
FROM generate_series(1, 32) AS n
WHERE EXISTS (SELECT 1 FROM sales.product p WHERE p.id = ((n - 1) % 20) + 1)
ON CONFLICT (alias_code) DO NOTHING;

-- 终端 party_id（HC-P-* / HC-90-*）回填到客户主数据
UPDATE public.md_customer c
SET party_id = x.party_id
FROM (
    SELECT lower(btrim(COALESCE(w.terminal, w.terminal_raw))) AS name_norm,
           MIN(w.party_id) AS party_id
    FROM public.terminal_warning_record w
    WHERE w.party_id IS NOT NULL
      AND COALESCE(w.terminal, w.terminal_raw) IS NOT NULL
    GROUP BY lower(btrim(COALESCE(w.terminal, w.terminal_raw)))
) x
WHERE c.party_id IS NULL
  AND lower(btrim(c.name)) = x.name_norm
  AND NOT EXISTS (
      SELECT 1 FROM public.md_customer c2
      WHERE c2.party_id = x.party_id AND c2.id <> c.id
  );

CREATE UNIQUE INDEX IF NOT EXISTS ux_md_customer_party_id
    ON public.md_customer (party_id) WHERE party_id IS NOT NULL;

-- ============================================================
-- 2. 主数据去重 + 唯一约束（不删除客户/供应商主档，仅规范重复名称）
-- ============================================================
UPDATE public.md_customer SET name = btrim(name) WHERE name IS DISTINCT FROM btrim(name);
WITH ranked AS (
    SELECT id, row_number() OVER (PARTITION BY lower(btrim(name)) ORDER BY id) AS rn
    FROM public.md_customer
    WHERE name IS NOT NULL
)
UPDATE public.md_customer c
SET name = btrim(c.name) || '（重复-' || c.id || '）'
FROM ranked r
WHERE c.id = r.id AND r.rn > 1;

CREATE UNIQUE INDEX IF NOT EXISTS ux_md_customer_name_norm
    ON public.md_customer (lower(btrim(name)));

UPDATE public.md_supplier SET name = btrim(name) WHERE name IS DISTINCT FROM btrim(name);
WITH ranked AS (
    SELECT id, row_number() OVER (PARTITION BY lower(btrim(name)) ORDER BY id) AS rn
    FROM public.md_supplier
    WHERE name IS NOT NULL
)
UPDATE public.md_supplier s
SET name = btrim(s.name) || '（重复-' || s.id || '）'
FROM ranked r
WHERE s.id = r.id AND r.rn > 1;

CREATE UNIQUE INDEX IF NOT EXISTS ux_md_supplier_name_norm
    ON public.md_supplier (lower(btrim(name)));

-- 终端别名：同一别名只保留最早一条有效映射，并加唯一约束
DELETE FROM public.md_terminal_alias a
USING public.md_terminal_alias b
WHERE a.id > b.id
  AND COALESCE(a.status, 'ACTIVE') = 'ACTIVE'
  AND COALESCE(b.status, 'ACTIVE') = 'ACTIVE'
  AND lower(btrim(a.alias_name)) = lower(btrim(b.alias_name));

CREATE UNIQUE INDEX IF NOT EXISTS ux_md_terminal_alias_active_name
    ON public.md_terminal_alias (lower(btrim(alias_name)))
    WHERE COALESCE(status, 'ACTIVE') = 'ACTIVE';
CREATE INDEX IF NOT EXISTS idx_md_terminal_alias_partner
    ON public.md_terminal_alias (partner_id);

-- ============================================================
-- 3. 销售订单 ToB 字段/幂等/索引
-- ============================================================
ALTER TABLE sales.sales_order
    ADD COLUMN IF NOT EXISTS customer_id BIGINT REFERENCES public.md_customer(id),
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(80),
    ADD COLUMN IF NOT EXISTS invoice_id BIGINT REFERENCES public.fin_invoice(id),
    ADD COLUMN IF NOT EXISTS credit_checked_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS transition_note VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now(),
    ADD COLUMN IF NOT EXISTS data_source VARCHAR(30) DEFAULT 'TOB';

-- 旧 3C 演示订单只做来源标记，不删除、不影响财务已生成的 V24 批次发票
UPDATE sales.sales_order
SET data_source = 'LEGACY_3C_DEMO',
    updated_at = COALESCE(updated_at, now())
WHERE order_no LIKE 'ORD-B%'
  AND customer_id IS NULL
  AND data_source <> 'LEGACY_3C_DEMO';

CREATE UNIQUE INDEX IF NOT EXISTS ux_sales_order_idempotency
    ON sales.sales_order (idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_sales_order_customer ON sales.sales_order (customer_id);
CREATE INDEX IF NOT EXISTS idx_sales_order_status ON sales.sales_order (status);
CREATE INDEX IF NOT EXISTS idx_sales_order_rep ON sales.sales_order (rep_id);
CREATE INDEX IF NOT EXISTS idx_fin_credit_note_customer ON fin.credit_note (customer_id);

-- ============================================================
-- 4. 终端排名/SKU 去重、连续编号与唯一约束（V9/V12 重复名次清理）
-- ============================================================
WITH dedup AS (
    SELECT DISTINCT ON (batch_ym, terminal) id, batch_ym, amount2026
    FROM public.terminal_rank
    ORDER BY batch_ym, terminal, id DESC
),
ranked AS (
    SELECT id,
           row_number() OVER (PARTITION BY batch_ym ORDER BY amount2026 DESC NULLS LAST, id) AS rn
    FROM dedup
)
UPDATE public.terminal_rank t
SET rank_no = r.rn
FROM ranked r
WHERE t.id = r.id;

DELETE FROM public.terminal_rank t
WHERE NOT EXISTS (
    SELECT 1 FROM (
        SELECT DISTINCT ON (batch_ym, terminal) id
        FROM public.terminal_rank
        ORDER BY batch_ym, terminal, id DESC
    ) k WHERE k.id = t.id
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_terminal_rank_batch_rank
    ON public.terminal_rank (batch_ym, rank_no);
CREATE UNIQUE INDEX IF NOT EXISTS ux_terminal_rank_batch_terminal
    ON public.terminal_rank (batch_ym, terminal);

WITH dedup AS (
    SELECT DISTINCT ON (batch_ym, product) id, batch_ym, amount2026
    FROM public.sku_rank
    ORDER BY batch_ym, product, id DESC
),
ranked AS (
    SELECT id,
           row_number() OVER (PARTITION BY batch_ym ORDER BY amount2026 DESC NULLS LAST, id) AS rn
    FROM dedup
)
UPDATE public.sku_rank s
SET rank_no = r.rn
FROM ranked r
WHERE s.id = r.id;

DELETE FROM public.sku_rank s
WHERE NOT EXISTS (
    SELECT 1 FROM (
        SELECT DISTINCT ON (batch_ym, product) id
        FROM public.sku_rank
        ORDER BY batch_ym, product, id DESC
    ) k WHERE k.id = s.id
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_sku_rank_batch_rank
    ON public.sku_rank (batch_ym, rank_no);
CREATE UNIQUE INDEX IF NOT EXISTS ux_sku_rank_batch_product
    ON public.sku_rank (batch_ym, product);
