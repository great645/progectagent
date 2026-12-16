-- V53 演示工资调整补齐三级审批链展示数据（仅 DEMO_PAYROLL_202612 种子，不改变已批准状态）
UPDATE fin.payroll_adjustment a
SET direct_approver_employee_id = COALESCE(a.direct_approver_employee_id, e.manager_id),
    direct_approver_name = COALESCE(a.direct_approver_name, mgr.name),
    direct_approved_by = COALESCE(a.direct_approved_by, mgr.name),
    direct_approved_at = COALESCE(a.direct_approved_at, a.updated_at, a.created_at),
    dept_approver_employee_id = COALESCE(a.dept_approver_employee_id, d.leader_employee_id),
    dept_approver_name = COALESCE(a.dept_approver_name, dl.name),
    dept_approved_by = COALESCE(a.dept_approved_by, dl.name),
    dept_approved_at = COALESCE(a.dept_approved_at, a.updated_at, a.created_at)
FROM org.employee e
LEFT JOIN org.employee mgr ON mgr.id = e.manager_id
LEFT JOIN public.md_department d ON d.id = e.department_id
LEFT JOIN org.employee dl ON dl.id = d.leader_employee_id
WHERE a.employee_id = e.id
  AND a.source_type = 'DEMO_PAYROLL_202612';

UPDATE fin.payroll_adjustment a
SET finance_approved_by = COALESCE(a.finance_approved_by, f.name),
    finance_approved_user_id = COALESCE(a.finance_approved_user_id, f.user_id),
    finance_approved_at = COALESCE(a.finance_approved_at, a.updated_at, a.created_at)
FROM org.employee f
WHERE f.employee_no = 'E-FIN-01'
  AND a.source_type = 'DEMO_PAYROLL_202612';
