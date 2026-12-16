-- V52 2026-12 工资支付演示数据：
-- 生成 28 条已批准（APPROVED）的工资调整，覆盖不同大区/部门，金额合理；
-- 使用 source_type='DEMO_PAYROLL_202612' + source_id 幂等，adjustment_no 唯一；
-- 不写入审批/审计记录（不伪造审批，created_by='演示数据'），不触碰已有批次与奖金数据。
INSERT INTO fin.payroll_adjustment
(adjustment_no, employee_id, rep_id, period_month, adjustment_type, direction, amount, reason, status,
 created_by, source_type, source_id, updated_at)
SELECT v.adjustment_no,
       e.id,
       e.user_id,
       DATE '2026-12-01',
       v.adjustment_type,
       'INCOME',
       v.amount,
       v.reason,
       'APPROVED',
       '演示数据',
       'DEMO_PAYROLL_202612',
       v.source_id,
       now()
FROM (VALUES
    (1,  'E-DEMO-0263', 'PA-DEMO-202612-01', 'BONUS',  2680.00, '2026-12 华东大区销售奖金演示'),
    (2,  'E-DEMO-0643', 'PA-DEMO-202612-02', 'SALARY', 1500.00, '2026-12 华东大区岗位补贴演示'),
    (3,  'E-DEMO-0169', 'PA-DEMO-202612-03', 'BONUS',  2350.00, '2026-12 华南大区销售奖金演示'),
    (4,  'E-DEMO-0549', 'PA-DEMO-202612-04', 'SALARY', 1280.00, '2026-12 华南大区岗位补贴演示'),
    (5,  'E-DEMO-0075', 'PA-DEMO-202612-05', 'BONUS',  2120.00, '2026-12 华北大区销售奖金演示'),
    (6,  'E-DEMO-0455', 'PA-DEMO-202612-06', 'SALARY', 1180.00, '2026-12 华北大区岗位补贴演示'),
    (7,  'E-DEMO-1881', 'PA-DEMO-202612-07', 'BONUS',  1960.00, '2026-12 西南大区销售奖金演示'),
    (8,  'E-DEMO-0361', 'PA-DEMO-202612-08', 'SALARY', 1100.00, '2026-12 西南大区岗位补贴演示'),
    (9,  'E-DEMO-1806', 'PA-DEMO-202612-09', 'BONUS',  1860.00, '2026-12 财务中心绩效奖金演示'),
    (10, 'E-DEMO-0628', 'PA-DEMO-202612-10', 'SALARY',  980.00, '2026-12 财务中心岗位补贴演示'),
    (11, 'E-DEMO-1580', 'PA-DEMO-202612-11', 'BONUS',  1780.00, '2026-12 供应链中心绩效奖金演示'),
    (12, 'E-DEMO-0402', 'PA-DEMO-202612-12', 'SALARY',  920.00, '2026-12 供应链中心岗位补贴演示'),
    (13, 'E-DEMO-1354', 'PA-DEMO-202612-13', 'BONUS',  1680.00, '2026-12 人力资源中心绩效奖金演示'),
    (14, 'E-DEMO-0176', 'PA-DEMO-202612-14', 'SALARY',  860.00, '2026-12 人力资源中心岗位补贴演示'),
    (15, 'E-DEMO-1241', 'PA-DEMO-202612-15', 'BONUS',  1760.00, '2026-12 信息技术部绩效奖金演示'),
    (16, 'E-DEMO-0063', 'PA-DEMO-202612-16', 'SALARY',  950.00, '2026-12 信息技术部岗位补贴演示'),
    (17, 'E-DEMO-1147', 'PA-DEMO-202612-17', 'BONUS',  1620.00, '2026-12 研发中心绩效奖金演示'),
    (18, 'E-DEMO-1869', 'PA-DEMO-202612-18', 'SALARY',  880.00, '2026-12 研发中心岗位补贴演示'),
    (19, 'E-DEMO-1053', 'PA-DEMO-202612-19', 'BONUS',  1540.00, '2026-12 质量管理部绩效奖金演示'),
    (20, 'E-DEMO-1775', 'PA-DEMO-202612-20', 'SALARY',  820.00, '2026-12 质量管理部岗位补贴演示'),
    (21, 'E-DEMO-0959', 'PA-DEMO-202612-21', 'BONUS',  1490.00, '2026-12 市场部绩效奖金演示'),
    (22, 'E-DEMO-0865', 'PA-DEMO-202612-22', 'SALARY',  790.00, '2026-12 行政部岗位补贴演示'),
    (23, 'E-DEMO-0771', 'PA-DEMO-202612-23', 'BONUS',  1420.00, '2026-12 采购部绩效奖金演示'),
    (24, 'E-DEMO-0677', 'PA-DEMO-202612-24', 'SALARY',  760.00, '2026-12 生产中心岗位补贴演示'),
    (25, 'E-DEMO-0583', 'PA-DEMO-202612-25', 'BONUS',  1360.00, '2026-12 仓储物流部绩效奖金演示'),
    (26, 'E-DEMO-0489', 'PA-DEMO-202612-26', 'SALARY',  720.00, '2026-12 医学部岗位补贴演示'),
    (27, 'E-DEMO-0395', 'PA-DEMO-202612-27', 'BONUS',  1310.00, '2026-12 法务部绩效奖金演示'),
    (28, 'E-DEMO-1681', 'PA-DEMO-202612-28', 'SALARY',  690.00, '2026-12 市场部岗位补贴演示')
) AS v(source_id, employee_no, adjustment_no, adjustment_type, amount, reason)
JOIN org.employee e ON e.employee_no = v.employee_no
WHERE COALESCE(e.status, 'ACTIVE') = 'ACTIVE'
  AND NOT EXISTS (
      SELECT 1 FROM fin.payroll_adjustment a
      WHERE a.source_type = 'DEMO_PAYROLL_202612' AND a.source_id = v.source_id
  )
  AND NOT EXISTS (
      SELECT 1 FROM fin.payroll_adjustment a WHERE a.adjustment_no = v.adjustment_no
  )
ON CONFLICT (adjustment_no) DO NOTHING;
