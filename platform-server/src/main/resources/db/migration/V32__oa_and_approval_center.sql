-- V32 审批中心扩展：OA 申请、审批人/审批时间、全量审批查询
CREATE SCHEMA IF NOT EXISTS oa;

ALTER TABLE perf.annual_bonus
    ADD COLUMN IF NOT EXISTS dept_approved_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS dept_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS finance_approved_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS finance_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS management_approved_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS management_approved_at TIMESTAMP;

ALTER TABLE fin.budget_proposal
    ADD COLUMN IF NOT EXISTS finance_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS management_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS shareholder_ceo_approved_at TIMESTAMP;

CREATE TABLE IF NOT EXISTS oa.request (
    id BIGSERIAL PRIMARY KEY,
    request_no VARCHAR(50) NOT NULL UNIQUE,
    request_type VARCHAR(30) NOT NULL,
    title VARCHAR(200) NOT NULL,
    content VARCHAR(1000),
    applicant_id BIGINT,
    applicant_name VARCHAR(50) NOT NULL,
    department_code VARCHAR(20),
    start_date DATE,
    end_date DATE,
    days NUMERIC(6,1),
    status VARCHAR(30) DEFAULT 'PENDING',
    current_step INT DEFAULT 1,
    total_steps INT DEFAULT 2,
    created_at TIMESTAMP DEFAULT now(),
    submitted_at TIMESTAMP DEFAULT now(),
    finished_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS oa.request_step (
    id BIGSERIAL PRIMARY KEY,
    request_id BIGINT NOT NULL REFERENCES oa.request(id),
    step_no INT NOT NULL,
    step_role VARCHAR(30),
    approver VARCHAR(50),
    status VARCHAR(20) DEFAULT 'PENDING',
    comment VARCHAR(500),
    decided_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_oa_request_status ON oa.request(status);
CREATE INDEX IF NOT EXISTS idx_oa_request_applicant ON oa.request(applicant_id);

INSERT INTO oa.request
(request_no, request_type, title, content, applicant_name, department_code, start_date, end_date, days, status, current_step, total_steps, submitted_at)
VALUES
('OA-2026-001', 'LEAVE', '年假申请', '申请 2026-12-20 至 2026-12-21 年假 2 天', '陈静', 'FIN', DATE '2026-12-20', DATE '2026-12-21', 2, 'PENDING', 1, 2, now() - interval '3 hour'),
('OA-2026-002', 'PERMISSION', '供应链成本查看权限申请', '因财务成本核算需要，申请查看供应链批次成本与入库数据', '王强', 'SCM', NULL, NULL, NULL, 'PENDING', 2, 2, now() - interval '1 day'),
('OA-2026-003', 'LEAVE', '调休申请', '2026-12-18 调休 1 天', '张伟', 'SLS', DATE '2026-12-18', DATE '2026-12-18', 1, 'APPROVED', 2, 2, now() - interval '2 day'),
('OA-2026-004', 'PERMISSION', '财务凭证导出权限', '申请导出月度凭证与支付计划数据', '陈静', 'FIN', NULL, NULL, NULL, 'PENDING', 1, 2, now() - interval '2 hour')
ON CONFLICT (request_no) DO NOTHING;

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 1, 'DEPT', '部门主管', 'PENDING', NULL, NULL
FROM oa.request r WHERE r.request_no = 'OA-2026-001'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 1);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 2, 'MANAGEMENT', '刘建国', 'PENDING', NULL, NULL
FROM oa.request r WHERE r.request_no = 'OA-2026-001'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 2);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 1, 'DEPT', '部门主管', 'APPROVED', '部门同意', now() - interval '20 hour'
FROM oa.request r WHERE r.request_no = 'OA-2026-002'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 1);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 2, 'MANAGEMENT', '刘建国', 'PENDING', NULL, NULL
FROM oa.request r WHERE r.request_no = 'OA-2026-002'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 2);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 1, 'DEPT', '部门主管', 'APPROVED', '同意', now() - interval '2 day'
FROM oa.request r WHERE r.request_no = 'OA-2026-003'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 1);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 2, 'MANAGEMENT', '刘建国', 'APPROVED', '同意', now() - interval '1 day'
FROM oa.request r WHERE r.request_no = 'OA-2026-003'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 2);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 1, 'FINANCE', '财务主管', 'PENDING', NULL, NULL
FROM oa.request r WHERE r.request_no = 'OA-2026-004'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 1);

INSERT INTO oa.request_step (request_id, step_no, step_role, approver, status, comment, decided_at)
SELECT r.id, 2, 'MANAGEMENT', '刘建国', 'PENDING', NULL, NULL
FROM oa.request r WHERE r.request_no = 'OA-2026-004'
  AND NOT EXISTS (SELECT 1 FROM oa.request_step s WHERE s.request_id = r.id AND s.step_no = 2);
