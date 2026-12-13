-- V33 OA 审批人姓名补齐：审批中心展示具体审批人，而不是只有角色
UPDATE oa.request_step
SET approver = '李明'
WHERE step_role = 'DEPT' AND (approver IS NULL OR approver = '部门主管');

UPDATE oa.request_step
SET approver = '陈静'
WHERE step_role = 'FINANCE' AND (approver IS NULL OR approver = '财务主管');

UPDATE oa.request_step
SET approver = '刘建国'
WHERE step_role = 'MANAGEMENT' AND (approver IS NULL OR approver = '管理层');
