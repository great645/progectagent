-- V41 WP1.5/WP1.6 奖金/预算/费用/成本入账 P0
-- 奖金事实表快照与唯一约束、预算唯一当前提案与月度下发、费用来源唯一与真实审批人、演示数据修正

-- ===================== 1) 表结构扩展 =====================

ALTER TABLE perf.monthly_bonus
    ADD COLUMN IF NOT EXISTS rule_id BIGINT,
    ADD COLUMN IF NOT EXISTS scheme_id BIGINT,
    ADD COLUMN IF NOT EXISTS collection_threshold NUMERIC(6,2),
    ADD COLUMN IF NOT EXISTS gross_margin_floor NUMERIC(6,2),
    ADD COLUMN IF NOT EXISTS clawback_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS net_amount NUMERIC(14,2),
    ADD COLUMN IF NOT EXISTS payroll_adjustment_id BIGINT,
    ADD COLUMN IF NOT EXISTS generated_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS generated_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

ALTER TABLE perf.annual_bonus
    ADD COLUMN IF NOT EXISTS rule_id BIGINT,
    ADD COLUMN IF NOT EXISTS scheme_id BIGINT,
    ADD COLUMN IF NOT EXISTS clawback_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS net_amount NUMERIC(14,2),
    ADD COLUMN IF NOT EXISTS generated_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS dept_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS finance_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS management_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP;

ALTER TABLE perf.rating_adjustment
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS created_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS dept_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS finance_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

ALTER TABLE perf.bonus_clawback_ledger
    ADD COLUMN IF NOT EXISTS applied_period DATE,
    ADD COLUMN IF NOT EXISTS applied_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

ALTER TABLE fin.budget_proposal
    ADD COLUMN IF NOT EXISTS created_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS finance_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS management_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS shareholder_ceo_approved_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS rejected_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS adjusted_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS adjusted_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

ALTER TABLE public.fin_expense
    ADD COLUMN IF NOT EXISTS source_type VARCHAR(40),
    ADD COLUMN IF NOT EXISTS source_id BIGINT,
    ADD COLUMN IF NOT EXISTS approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS approved_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS created_by_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(300),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

ALTER TABLE fin.payroll_adjustment
    ADD COLUMN IF NOT EXISTS source_type VARCHAR(40),
    ADD COLUMN IF NOT EXISTS source_id BIGINT;

CREATE SEQUENCE IF NOT EXISTS fin.expense_no_seq START WITH 10001;

-- ===================== 2) 唯一约束（先清理历史重复，保留最新） =====================

DELETE FROM perf.monthly_bonus a
USING perf.monthly_bonus b
WHERE a.period_month = b.period_month AND a.rep_id = b.rep_id AND a.id < b.id;
CREATE UNIQUE INDEX IF NOT EXISTS uq_monthly_bonus_period_rep
    ON perf.monthly_bonus (period_month, rep_id);

DELETE FROM perf.annual_bonus a
USING perf.annual_bonus b
WHERE a.year = b.year AND a.rep_id = b.rep_id AND a.id < b.id;
CREATE UNIQUE INDEX IF NOT EXISTS uq_annual_bonus_year_rep
    ON perf.annual_bonus (year, rep_id);

