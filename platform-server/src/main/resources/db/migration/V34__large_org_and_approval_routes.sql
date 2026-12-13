-- V34 大型组织与具体审批人：部门树、员工档案、审批路由、IT/HR 演示账号
ALTER TABLE public.md_department
    ADD COLUMN IF NOT EXISTS leader_employee_id BIGINT,
    ADD COLUMN IF NOT EXISTS status VARCHAR(20) DEFAULT 'ACTIVE',
    ADD COLUMN IF NOT EXISTS description VARCHAR(300),
    ADD COLUMN IF NOT EXISTS sort_no INT DEFAULT 0;

ALTER TABLE org.employee
    ADD COLUMN IF NOT EXISTS email VARCHAR(120),
    ADD COLUMN IF NOT EXISTS phone VARCHAR(30),
    ADD COLUMN IF NOT EXISTS job_level VARCHAR(20),
    ADD COLUMN IF NOT EXISTS employment_type VARCHAR(30) DEFAULT 'FULL_TIME',
    ADD COLUMN IF NOT EXISTS work_location VARCHAR(80);

ALTER TABLE oa.request ADD COLUMN IF NOT EXISTS applicant_employee_id BIGINT;
ALTER TABLE oa.request_step ADD COLUMN IF NOT EXISTS approver_id BIGINT;
ALTER TABLE public.biz_approval_step ADD COLUMN IF NOT EXISTS approver_id BIGINT;

-- V13 使用显式 id 插入部门/员工，serial 序列需要先对齐
SELECT setval(pg_get_serial_sequence('public.md_department', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM public.md_department), 1), true);
SELECT setval(pg_get_serial_sequence('org.employee', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM org.employee), 1), true);

CREATE TABLE IF NOT EXISTS org.approval_route (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    request_type VARCHAR(30) NOT NULL,
    department_code VARCHAR(20),
    priority INT DEFAULT 100,
    status VARCHAR(20) DEFAULT 'ACTIVE'
);

CREATE TABLE IF NOT EXISTS org.approval_route_step (
    id BIGSERIAL PRIMARY KEY,
    route_id BIGINT NOT NULL REFERENCES org.approval_route(id),
    step_no INT NOT NULL,
    approver_type VARCHAR(30) NOT NULL,
    approver_employee_id BIGINT,
    role_code VARCHAR(30)
);

-- 新增真实职能部门和销售大区部门
INSERT INTO public.md_department (code, name, type, parent_dept_id, manager, headcount, company_id, region_id, org_level, status, description, sort_no)
VALUES
('HR', '人力资源中心', 'FUNCTION', 4, '王敏', 36, 1, NULL, 2, 'ACTIVE', '招聘、绩效、员工关系、组织发展', 10),
('IT', '信息技术部', 'FUNCTION', 4, '张明', 48, 1, NULL, 2, 'ACTIVE', 'ERP、数据平台、信息安全、OA', 20),
('RND', '研发中心', 'FUNCTION', 4, '赵博', 260, 1, NULL, 2, 'ACTIVE', '创新药与仿制药研发', 30),
('QA', '质量管理部', 'FUNCTION', 4, '周敏', 45, 1, NULL, 2, 'ACTIVE', 'GMP 质量体系与放行', 40),
('MKT', '市场部', 'FUNCTION', 2, '林悦', 52, 1, NULL, 2, 'ACTIVE', '产品策略、学术推广、品牌', 50),
('ADMIN', '行政部', 'FUNCTION', 4, '孙丽', 28, 1, NULL, 2, 'ACTIVE', '行政、后勤、会议', 60),
('PROC', '采购部', 'FUNCTION', 3, '陈刚', 32, 1, NULL, 2, 'ACTIVE', '原料、辅料、包材采购', 70),
('MFG', '生产中心', 'FUNCTION', 4, '吴强', 380, 1, NULL, 2, 'ACTIVE', '固体制剂、口服液生产', 80),
('WMS', '仓储物流部', 'FUNCTION', 3, '徐涛', 64, 1, NULL, 2, 'ACTIVE', '成品仓、原料仓、运输', 90),
('MED', '医学部', 'FUNCTION', 4, '郑雪', 40, 1, NULL, 2, 'ACTIVE', '医学事务、临床研究', 100),
('LEGAL', '法务部', 'FUNCTION', 4, '何静', 18, 1, NULL, 2, 'ACTIVE', '合同、合规、知识产权', 110),
('SALES-EAST', '华东销售部', 'SALES', 2, '李明', 86, 1, 1, 3, 'ACTIVE', '华东区域销售', 120),
('SALES-SOUTH', '华南销售部', 'SALES', 2, '陈强', 72, 1, 2, 3, 'ACTIVE', '华南区域销售', 130),
('SALES-NORTH', '华北销售部', 'SALES', 2, '孙磊', 68, 1, 3, 3, 'ACTIVE', '华北区域销售', 140),
('SALES-SW', '西南销售部', 'SALES', 2, '吴刚', 54, 1, 5, 3, 'ACTIVE', '西南区域销售', 150)
ON CONFLICT (code) DO NOTHING;

