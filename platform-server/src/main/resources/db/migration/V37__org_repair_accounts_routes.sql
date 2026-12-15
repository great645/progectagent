-- V37 组织/账号/审批路由修复（WP1.3 P0）
-- 目标：
--   1) job_level 与岗位职级对齐；P7 仅保留部门负责人/核心专家，P8+ 仅管理岗
--   2) 重建直属上级：保留 P7/VP 直属 CEO，其余按部门负责人重建
--   3) 按 employee_no 设置部门负责人（含 HR/IT/HQ），修复 V34/V35 硬编码 id
--   4) 补齐部门负责人/VP/HRBP 账号与员工绑定；兼容空库 V36 按 id 改名落空的情况
--   5) 回填审批路由固定审批人、修复 OA 种子自批/错配、回填通用审批步骤审批人
-- 说明：本迁移不物理删除任何已审批/既有业务数据；重复执行安全（幂等）。

-- ---------- 1. 岗位与职级口径 ----------
-- 新增部门负责人岗位（P7），用于承载真实部门负责人，避免与平台管理员等岗位错配
INSERT INTO org.position (code, name, job_level, status)
VALUES ('P-DEPT-HEAD', '部门负责人', 'P7', 'ACTIVE')
ON CONFLICT (code) DO NOTHING;

-- 总经理岗位职级与 CEO 员工（P9）对齐
UPDATE org.position SET job_level = 'P9' WHERE code = 'P-EXEC';

-- ---------- 2. 批量随机员工岗位收口（非管理岗 P4-P6） ----------
-- V34 给随机员工随机分配了销售总监(7)/总经理(8)/副总裁(8)岗位，均属管理岗或 P7+；
-- 对 E-DEMO 随机员工改为非管理岗位，避免继续产生假 P7/P8/P9。
UPDATE org.employee
SET position_id = (SELECT id FROM org.position WHERE code = 'P-SALES-MGR')
WHERE employee_no LIKE 'E-DEMO-%'
  AND position_id = (SELECT id FROM org.position WHERE code = 'P-SALES-DIR');

UPDATE org.employee
SET position_id = (SELECT id FROM org.position WHERE code = 'P-SALES-REP')
WHERE employee_no LIKE 'E-DEMO-%'
  AND position_id IN (SELECT id FROM org.position WHERE code IN ('P-EXEC', 'P-VP'));

-- V34 重复生成的 E-SALES-EAST-L（与 E-SALES-01 李明同名）不作为负责人，收口为非管理岗
UPDATE org.employee
SET position_id = (SELECT id FROM org.position WHERE code = 'P-SALES-MGR')
WHERE employee_no = 'E-SALES-EAST-L';

-- ---------- 3. 部门负责人按 employee_no 设置（修复 V34/V35 硬编码 id） ----------
UPDATE public.md_department d
SET leader_employee_id = e.id
FROM (VALUES
    ('FIN', 'E-FIN-01'),
    ('SLS', 'E-SALES-01'),
    ('SCM', 'E-SCM-01'),
    ('HR', 'E-HR-01'),
    ('IT', 'E-IT-01'),
    ('EXEC', 'E-EXEC-01'),
    ('HQ', 'E-EXEC-01'),
    ('RND', 'E-RND-L'),
    ('QA', 'E-QA-L'),
    ('MKT', 'E-MKT-L'),
    ('ADMIN', 'E-ADMIN-L'),
    ('PROC', 'E-PROC-L'),
    ('MFG', 'E-MFG-L'),
    ('WMS', 'E-WMS-L'),
    ('MED', 'E-MED-L'),
    ('LEGAL', 'E-LEGAL-L'),
    ('SALES-EAST', 'E-SALES-01'),
    ('SALES-SOUTH', 'E-SALES-SOUTH-L'),
    ('SALES-NORTH', 'E-SALES-NORTH-L'),
    ('SALES-SW', 'E-SALES-SW-L')
) AS v(code, employee_no)
JOIN org.employee e ON e.employee_no = v.employee_no
WHERE d.code = v.code;

