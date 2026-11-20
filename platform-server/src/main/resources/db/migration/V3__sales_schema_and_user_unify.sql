-- ============================================================
-- P3b: 销售表迁入 sales schema；销售用户合并进 public.sys_user
-- ============================================================

CREATE SCHEMA IF NOT EXISTS sales;

-- 1) 销售业务表迁入 sales schema
ALTER TABLE public.sa_sales_region SET SCHEMA sales;
ALTER TABLE sales.sa_sales_region RENAME TO sales_region;

ALTER TABLE public.sa_product SET SCHEMA sales;
ALTER TABLE sales.sa_product RENAME TO product;

ALTER TABLE public.sa_sales_order SET SCHEMA sales;
ALTER TABLE sales.sa_sales_order RENAME TO sales_order;

-- 2) sys_user 补齐销售用户所需列，并允许销售用户没有 department_id
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS display_name VARCHAR(50);
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS region_id BIGINT;
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS email VARCHAR(100);
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS pending_promotion BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE public.sys_user ALTER COLUMN department_id DROP NOT NULL;

-- 3) 销售用户写入 sys_user（id 与 sales_order.rep_id 对齐）
INSERT INTO public.sys_user
    (id, username, password_hash, display_name, role, region_id, email, pending_promotion, created_at, updated_at)
SELECT id,
       username,
       password_hash,
       name,
       role,
       region_id,
       email,
       COALESCE(pending_promotion, FALSE),
       COALESCE(created_at, now()),
       now()
FROM public.sa_sales_rep
ON CONFLICT (id) DO UPDATE SET
    username = EXCLUDED.username,
    password_hash = EXCLUDED.password_hash,
    display_name = EXCLUDED.display_name,
    role = EXCLUDED.role,
    region_id = EXCLUDED.region_id,
    email = EXCLUDED.email,
    pending_promotion = EXCLUDED.pending_promotion;

-- 4) 历史注册用户补齐 display_name
UPDATE public.sys_user
SET display_name = username
WHERE display_name IS NULL OR display_name = '';
ALTER TABLE public.sys_user ALTER COLUMN display_name SET NOT NULL;

-- 5) 推进 sys_user 序列
SELECT setval(pg_get_serial_sequence('public.sys_user', 'id'),
              COALESCE((SELECT MAX(id) FROM public.sys_user), 1));

-- 6) 删除旧的销售用户表（数据已并入 sys_user）
DROP TABLE public.sa_sales_rep;