-- 演示账号：HR / IT 经理 / IT 小A（密码 demo123，沿用财务账号哈希）
INSERT INTO public.sys_user (id, username, password_hash, department_id, role, email, display_name, pending_promotion, created_at, updated_at)
SELECT 30, 'hrbp', password_hash, 'HR', 'HR', 'hrbp@zhonghuarenkang-demo.com', '王敏', FALSE, now(), now()
FROM public.sys_user WHERE username = 'finance01'
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.sys_user (id, username, password_hash, department_id, role, email, display_name, pending_promotion, created_at, updated_at)
SELECT 31, 'itmanager', password_hash, 'IT', 'DEPT_MANAGER', 'itmanager@zhonghuarenkang-demo.com', '张明', FALSE, now(), now()
FROM public.sys_user WHERE username = 'finance01'
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.sys_user (id, username, password_hash, department_id, role, email, display_name, pending_promotion, created_at, updated_at)
SELECT 32, 'xiaoa', password_hash, 'IT', 'MEMBER', 'xiaoa@zhonghuarenkang-demo.com', '小A', FALSE, now(), now()
FROM public.sys_user WHERE username = 'finance01'
ON CONFLICT (id) DO NOTHING;

SELECT setval(pg_get_serial_sequence('public.sys_user', 'id'), GREATEST((SELECT MAX(id) FROM public.sys_user), 1), true);

-- 部门负责人和 CEO、IT 小A 等关键员工
INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id, hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-EXEC-01', '刘建国', 22, 1, NULL, d.id, 7, 4, NULL, DATE '2018-03-01', 'ACTIVE',
       'liujianguo@zhonghuarenkang-demo.com', '13800000001', 'P9', 'FULL_TIME', '上海'
       FROM public.md_department d WHERE d.code = 'EXEC'
       AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.employee_no = 'E-EXEC-01');

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id, hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-HR-01', '王敏', 30, 1, NULL, d.id, 1, 3, (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2019-06-01', 'ACTIVE',
       'hrbp@zhonghuarenkang-demo.com', '13800000002', 'P7', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'HR'
  AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.employee_no = 'E-HR-01');

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id, hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-IT-01', '张明', 31, 1, NULL, d.id, 1, 3, (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2019-09-01', 'ACTIVE',
       'itmanager@zhonghuarenkang-demo.com', '13800000003', 'P7', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'IT'
  AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.employee_no = 'E-IT-01');

INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id, hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-IT-02', '小A', 32, 1, NULL, d.id, 6, 1, (SELECT id FROM org.employee WHERE employee_no = 'E-IT-01'), DATE '2023-07-01', 'ACTIVE',
       'xiaoa@zhonghuarenkang-demo.com', '13800000004', 'P5', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'IT'
  AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.employee_no = 'E-IT-02');