-- 部门经理姓名字段与负责人保持一致（仅补充空值/明显不一致的沿用历史展示列）
UPDATE public.md_department d
SET manager = COALESCE(NULLIF(e.name, ''), d.manager)
FROM org.employee e
WHERE e.id = d.leader_employee_id
  AND d.code IN ('HR', 'IT', 'HQ');

-- ---------- 4. 真实 P7 / 管理层 / 专家 ----------
-- 真实部门负责人（所有部门 leader，EXEC/HQ 的 CEO 除外）统一 P7、部门负责人岗位、直属 CEO
WITH heads AS (
    SELECT DISTINCT leader_employee_id AS emp_id
    FROM public.md_department
    WHERE leader_employee_id IS NOT NULL
)
UPDATE org.employee e
SET job_level = 'P7',
    position_id = (SELECT id FROM org.position WHERE code = 'P-DEPT-HEAD'),
    manager_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01')
WHERE e.id IN (SELECT emp_id FROM heads)
  AND e.employee_no NOT IN ('E-EXEC-01', 'E-MGT-02', 'E-MGT-03', 'E-MGT-04', 'E-MGT-05',
                            'E-MGT-06', 'E-MGT-07', 'E-MGT-08');

-- CEO：P9，直属上级为空
UPDATE org.employee
SET job_level = 'P9',
    position_id = (SELECT id FROM org.position WHERE code = 'P-EXEC'),
    manager_id = NULL
WHERE employee_no = 'E-EXEC-01';

-- 7 位副总裁：P8，管理岗，直属 CEO
UPDATE org.employee
SET job_level = 'P8',
    position_id = (SELECT id FROM org.position WHERE code = 'P-VP'),
    manager_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01')
WHERE employee_no IN ('E-MGT-02', 'E-MGT-03', 'E-MGT-04', 'E-MGT-05',
                      'E-MGT-06', 'E-MGT-07', 'E-MGT-08');

-- 保留核心专家（V13 种子销售总监 E-SALES-04 孙悦）：P7，岗位 P-SALES-DIR，直属 CEO
UPDATE org.employee
SET job_level = 'P7',
    position_id = (SELECT id FROM org.position WHERE code = 'P-SALES-DIR'),
    manager_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01')
WHERE employee_no = 'E-SALES-04';

-- ---------- 5. 其余员工：职级取自岗位，直属上级取自部门负责人 ----------
UPDATE org.employee e
SET job_level = p.job_level
FROM org.position p
WHERE p.id = e.position_id
  AND e.employee_no NOT IN ('E-EXEC-01', 'E-MGT-02', 'E-MGT-03', 'E-MGT-04', 'E-MGT-05',
                            'E-MGT-06', 'E-MGT-07', 'E-MGT-08', 'E-SALES-04')
  AND e.id NOT IN (SELECT leader_employee_id FROM public.md_department WHERE leader_employee_id IS NOT NULL)
  AND e.employee_no NOT IN ('E-FIN-01', 'E-SCM-01', 'E-HR-01', 'E-IT-01', 'E-SALES-01');

