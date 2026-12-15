-- V50 兼容旧演示待审批晋升单：补齐“IT 经理(P6)”岗位及结构化目标，避免 V47 后旧单终审 422。
-- 仅新增演示岗位并回填旧单，不改变申请人当前员工档案。
INSERT INTO org.position (code, name, job_level, status)
SELECT 'P-IT-MGR', 'IT 经理', 'P6', 'ACTIVE'
WHERE NOT EXISTS (SELECT 1 FROM org.position WHERE code = 'P-IT-MGR');

UPDATE oa.request
SET target_position_id = (SELECT id FROM org.position WHERE code = 'P-IT-MGR'),
    target_job_level = 'P6'
WHERE request_type = 'PROMOTION'
  AND status = 'PENDING'
  AND (target_position_id IS NULL OR target_job_level IS NULL)
  AND title LIKE '%小A晋升%';

SELECT setval(pg_get_serial_sequence('org.position', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM org.position), 1), true);