-- 各新增部门负责人
INSERT INTO org.employee (employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id, hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-' || d.code || '-L',
       CASE d.code WHEN 'RND' THEN '赵博' WHEN 'QA' THEN '周敏' WHEN 'MKT' THEN '林悦'
                   WHEN 'ADMIN' THEN '孙丽' WHEN 'PROC' THEN '陈刚' WHEN 'MFG' THEN '吴强'
                   WHEN 'WMS' THEN '徐涛' WHEN 'MED' THEN '郑雪' WHEN 'LEGAL' THEN '何静'
                   WHEN 'SALES-EAST' THEN '李明' WHEN 'SALES-SOUTH' THEN '陈强'
                   WHEN 'SALES-NORTH' THEN '孙磊' WHEN 'SALES-SW' THEN '吴刚' ELSE d.name END,
       NULL, 1, d.region_id, d.id, 1, 3, (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'),
       DATE '2020-01-01', 'ACTIVE', lower(d.code) || '@zhonghuarenkang-demo.com',
       '1380000' || lpad(d.id::text, 4, '0'), 'P7', 'FULL_TIME', '上海'
FROM public.md_department d
WHERE d.code IN ('RND','QA','MKT','ADMIN','PROC','MFG','WMS','MED','LEGAL','SALES-EAST','SALES-SOUTH','SALES-NORTH','SALES-SW')
  AND NOT EXISTS (SELECT 1 FROM org.employee e WHERE e.employee_no = 'E-' || d.code || '-L');

-- 部门负责人回填
UPDATE public.md_department d
SET leader_employee_id = e.id
FROM org.employee e
WHERE e.employee_no = 'E-' || d.code || '-L';

UPDATE public.md_department d SET leader_employee_id = 1 WHERE d.code = 'FIN';
UPDATE public.md_department d SET leader_employee_id = 2 WHERE d.code = 'SCM';
UPDATE public.md_department d SET leader_employee_id = 3 WHERE d.code = 'SLS';
UPDATE public.md_department d SET leader_employee_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01') WHERE d.code = 'EXEC';

-- 生成 2000 名员工，归属部门、岗位和具体负责人
WITH depts AS (
    SELECT id, code, name, region_id, leader_employee_id,
           row_number() OVER (ORDER BY id) AS rn,
           count(*) OVER () AS total
    FROM public.md_department
    WHERE status = 'ACTIVE'
),
names AS (
    SELECT ARRAY['王','李','张','刘','陈','杨','赵','黄','周','吴','徐','孙','马','朱','胡','郭','何','高','林','罗'] AS surnames,
           ARRAY['伟','芳','敏','静','强','磊','洋','勇','艳','杰','娜','军','秀','丽','明','超','慧','建','文','斌'] AS givens
)
INSERT INTO org.employee
(employee_no, name, company_id, region_id, department_id, position_id, title_id, manager_id, hire_date, status,
 email, phone, job_level, employment_type, work_location)
SELECT 'E-DEMO-' || lpad(gs::text, 4, '0'),
       (SELECT surnames[1 + (gs % 20)] FROM names) || (SELECT givens[1 + ((gs * 3) % 20)] FROM names),
       1, d.region_id, d.id, 1 + (gs % 7), 1 + (gs % 4), d.leader_employee_id,
       DATE '2018-01-01' + ((gs % 2200) || ' day')::interval,
       'ACTIVE', 'emp' || lpad(gs::text, 4, '0') || '@zhonghuarenkang-demo.com',
       '139' || lpad(((gs * 7919) % 100000000)::text, 8, '0'),
       CASE 1 + (gs % 7) WHEN 7 THEN 'P8' WHEN 6 THEN 'P7' WHEN 5 THEN 'P6' WHEN 4 THEN 'P5' ELSE 'P4' END,
       'FULL_TIME', '上海'
FROM generate_series(1, 2000) gs
JOIN depts d ON d.rn = 1 + ((gs - 1) % d.total);

UPDATE public.md_department d
SET headcount = (SELECT count(*) FROM org.employee e WHERE e.department_id = d.id AND e.status = 'ACTIVE');

-- 审批路由：审批步骤落到具体员工/角色
INSERT INTO org.approval_route (code, name, request_type, priority, status)
VALUES
('ROUTE-LEAVE', '请假审批流', 'LEAVE', 10, 'ACTIVE'),
('ROUTE-PERMISSION', '权限申请审批流', 'PERMISSION', 10, 'ACTIVE'),
('ROUTE-PROMOTION', '晋升审批流', 'PROMOTION', 10, 'ACTIVE'),
('ROUTE-SALARY', '调薪审批流', 'SALARY_ADJUST', 10, 'ACTIVE')
ON CONFLICT (code) DO NOTHING;

INSERT INTO org.approval_route_step (route_id, step_no, approver_type)
SELECT r.id, v.step_no, v.approver_type
FROM org.approval_route r
JOIN (VALUES
    ('ROUTE-LEAVE', 1, 'MANAGER'),
    ('ROUTE-LEAVE', 2, 'DEPT_HEAD'),
    ('ROUTE-LEAVE', 3, 'HR'),
    ('ROUTE-PERMISSION', 1, 'MANAGER'),
    ('ROUTE-PERMISSION', 2, 'DEPT_HEAD'),
    ('ROUTE-PERMISSION', 3, 'IT_ADMIN'),
    ('ROUTE-PROMOTION', 1, 'MANAGER'),
    ('ROUTE-PROMOTION', 2, 'DEPT_HEAD'),
    ('ROUTE-PROMOTION', 3, 'HR'),
    ('ROUTE-PROMOTION', 4, 'FINANCE'),
    ('ROUTE-PROMOTION', 5, 'CEO'),
    ('ROUTE-SALARY', 1, 'MANAGER'),
    ('ROUTE-SALARY', 2, 'DEPT_HEAD'),
    ('ROUTE-SALARY', 3, 'HR'),
    ('ROUTE-SALARY', 4, 'FINANCE'),
    ('ROUTE-SALARY', 5, 'CEO')
) AS v(route_code, step_no, approver_type) ON v.route_code = r.code
WHERE NOT EXISTS (
    SELECT 1 FROM org.approval_route_step s WHERE s.route_id = r.id AND s.step_no = v.step_no
);

-- 给已有 OA 申请回填申请人/审批人员工 ID
UPDATE oa.request r SET applicant_employee_id = e.id
FROM org.employee e WHERE e.name = r.applicant_name AND r.applicant_employee_id IS NULL;

UPDATE oa.request_step s SET approver_id = e.id
FROM oa.request r, org.employee e
WHERE s.request_id = r.id AND e.name = s.approver AND s.approver_id IS NULL;