-- 非负责人员工：直属上级 = 本部门负责人；无则父部门负责人；再无则 CEO
UPDATE org.employee e
SET manager_id = COALESCE(
    (SELECT d.leader_employee_id
     FROM public.md_department d
     WHERE d.id = e.department_id
       AND d.leader_employee_id IS NOT NULL
       AND d.leader_employee_id <> e.id),
    (SELECT pd.leader_employee_id
     FROM public.md_department d
     JOIN public.md_department pd ON pd.id = d.parent_dept_id
     WHERE d.id = e.department_id
       AND pd.leader_employee_id IS NOT NULL
       AND pd.leader_employee_id <> e.id),
    (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01')
)
WHERE e.employee_no NOT IN ('E-EXEC-01', 'E-MGT-02', 'E-MGT-03', 'E-MGT-04', 'E-MGT-05',
                            'E-MGT-06', 'E-MGT-07', 'E-MGT-08', 'E-SALES-04')
  AND e.id NOT IN (SELECT leader_employee_id FROM public.md_department WHERE leader_employee_id IS NOT NULL)
  AND e.employee_no NOT IN ('E-FIN-01', 'E-SCM-01', 'E-HR-01', 'E-IT-01', 'E-SALES-01');

-- 负责人/VP/专家直属 CEO（幂等兜底，避免被上一步误改）
UPDATE org.employee
SET manager_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01')
WHERE employee_no IN ('E-MGT-02', 'E-MGT-03', 'E-MGT-04', 'E-MGT-05',
                      'E-MGT-06', 'E-MGT-07', 'E-MGT-08', 'E-SALES-04')
  AND employee_no <> 'E-EXEC-01';

-- ---------- 6. 账号修复与新增 ----------
-- V36 在当前库按 id 20/21/22 改名成功；空库这些 id 不存在，账号仍是 finance01/supply01/manager01。
-- 先按旧 username 改名（仅当新 username 不存在），再按 username 兜底补账号并绑定员工。
UPDATE public.sys_user
SET username = 'chenjing', display_name = '陈静（财务经理）',
    password_hash = '$2a$10$TbsfMZjccmxM4T6sdAb16OHdfw.dBgHFv50BaCNYgq./AqEv9V4x2',
    role = 'FINANCE', department_id = 'FIN', updated_at = now()
WHERE username = 'finance01'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = 'chenjing');

UPDATE public.sys_user
SET username = 'wangqiang', display_name = '王强（供应链经理）',
    password_hash = '$2a$10$PBAMyIintSWR1XG1fka.7OR4cROQwSg82stxrNzV45jG.pmiCIwYe',
    role = 'SUPPLY_CHAIN', department_id = 'SCM', updated_at = now()
WHERE username = 'supply01'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = 'wangqiang');

UPDATE public.sys_user
SET username = 'liujianguo', display_name = '刘建国（总经理）',
    password_hash = '$2a$10$EWghrHd8hFzMNA4J5AVpIekj7zGDIjSrckSUyCVLBqyoymQXpEgOi',
    role = 'MANAGEMENT', department_id = 'EXEC', updated_at = now()
WHERE username = 'manager01'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = 'liujianguo');

UPDATE public.sys_user
SET username = 'wangmin', display_name = '王敏（HR）',
    password_hash = '$2a$10$8667J2c3h2skSmV6p6lQw.g3DQudsCUu2bZrcMvkwqm7EGepl3NZa',
    role = 'HR', department_id = 'HR', updated_at = now()
WHERE username = 'hrbp'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = 'wangmin');

UPDATE public.sys_user
SET username = 'zhangming', display_name = '张明（IT经理）',
    password_hash = '$2a$10$jJ/Jm5OAZPm8bfjNsEXUN.0ppV4mWefpv6tOLddY41kpbLK.hTJF.',
    role = 'DEPT_MANAGER', department_id = 'IT', updated_at = now()
WHERE username = 'itmanager'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = 'zhangming');

-- 核心账号兜底（按 username），密码沿用 V36/admins 的“用户名+demo123”
INSERT INTO public.sys_user
    (username, display_name, password_hash, department_id, role, email, pending_promotion, created_at, updated_at)
SELECT v.username, v.display_name, v.password_hash, v.department_id, v.role, v.email, FALSE, now(), now()
FROM (VALUES
    ('chenjing', '陈静（财务经理）', '$2a$10$TbsfMZjccmxM4T6sdAb16OHdfw.dBgHFv50BaCNYgq./AqEv9V4x2', 'FIN', 'FINANCE', 'finance01@zhonghuarenkang-demo.com'),
    ('wangqiang', '王强（供应链经理）', '$2a$10$PBAMyIintSWR1XG1fka.7OR4cROQwSg82stxrNzV45jG.pmiCIwYe', 'SCM', 'SUPPLY_CHAIN', 'supply01@zhonghuarenkang-demo.com'),
    ('liujianguo', '刘建国（总经理）', '$2a$10$EWghrHd8hFzMNA4J5AVpIekj7zGDIjSrckSUyCVLBqyoymQXpEgOi', 'EXEC', 'MANAGEMENT', 'manager01@zhonghuarenkang-demo.com'),
    ('wangmin', '王敏（HR）', '$2a$10$8667J2c3h2skSmV6p6lQw.g3DQudsCUu2bZrcMvkwqm7EGepl3NZa', 'HR', 'HR', 'hrbp@zhonghuarenkang-demo.com'),
    ('zhangming', '张明（IT经理）', '$2a$10$jJ/Jm5OAZPm8bfjNsEXUN.0ppV4mWefpv6tOLddY41kpbLK.hTJF.', 'IT', 'DEPT_MANAGER', 'itmanager@zhonghuarenkang-demo.com'),
    ('xiaoa', '小A（IT）', '$2a$10$hj2rdQ7jpTraSu4sRHBuhuh25wUC5z6NMN/2qaVhkgVA2ZvTidW7S', 'IT', 'MEMBER', 'xiaoa@zhonghuarenkang-demo.com')
) AS v(username, display_name, password_hash, department_id, role, email)
WHERE NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = v.username);

