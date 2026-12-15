-- V33.1 bootstrap：在 V34/V36 之前准备固定的演示账号 id 20/21/22。
-- 原因：V7 在空库上把 finance01/supply01/manager01 插入为 17/18/19，而 V34 显式使用 user_id=22，
-- V36 又按 id=20/21/22 重命名；空库会在 V34 失败。这里为 20/21/22 建立占位账号（当前库已存在则 no-op），
-- 随后 V36 按 id 重命名，V37 再按 username/员工映射校正绑定。需 `spring.flyway.out-of-order: true` 让当前库应用本迁移。
INSERT INTO public.sys_user (id, username, password_hash, department_id, role, email, display_name, pending_promotion, created_at, updated_at)
SELECT 20, 'bootstrap_fin_20', password_hash, 'FIN', 'FINANCE', 'bootstrap20@zhonghuarenkang-demo.com', 'Bootstrap Finance', FALSE, now(), now()
FROM public.sys_user WHERE username = 'finance01'
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.sys_user (id, username, password_hash, department_id, role, email, display_name, pending_promotion, created_at, updated_at)
SELECT 21, 'bootstrap_scm_21', password_hash, 'SCM', 'SUPPLY_CHAIN', 'bootstrap21@zhonghuarenkang-demo.com', 'Bootstrap Supply', FALSE, now(), now()
FROM public.sys_user WHERE username = 'finance01'
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.sys_user (id, username, password_hash, department_id, role, email, display_name, pending_promotion, created_at, updated_at)
SELECT 22, 'bootstrap_mgr_22', password_hash, 'EXEC', 'MANAGEMENT', 'bootstrap22@zhonghuarenkang-demo.com', 'Bootstrap Manager', FALSE, now(), now()
FROM public.sys_user WHERE username = 'finance01'
ON CONFLICT (id) DO NOTHING;

SELECT setval(pg_get_serial_sequence('public.sys_user', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM public.sys_user), 1), true);
