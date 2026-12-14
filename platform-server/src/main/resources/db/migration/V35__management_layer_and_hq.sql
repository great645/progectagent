-- V35 管理层收口：管理层只保留 CEO/VP/高管；职能部门归集团总部，不再挂在管理层下
INSERT INTO public.md_department (code, name, type, parent_dept_id, manager, headcount, company_id, region_id, org_level, status, description, sort_no)
SELECT 'HQ', '集团总部', 'FUNCTION', NULL, '刘建国', 0, 1, NULL, 1, 'ACTIVE', '集团职能中心与共享平台', 1
WHERE NOT EXISTS (SELECT 1 FROM public.md_department WHERE code = 'HQ');

-- 财务、人力、IT、研发、质量、行政、生产、医学、法务归集团总部
UPDATE public.md_department
SET parent_dept_id = (SELECT id FROM public.md_department WHERE code = 'HQ'),
    org_level = 2
WHERE code IN ('FIN','HR','IT','RND','QA','MKT','ADMIN','MFG','MED','LEGAL');

-- 管理层的批量演示员工移除，管理层只保留高管
DELETE FROM org.employee
WHERE employee_no LIKE 'E-DEMO-%'
  AND department_id = (SELECT id FROM public.md_department WHERE code = 'EXEC');

-- 增加副总裁岗位
SELECT setval(pg_get_serial_sequence('org.position', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM org.position), 1), true);
INSERT INTO org.position (code, name, job_level, status)
SELECT 'P-VP', '副总裁', 'P8', 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM org.position WHERE code = 'P-VP');

-- 管理层小团队：CEO + 各职能 VP（可兼任职能负责人，但管理层编制只算高管）
INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-02', '高远', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2019-04-01', 'ACTIVE',
       'gaoyuan@zhonghuarenkang-demo.com', '13800000101', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-02');

INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-03', '顾辰', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2020-02-01', 'ACTIVE',
       'guchen@zhonghuarenkang-demo.com', '13800000102', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-03');

INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-04', '沈岚', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2019-08-01', 'ACTIVE',
       'shenlan@zhonghuarenkang-demo.com', '13800000103', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-04');

INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-05', '韩松', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2020-06-01', 'ACTIVE',
       'hansong@zhonghuarenkang-demo.com', '13800000104', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-05');

INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-06', '叶青', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2021-01-01', 'ACTIVE',
       'yeqing@zhonghuarenkang-demo.com', '13800000105', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-06');

INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-07', '罗琳', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2020-11-01', 'ACTIVE',
       'luolin@zhonghuarenkang-demo.com', '13800000106', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-07');

INSERT INTO org.employee
(employee_no, name, user_id, company_id, region_id, department_id, position_id, title_id, manager_id,
 hire_date, status, email, phone, job_level, employment_type, work_location)
SELECT 'E-MGT-08', '唐宁', NULL, 1, NULL, d.id, (SELECT id FROM org.position WHERE code = 'P-VP'), 4,
       (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01'), DATE '2021-05-01', 'ACTIVE',
       'tangning@zhonghuarenkang-demo.com', '13800000107', 'P8', 'FULL_TIME', '上海'
FROM public.md_department d WHERE d.code = 'EXEC'
  AND NOT EXISTS (SELECT 1 FROM org.employee WHERE employee_no = 'E-MGT-08');

UPDATE public.md_department d
SET headcount = (SELECT count(*) FROM org.employee e WHERE e.department_id = d.id AND e.status = 'ACTIVE')
WHERE d.code IN ('EXEC','HQ','FIN','HR','IT','RND','QA','MKT','ADMIN','MFG','MED','LEGAL','SCM','SLS');