-- 13 个部门负责人补账号：其中 9 个新建，销售 4 个大区负责人绑定既有销售账号（见下方绑定）
INSERT INTO public.sys_user
    (username, display_name, password_hash, department_id, role, email, pending_promotion, created_at, updated_at)
SELECT v.username, v.display_name, v.password_hash, v.department_id, 'DEPT_MANAGER',
       v.username || '@zhonghuarenkang-demo.com', FALSE, now(), now()
FROM (VALUES
    ('zhaobo', '赵博', '$2a$10$CZ/oK1ZJkAIIzUsq.Ha.zeVuD2BmOlPQkdLd2wHCKhU5DDDqd6Wt.', 'RND'),
    ('zhoumin', '周敏', '$2a$10$rjKOf9t0fQkQSF8AXgFi7uRvpSVoM9ecWDzzue9zAjNYspk/Rxqke', 'QA'),
    ('linyue', '林悦', '$2a$10$maQvCyJe8kwHx.QzDxgnj.IePiZmpSP85jY5JEx7Jl.A7FN37Fuuy', 'MKT'),
    ('sunli', '孙丽', '$2a$10$2YNwArC2nbNx3VMzL.XsJenVlhGYif00qjT3GIchAfDpBB3bZsXtW', 'ADMIN'),
    ('chengang', '陈刚', '$2a$10$D6tkSfhyNiMaoaI3nKzMg.nmUNk/dTeq41c.7NtSPc0Qq.R8N/NCO', 'PROC'),
    ('wuqiang', '吴强', '$2a$10$q5XyPQ31IkHNiYX.BoFtduLDGiodtqL34kHyJybLLhtpmC0YY.YIO', 'MFG'),
    ('xutao', '徐涛', '$2a$10$i4XqhIdqjfwTAq8DgnL4duDf1kmt7eLlHSGfklrAz1gKxHFBIlLs.', 'WMS'),
    ('zhengxue', '郑雪', '$2a$10$/iIPbDP5mwQMj6QDO5f5j.TlLc09SxwjkxrC4F47w2yEmbyta72Y2', 'MED'),
    ('hejing', '何静', '$2a$10$H1c2WW6A6jupUH8lQUzDC.wdtvKqQKUfxTSVLatkVk0MsWSDHfL4y', 'LEGAL')
) AS v(username, display_name, password_hash, department_id)
WHERE NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = v.username);

-- 7 位副总裁账号（管理层）
INSERT INTO public.sys_user
    (username, display_name, password_hash, department_id, role, email, pending_promotion, created_at, updated_at)
SELECT v.username, v.display_name, v.password_hash, 'EXEC', 'MANAGEMENT',
       v.username || '@zhonghuarenkang-demo.com', FALSE, now(), now()