UPDATE perf.rating_adjustment
SET status = 'CANCELLED'
WHERE id IN (
    SELECT id FROM (
        SELECT id, row_number() OVER (PARTITION BY rep_id, period_month ORDER BY id DESC) AS rn
        FROM perf.rating_adjustment
        WHERE status NOT IN ('REJECTED', 'CANCELLED')
    ) t WHERE rn > 1
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_rating_active_period_rep
    ON perf.rating_adjustment (rep_id, period_month)
    WHERE status NOT IN ('REJECTED', 'CANCELLED');

DELETE FROM perf.department_bonus a
USING perf.department_bonus b
WHERE a.period_month = b.period_month AND a.department_code = b.department_code
  AND a.employee_name = b.employee_name AND a.id < b.id;
CREATE UNIQUE INDEX IF NOT EXISTS uq_department_bonus_period_dept_emp
    ON perf.department_bonus (period_month, department_code, employee_name);

UPDATE fin.budget_proposal
SET status = 'CANCELLED'
WHERE id IN (
    SELECT id FROM (
        SELECT id, row_number() OVER (
            PARTITION BY budget_year
            ORDER BY CASE WHEN status = 'APPROVED' THEN 0 ELSE 1 END, id DESC
        ) AS rn
        FROM fin.budget_proposal
        WHERE status NOT IN ('REJECTED', 'CANCELLED')
    ) t WHERE rn > 1
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_budget_proposal_current
    ON fin.budget_proposal (budget_year)
    WHERE status NOT IN ('REJECTED', 'CANCELLED');

CREATE UNIQUE INDEX IF NOT EXISTS uq_fin_expense_source
    ON public.fin_expense (source_type, source_id);

CREATE UNIQUE INDEX IF NOT EXISTS uq_payroll_adjustment_source
    ON fin.payroll_adjustment (source_type, source_id)
    WHERE source_type IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_fin_expense_date_status
    ON public.fin_expense (expense_date, status);
CREATE INDEX IF NOT EXISTS idx_budget_period_dept
    ON public.fin_budget (department_code, period_month, category);

-- ===================== 3) 演示种子修正 =====================

-- 3.1 张磊 2026-11 评级审批真实化（演示种子：部门主管李明 -> 财务陈静）
UPDATE perf.rating_adjustment
SET status = 'APPROVED',
    dept_approved_by = '李明',
    dept_approved_user_id = 1,
    dept_approved_at = COALESCE(dept_approved_at, now()),
    finance_approved_by = '陈静',
    finance_approved_user_id = 20,
    finance_approved_at = COALESCE(finance_approved_at, now()),
    updated_at = now()
WHERE rep_id = 8
  AND to_char(period_month, 'YYYY-MM') = '2026-11'
  AND status IN ('PENDING_DEPT', 'PENDING_FINANCE', 'APPROVED');

-- 3.2 张磊 2026-11 月度奖金快照：按统一公式由实际发票/评级/规则重算，不写死金额
WITH facts AS (
    SELECT COALESCE(SUM(amount), 0) AS sales,
           COALESCE(SUM(cost_amount), 0) AS cost,
           COALESCE(SUM(paid_amount), 0) AS collected
    FROM public.fin_invoice
    WHERE rep_id = 8 AND to_char(issue_date, 'YYYY-MM') = '2026-11'
), grade AS (
    SELECT COALESCE((SELECT new_grade FROM perf.rating_adjustment
                     WHERE rep_id = 8 AND status = 'APPROVED' AND period_month <= DATE '2026-11-30'
                     ORDER BY period_month DESC, id DESC LIMIT 1), 'B') AS g
), rule AS (
    SELECT (SELECT id FROM perf.bonus_rule WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1) AS rule_id,
           (SELECT id FROM perf.eval_scheme WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1) AS scheme_id,
           COALESCE((SELECT base_rate FROM perf.bonus_rule WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1), 0.005) AS base_rate,
           COALESCE((SELECT collection_threshold FROM perf.bonus_rule WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1), 80) AS threshold,
           COALESCE((SELECT gross_margin_floor FROM perf.bonus_rule WHERE status = 'ACTIVE' ORDER BY id DESC LIMIT 1), 30) AS floor
), base AS (
    SELECT f.sales, f.cost, f.collected,
           CASE WHEN f.sales > 0 THEN ROUND(f.collected * 100.0 / f.sales, 2) ELSE 0 END AS collection_rate,
           CASE WHEN f.sales > 0 THEN ROUND((f.sales - f.cost) * 100.0 / f.sales, 2) ELSE 0 END AS gross_margin,
           g.g AS grade, r.rule_id, r.scheme_id, r.base_rate, r.threshold, r.floor
    FROM facts f CROSS JOIN grade g CROSS JOIN rule r
), calc AS (
    SELECT b.*,
           CASE WHEN b.sales > 0 AND b.threshold > 0 AND b.collection_rate >= b.threshold
                THEN LEAST(1.2, ROUND(b.collection_rate / b.threshold, 4))
                ELSE 0 END AS collection_factor,
           CASE b.grade WHEN 'S' THEN 1.2 WHEN 'A' THEN 1.1 WHEN 'B' THEN 1.0
                        WHEN 'C' THEN 0.8 ELSE 0.5 END AS grade_factor
    FROM base b
), final AS (
    SELECT c.*,
           CASE WHEN c.sales > 0 AND c.gross_margin >= c.floor AND c.collection_factor > 0
                THEN ROUND(c.sales * c.base_rate * c.collection_factor * c.grade_factor, 2)
                ELSE 0 END AS bonus
    FROM calc c
)
INSERT INTO perf.monthly_bonus
(period_month, rep_id, sales_amount, collection_rate, gross_margin, grade, base_rate, collection_factor,
 grade_factor, bonus_amount, status, rule_id, scheme_id, collection_threshold, gross_margin_floor,
 clawback_amount, net_amount, generated_by, generated_at, updated_at, payroll_adjustment_id)
SELECT DATE '2026-11-01', 8, f.sales, f.collection_rate, f.gross_margin, f.grade, f.base_rate,
       f.collection_factor, f.grade_factor, f.bonus, 'PENDING_PAYROLL', f.rule_id, f.scheme_id,
       f.threshold, f.floor, 0, f.bonus, 'demo-seed', now(), now(),
       (SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = 'PA-2026-11-001')
FROM final f
ON CONFLICT (period_month, rep_id) DO UPDATE SET
    sales_amount = EXCLUDED.sales_amount,
    collection_rate = EXCLUDED.collection_rate,
    gross_margin = EXCLUDED.gross_margin,
    grade = EXCLUDED.grade,
    base_rate = EXCLUDED.base_rate,
    collection_factor = EXCLUDED.collection_factor,
    grade_factor = EXCLUDED.grade_factor,
    bonus_amount = EXCLUDED.bonus_amount,
    status = 'PENDING_PAYROLL',
    rule_id = EXCLUDED.rule_id,
    scheme_id = EXCLUDED.scheme_id,
    collection_threshold = EXCLUDED.collection_threshold,
    gross_margin_floor = EXCLUDED.gross_margin_floor,
    clawback_amount = 0,
    net_amount = EXCLUDED.net_amount,
    generated_by = 'demo-seed',
    updated_at = now(),
    payroll_adjustment_id = (SELECT id FROM fin.payroll_adjustment WHERE adjustment_no = 'PA-2026-11-001');

-- 3.3 张磊工资调整单：员工/rep/金额/原因与月度奖金快照一致
UPDATE fin.payroll_adjustment a
SET employee_id = e.id,
    rep_id = e.user_id,
    amount = m.bonus_amount,
    direction = 'INCOME',
    source_type = COALESCE(a.source_type, 'MONTHLY_BONUS'),
    source_id = COALESCE(a.source_id, m.id),
    reason = format('2026-11 销售绩效奖金（张磊，评级 %s，回款率 %s%%，毛利率 %s%%；按统一奖金公式计算，快照见 perf.monthly_bonus）',
                    m.grade, m.collection_rate, m.gross_margin),
    status = CASE WHEN a.status = 'PENDING' THEN 'PENDING_FINANCE' ELSE a.status END,
    updated_at = now()
FROM perf.monthly_bonus m, org.employee e
WHERE a.adjustment_no = 'PA-2026-11-001'
  AND e.employee_no = 'E-SALES-05'
  AND m.rep_id = 8
  AND to_char(m.period_month, 'YYYY-MM') = '2026-11';

UPDATE public.biz_approval b
SET amount = a.amount
FROM fin.payroll_adjustment a
WHERE a.adjustment_no = 'PA-2026-11-001'
  AND b.biz_type = 'PAYROLL_ADJ' AND b.biz_id = a.id;

-- 3.4 批次/历史支付计划金额与调整单对齐（四处金额一致：月度奖金快照、工资调整、支付批次、历史支付计划）
UPDATE fin.payroll_batch_line l
SET amount = CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END
FROM fin.payroll_adjustment a
WHERE l.source_type = 'ADJUSTMENT' AND l.source_id = a.id;

UPDATE fin.payroll_batch b
SET total_amount = s.total
FROM (SELECT batch_id, SUM(amount) AS total FROM fin.payroll_batch_line GROUP BY batch_id) s
WHERE b.id = s.batch_id;

UPDATE fin.payment_plan_line l
SET amount = CASE WHEN a.direction = 'DEDUCTION' THEN -ABS(a.amount) ELSE ABS(a.amount) END
FROM fin.payroll_adjustment a
WHERE l.payroll_adjustment_id = a.id;

UPDATE fin.payment_plan p
SET total_amount = s.total
FROM (SELECT plan_id, SUM(amount) AS total FROM fin.payment_plan_line GROUP BY plan_id) s
WHERE p.id = s.plan_id;

-- 3.5 部门奖金公式统一为：岗位绩效基数 × KPI 得分/100 × 部门 KPI 系数
UPDATE perf.department_bonus
SET amount = ROUND(COALESCE(base_amount, 0) * COALESCE(kpi_score, 0) / 100.0 * COALESCE(coefficient, 1), 2);

-- 3.6 年度奖金未审批记录按统一公式/年度评级重算（已审批/已发放记录保持不变）
WITH grade AS (
    SELECT a.id,
           COALESCE(
               (SELECT new_grade FROM perf.rating_adjustment r
                WHERE r.rep_id = a.rep_id AND r.status = 'APPROVED'
                  AND r.period_month >= make_date(a.year, 1, 1)
                  AND r.period_month <= make_date(a.year, 12, 31)
                ORDER BY r.period_month DESC, r.id DESC LIMIT 1),
               (SELECT new_grade FROM perf.rating_adjustment r
                WHERE r.rep_id = a.rep_id AND r.status = 'APPROVED'
                  AND r.period_month <= make_date(a.year, 12, 31)
                ORDER BY r.period_month DESC, r.id DESC LIMIT 1),
               'B') AS g
    FROM perf.annual_bonus a
    WHERE a.status NOT IN ('APPROVED', 'REJECTED', 'PAID')
)
UPDATE perf.annual_bonus a
SET annual_grade = grade.g,
    amount = ROUND(GREATEST(0,
        (COALESCE(a.sales_amount, 0) * 0.002 + COALESCE(a.gross_profit, 0) * 0.01)
        * (CASE grade.g WHEN 'S' THEN 1.2 WHEN 'A' THEN 1.1 WHEN 'B' THEN 1.0
                        WHEN 'C' THEN 0.8 ELSE 0.5 END)
        * COALESCE(a.months, 12) / 12.0), 2),
    clawback_amount = 0,
    net_amount = ROUND(GREATEST(0,
        (COALESCE(a.sales_amount, 0) * 0.002 + COALESCE(a.gross_profit, 0) * 0.01)
        * (CASE grade.g WHEN 'S' THEN 1.2 WHEN 'A' THEN 1.1 WHEN 'B' THEN 1.0
                        WHEN 'C' THEN 0.8 ELSE 0.5 END)
        * COALESCE(a.months, 12) / 12.0), 2),
    updated_at = now()
FROM grade
WHERE a.id = grade.id;

-- 3.7 静态工资/奖金种子下线（改为工作流终审/批次财务批准幂等入账）
DELETE FROM public.fin_expense
WHERE expense_no IN ('EXP-2026-SALARY', 'EXP-2026-BONUS')
  AND source_type IS NULL;

-- 3.8 预算提案：旧审批人常量替换为演示真实姓名、ANNUAL 明细映射到部门科目
UPDATE fin.budget_proposal SET created_by = '陈静'
WHERE created_by IN ('finance', '财务主管');
UPDATE fin.budget_proposal SET finance_approved_by = '陈静'
WHERE finance_approved_by IN ('财务主管', 'finance');
UPDATE fin.budget_proposal SET management_approved_by = '刘建国'
WHERE management_approved_by IN ('管理层', 'management');
UPDATE fin.budget_proposal SET shareholder_ceo_approved_by = 'admin'
WHERE shareholder_ceo_approved_by IN ('股东会+CEO', 'shareholder_ceo');
UPDATE fin.budget_proposal
SET finance_approved_user_id = COALESCE(finance_approved_user_id, 20)
WHERE finance_approved_by = '陈静' AND finance_approved_at IS NOT NULL;
UPDATE fin.budget_proposal
SET management_approved_user_id = COALESCE(management_approved_user_id, 22)
WHERE management_approved_by = '刘建国' AND management_approved_at IS NOT NULL;

UPDATE fin.budget_proposal_line
SET category = CASE department_code
                   WHEN 'SLS' THEN 'ACADEMIC'
                   WHEN 'SCM' THEN 'LOGISTICS'
                   WHEN 'RND' THEN 'RND'
                   WHEN 'FIN' THEN 'OFFICE'
                   WHEN 'EXEC' THEN 'OFFICE'
                   ELSE category END
WHERE category = 'ANNUAL';

-- 已审批预算提案补齐 2027 等年度 部门/科目/月度 fin_budget（12 月吸收尾差）
INSERT INTO public.fin_budget (department_code, period_month, category, budget_amount)
SELECT l.department_code,
       make_date(p.budget_year, gs.m, 1),
       l.category,
       CASE WHEN gs.m < 12 THEN ROUND(l.amount / 12.0, 2)
            ELSE l.amount - 11 * ROUND(l.amount / 12.0, 2) END
FROM fin.budget_proposal p
JOIN fin.budget_proposal_line l ON l.proposal_id = p.id
CROSS JOIN generate_series(1, 12) AS gs(m)
WHERE p.status = 'APPROVED'
ON CONFLICT (department_code, period_month, category)
DO UPDATE SET budget_amount = EXCLUDED.budget_amount;

-- 3.9 清理 V31 假审计种子（不存在的 finance01/manager01 审批、假 LOGIN）
DELETE FROM audit.operation_log
WHERE trace_id IN ('seed-1', 'seed-2', 'seed-3', 'seed-4');

-- 3.10 旧评级审批人常量替换为真实姓名
UPDATE perf.rating_adjustment SET dept_approved_by = '李明', dept_approved_user_id = 1
WHERE dept_approved_by IN ('dept', '部门主管');
UPDATE perf.rating_adjustment SET finance_approved_by = '陈静', finance_approved_user_id = 20
WHERE finance_approved_by IN ('finance', '财务主管');
UPDATE perf.annual_bonus SET dept_approved_by = '李明' WHERE dept_approved_by IN ('部门主管', 'dept');
UPDATE perf.annual_bonus SET finance_approved_by = '陈静' WHERE finance_approved_by IN ('财务主管', 'finance');
UPDATE perf.annual_bonus SET management_approved_by = '刘建国' WHERE management_approved_by IN ('管理层', 'management');