FROM (VALUES
    ('gaoyuan', '高远', '$2a$10$XNwNdvcJJ00wywdkE62y8uwjbZPx0M.sFNXH81oEMjhFRtpVeiZCi'),
    ('guchen', '顾辰', '$2a$10$NMBrc9nyNyPfVovNvuo6POR5sHJIY.HaOxe/BL69d0/81nHG7Mr7e'),
    ('shenlan', '沈岚', '$2a$10$5nybrerkTwDS/fS1D0zJ8.H.5PoPNx3ZKdvDMyiIDZu2COdd4VEYq'),
    ('hansong', '韩松', '$2a$10$aoUjgkZq57uX2Ig6Mp6gxesMhPRz.aRrPgzCASXndbT3y5UQ94C2y'),
    ('yeqing', '叶青', '$2a$10$6oM2s.fIP/BM3RMm2LRPuux2cIxNoT9SS5yLPEqY99wS/zyZqt6bi'),
    ('luolin', '罗琳', '$2a$10$ZbYYG.JWU7aEGY6rdvuMB.daMqUKTtPecnlQH/vWzAFZejizC5REW'),
    ('tangning', '唐宁', '$2a$10$n.O.d7.TaLLNzb6E5FTr3uOEv0/BTzk4OefJBBGwHEpvLGf3afi62')
) AS v(username, display_name, password_hash)
WHERE NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.username = v.username);

-- 关键员工绑定账号（按 username，不依赖 id）
UPDATE org.employee e SET user_id = u.id
FROM (VALUES
    ('E-FIN-01', 'chenjing'),
    ('E-SCM-01', 'wangqiang'),
    ('E-EXEC-01', 'liujianguo'),
    ('E-HR-01', 'wangmin'),
    ('E-IT-01', 'zhangming'),
    ('E-IT-02', 'xiaoa'),
    ('E-SALES-01', 'liming'),
    ('E-RND-L', 'zhaobo'),
    ('E-QA-L', 'zhoumin'),
    ('E-MKT-L', 'linyue'),
    ('E-ADMIN-L', 'sunli'),
    ('E-PROC-L', 'chengang'),
    ('E-MFG-L', 'wuqiang'),
    ('E-WMS-L', 'xutao'),
    ('E-MED-L', 'zhengxue'),
    ('E-LEGAL-L', 'hejing'),
    ('E-MGT-02', 'gaoyuan'),
    ('E-MGT-03', 'guchen'),
    ('E-MGT-04', 'shenlan'),
    ('E-MGT-05', 'hansong'),
    ('E-MGT-06', 'yeqing'),
    ('E-MGT-07', 'luolin'),
    ('E-MGT-08', 'tangning')
) AS v(employee_no, username)
JOIN public.sys_user u ON u.username = v.username
WHERE e.employee_no = v.employee_no;

-- 销售大区负责人绑定既有销售账号（避免重复建号）
UPDATE org.employee e SET user_id = u.id
FROM (VALUES
    ('E-SALES-SOUTH-L', 'chenqiang'),
    ('E-SALES-NORTH-L', 'sunlei'),
    ('E-SALES-SW-L', 'wugang')
) AS v(employee_no, username)
JOIN public.sys_user u ON u.username = v.username
WHERE e.employee_no = v.employee_no
  AND NOT EXISTS (SELECT 1 FROM org.employee x WHERE x.user_id = u.id AND x.id <> e.id);

-- 清理已绑定完成后仍未被任何员工引用的历史占位/旧名账号（不删除任何业务数据）
DELETE FROM public.sys_user u
WHERE u.username IN ('finance01', 'supply01', 'manager01', 'hrbp', 'itmanager')
  AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.user_id = u.id);

-- 序列对齐（新增账号使用 identity）
SELECT setval(pg_get_serial_sequence('public.sys_user', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM public.sys_user), 1), true);

-- ---------- 7. 审批路由固定审批人回填 ----------
UPDATE org.approval_route_step s
SET approver_employee_id = e.id
FROM org.employee e
WHERE s.approver_employee_id IS NULL
  AND e.employee_no = CASE s.approver_type
        WHEN 'HR' THEN 'E-HR-01'
        WHEN 'IT_ADMIN' THEN 'E-IT-01'
        WHEN 'FINANCE' THEN 'E-FIN-01'
        WHEN 'CEO' THEN 'E-EXEC-01'
        ELSE NULL
      END;

UPDATE org.approval_route_step
SET role_code = approver_type
WHERE role_code IS NULL OR role_code = '';

-- 通用审批步骤：为既有步骤行回填具体员工（按角色固定节点）
UPDATE public.biz_approval_step s
SET approver_id = e.id,
    approver = COALESCE(s.approver, e.name)
FROM org.employee e
WHERE s.approver_id IS NULL
  AND e.employee_no = CASE s.step_role
        WHEN 'FINANCE' THEN 'E-FIN-01'
        WHEN 'MANAGEMENT' THEN 'E-EXEC-01'
        WHEN 'HR' THEN 'E-HR-01'
        WHEN 'IT_ADMIN' THEN 'E-IT-01'
        ELSE NULL
      END;

-- ---------- 8. 修复 OA 种子：自批与错配 ----------
-- OA-2026-001 陈静（FIN 负责人）年假：直属上级 CEO -> HR
UPDATE oa.request
SET applicant_employee_id = (SELECT id FROM org.employee WHERE employee_no = 'E-FIN-01'),
    department_code = 'FIN',
    status = 'PENDING', current_step = 1, total_steps = 2, finished_at = NULL
WHERE request_no = 'OA-2026-001';

UPDATE oa.request_step s
SET step_role = 'MANAGER',
    approver_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'),
    approver = '刘建国', status = 'PENDING', comment = NULL, decided_at = NULL
FROM oa.request r
WHERE s.request_id = r.id AND r.request_no = 'OA-2026-001' AND s.step_no = 1;

UPDATE oa.request_step s
SET step_role = 'HR',
    approver_id = (SELECT id FROM org.employee WHERE employee_no = 'E-HR-01'),
    approver = '王敏', status = 'PENDING', comment = NULL, decided_at = NULL
FROM oa.request r
WHERE s.request_id = r.id AND r.request_no = 'OA-2026-001' AND s.step_no = 2;

-- OA-2026-002 王强（SCM 负责人）权限申请：直属上级 CEO（已通过占位） -> IT 负责人
UPDATE oa.request
SET applicant_employee_id = (SELECT id FROM org.employee WHERE employee_no = 'E-SCM-01'),
    department_code = 'SCM',
    status = 'PENDING', current_step = 2, total_steps = 2, finished_at = NULL
WHERE request_no = 'OA-2026-002';

UPDATE oa.request_step s
SET step_role = 'MANAGER',
    approver_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'),
    approver = '刘建国', status = 'APPROVED'
FROM oa.request r
WHERE s.request_id = r.id AND r.request_no = 'OA-2026-002' AND s.step_no = 1;

UPDATE oa.request_step s
SET step_role = 'IT_ADMIN',
    approver_id = (SELECT id FROM org.employee WHERE employee_no = 'E-IT-01'),
    approver = '张明', status = 'PENDING', comment = NULL, decided_at = NULL
FROM oa.request r
WHERE s.request_id = r.id AND r.request_no = 'OA-2026-002' AND s.step_no = 2;

-- OA-2026-004 陈静（FIN 负责人）权限申请：原为陈静自批；改为 CEO -> IT 负责人
UPDATE oa.request
SET applicant_employee_id = (SELECT id FROM org.employee WHERE employee_no = 'E-FIN-01'),
    department_code = 'FIN',
    status = 'PENDING', current_step = 1, total_steps = 2, finished_at = NULL
WHERE request_no = 'OA-2026-004';

UPDATE oa.request_step s
SET step_role = 'MANAGER',
    approver_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'),
    approver = '刘建国', status = 'PENDING', comment = NULL, decided_at = NULL
FROM oa.request r
WHERE s.request_id = r.id AND r.request_no = 'OA-2026-004' AND s.step_no = 1;

UPDATE oa.request_step s
SET step_role = 'IT_ADMIN',
    approver_id = (SELECT id FROM org.employee WHERE employee_no = 'E-IT-01'),
    approver = '张明', status = 'PENDING', comment = NULL, decided_at = NULL
FROM oa.request r
WHERE s.request_id = r.id AND r.request_no = 'OA-2026-004' AND s.step_no = 2;

-- OA 编号序列（避免毫秒时间戳碰撞）
CREATE SEQUENCE IF NOT EXISTS oa.request_no_seq START WITH 1 INCREMENT BY 1;
