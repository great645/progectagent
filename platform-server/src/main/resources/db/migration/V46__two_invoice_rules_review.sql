-- V46 两票制规则与复核整改（P1：TR-4/TR-5/BIZ-19/BIZ-20）
-- 说明：
-- 1) 本迁移只做结构补齐、主数据/证据一致性修复与演示种子纠偏，不删除真实业务数据；
-- 2) 所有语句均可在空库（Flyway 全量）与当前库重复执行。

-- ---------- 1. 结构补齐 ----------
ALTER TABLE public.md_customer
    ADD COLUMN IF NOT EXISTS province_code VARCHAR(20);

ALTER TABLE public.terminal_warning_record
    ADD COLUMN IF NOT EXISTS review_version INT DEFAULT 0;

ALTER TABLE tw.disposal_ticket
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS assignee_source VARCHAR(20),
    ADD COLUMN IF NOT EXISTS updated_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS closed_by VARCHAR(50),
    ADD COLUMN IF NOT EXISTS close_reason VARCHAR(500);

CREATE TABLE IF NOT EXISTS tw.review_history (
    id BIGSERIAL PRIMARY KEY,
    warning_id BIGINT NOT NULL,
    ticket_id BIGINT,
    action VARCHAR(30) NOT NULL,
    from_status VARCHAR(30),
    to_status VARCHAR(30),
    verdict VARCHAR(30),
    note VARCHAR(500),
    actor VARCHAR(80),
    actor_role VARCHAR(30),
    created_at TIMESTAMP DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_tw_invoice_chain_lookup
    ON tw.invoice_chain (batch_ym, terminal, product, invoice_type);
CREATE INDEX IF NOT EXISTS idx_tw_invoice_chain_invoice_no
    ON tw.invoice_chain (invoice_no);
CREATE INDEX IF NOT EXISTS idx_tw_policy_lookup
    ON tw.two_invoice_policy (terminal_type, province_code, drug_category, effective_from);
CREATE INDEX IF NOT EXISTS idx_tw_review_history_warning
    ON tw.review_history (warning_id, id);
CREATE INDEX IF NOT EXISTS idx_tw_ticket_warning
    ON tw.disposal_ticket (warning_id, status);

-- ---------- 2. 终端别名补齐（profile 优先走别名） ----------
INSERT INTO public.md_terminal_alias (alias_name, partner_id, source_system, alias_type)
SELECT DISTINCT c.name, c.id, 'MASTERDATA', 'TERMINAL'
FROM public.md_customer c
WHERE c.name IN (
    SELECT terminal FROM public.terminal_warning_record WHERE terminal IS NOT NULL
    UNION
    SELECT terminal_raw FROM public.terminal_warning_record WHERE terminal_raw IS NOT NULL
)
AND NOT EXISTS (
    SELECT 1 FROM public.md_terminal_alias a
    WHERE a.alias_name = c.name AND a.partner_id = c.id
);

-- ---------- 3. 客户省份回填（从终端排名中取真实省份，避免把大区当省份） ----------
UPDATE public.md_customer c
SET province_code = p.code
FROM (
    SELECT terminal,
           MAX(CASE province
               WHEN '北京市' THEN 'BJ' WHEN '天津市' THEN 'TJ' WHEN '上海市' THEN 'SH'
               WHEN '重庆市' THEN 'CQ' WHEN '河北省' THEN 'HE' WHEN '山西省' THEN 'SX'
               WHEN '辽宁省' THEN 'LN' WHEN '吉林省' THEN 'JL' WHEN '黑龙江省' THEN 'HL'
               WHEN '江苏省' THEN 'JS' WHEN '浙江省' THEN 'ZJ' WHEN '安徽省' THEN 'AH'
               WHEN '福建省' THEN 'FJ' WHEN '江西省' THEN 'JX' WHEN '山东省' THEN 'SD'
               WHEN '河南省' THEN 'HA' WHEN '湖北省' THEN 'HB' WHEN '湖南省' THEN 'HN'
               WHEN '广东省' THEN 'GD' WHEN '海南省' THEN 'HI' WHEN '四川省' THEN 'SC'
               WHEN '贵州省' THEN 'GZ' WHEN '云南省' THEN 'YN' WHEN '陕西省' THEN 'SN'
               WHEN '甘肃省' THEN 'GS' WHEN '青海省' THEN 'QH'
               WHEN '内蒙古自治区' THEN 'NM' WHEN '广西壮族自治区' THEN 'GX'
               WHEN '西藏自治区' THEN 'XZ' WHEN '宁夏回族自治区' THEN 'NX'
               WHEN '新疆维吾尔自治区' THEN 'XJ'
               ELSE NULL END) AS code
    FROM public.terminal_rank
    GROUP BY terminal
) p
WHERE c.name = p.terminal
  AND c.province_code IS NULL
  AND p.code IS NOT NULL;

-- ---------- 4. 省级公立医院政策补齐（与 DEFAULT 同口径，明确省级法律依据） ----------
INSERT INTO tw.two_invoice_policy
(province_code, terminal_type, drug_category, max_invoice_layers, allow_3pl_no_invoice,
 allow_group_internal_transfer, allow_manufacturer_affiliate, allow_import_agent,
 max_internal_invoices, effective_from, legal_basis)
SELECT v.province_code, 'PUBLIC_HOSPITAL', 'ALL', 2, TRUE, TRUE, TRUE, TRUE, 1,
       DATE '2017-01-01', v.legal_basis
FROM (VALUES
    ('BJ', '国办发〔2017〕13号；北京市两票制实施细则（省级配置）'),
    ('SH', '国办发〔2017〕13号；上海市两票制实施细则（省级配置）'),
    ('JS', '国办发〔2017〕13号；江苏省两票制实施细则（省级配置）'),
    ('ZJ', '国办发〔2017〕13号；浙江省两票制实施细则（省级配置）'),
    ('GD', '国办发〔2017〕13号；广东省两票制实施细则（省级配置）'),
    ('SC', '国办发〔2017〕13号；四川省两票制实施细则（省级配置）')
) AS v(province_code, legal_basis)
WHERE NOT EXISTS (
    SELECT 1 FROM tw.two_invoice_policy p
    WHERE p.province_code = v.province_code
      AND p.terminal_type = 'PUBLIC_HOSPITAL'
      AND p.drug_category = 'ALL'
      AND p.effective_from = DATE '2017-01-01'
);

-- 确保 DEFAULT 公立医院政策存在（空库兜底，不把缺失政策当不限层数）
INSERT INTO tw.two_invoice_policy
(province_code, terminal_type, drug_category, max_invoice_layers, allow_3pl_no_invoice,
 allow_group_internal_transfer, allow_manufacturer_affiliate, allow_import_agent,
 max_internal_invoices, effective_from, legal_basis)
SELECT 'DEFAULT', 'PUBLIC_HOSPITAL', 'ALL', 2, TRUE, TRUE, TRUE, TRUE, 1,
       DATE '2017-01-01', '国办发〔2017〕13号；国医改办发〔2016〕4号；具体以省级细则为准'
WHERE NOT EXISTS (
    SELECT 1 FROM tw.two_invoice_policy p
    WHERE p.province_code = 'DEFAULT'
      AND p.terminal_type = 'PUBLIC_HOSPITAL'
      AND p.drug_category = 'ALL'
      AND p.effective_from = DATE '2017-01-01'
);

-- ---------- 5. 发票链证据纠偏 ----------
-- V14/V17 把“中华人康医药商业集团 -> 中华人康医药·华南二区”的集团内部调拨
-- 误记为 SALES_INVOICE，导致仁泽医院/HC-003 被虚增为 3 层销售发票。
-- 该凭证开票方与受票方同属中华人康集团，按集团内部调拨处理（不计销售发票层级），
-- 修正后为 2 层销售发票 + 1 条内部调拨，符合政策 allow_group_internal_transfer 与
-- max_internal_invoices=1。真实三票场景保留在单元测试与后续真实证据导入中验证。
UPDATE tw.invoice_chain
SET invoice_type = 'INTERNAL_TRANSFER'
WHERE terminal = '仁泽医院'
  AND product = 'HC-003'
  AND invoice_no = 'INV-THREE-002'
  AND invoice_type = 'SALES_INVOICE';

-- ---------- 6. 复核状态与工单一致性修复 ----------
-- 6.1 保留历史复核记录：发票链纠正后，原“确认风险”结论失效，重开复核
INSERT INTO tw.review_history
(warning_id, action, from_status, to_status, verdict, note, actor, actor_role)
SELECT w.id, 'REOPEN_MIGRATION', w.review_status, 'UNREVIEWED', 'COMPLIANT',
       'V46：集团内部调拨由 SALES_INVOICE 修正为 INTERNAL_TRANSFER，原复核结论基于虚增层级，重开复核',
       COALESCE(w.reviewed_by, 'system'), 'SYSTEM'
FROM public.terminal_warning_record w
WHERE w.terminal = '仁泽医院'
  AND w.product = 'HC-003'
  AND w.review_status = 'CONFIRMED_RISK';

UPDATE public.terminal_warning_record w
SET review_status = 'UNREVIEWED',
    review_note = NULL,
    reviewed_by = NULL,
    reviewed_at = NULL,
    review_version = COALESCE(w.review_version, 0) + 1
WHERE w.terminal = '仁泽医院'
  AND w.product = 'HC-003'
  AND w.review_status = 'CONFIRMED_RISK';

-- 6.2 关闭因修正而失效的 OPEN 工单
UPDATE tw.disposal_ticket t
SET status = 'CLOSED',
    closed_at = COALESCE(t.closed_at, now()),
    closed_by = COALESCE(t.closed_by, 'V46_MIGRATION'),
    close_reason = COALESCE(NULLIF(t.close_reason, ''), 'V46：原复核结论失效，重开复核'),
    updated_at = COALESCE(t.updated_at, now())
FROM public.terminal_warning_record w
WHERE t.warning_id = w.id
  AND t.status = 'OPEN'
  AND w.terminal = '仁泽医院'
  AND w.product = 'HC-003';

-- 6.3 补齐历史复核说明（旧前端曾写入乱码/空备注）
UPDATE public.terminal_warning_record
SET review_note = CASE review_status
        WHEN 'FALSE_POSITIVE' THEN '历史复核记录：误报（V46 迁移补记）'
        WHEN 'EXTERNAL_EVENT' THEN '历史复核记录：外部事件（V46 迁移补记）'
        WHEN 'NEED_EVIDENCE' THEN '历史复核记录：待补充完整发票链证据（V46 迁移补记）'
        WHEN 'CONFIRMED_RISK' THEN '历史复核记录：确认风险（V46 迁移补记）'
        ELSE review_note END
WHERE review_status IN ('CONFIRMED_RISK', 'FALSE_POSITIVE', 'EXTERNAL_EVENT', 'NEED_EVIDENCE')
  AND (review_note IS NULL OR btrim(review_note) = '' OR position('?' in review_note) > 0);

-- 6.4 补齐工单创建人/指派人来源
UPDATE tw.disposal_ticket t
SET created_by = COALESCE(t.created_by, w.reviewed_by),
    assignee_source = COALESCE(t.assignee_source, 'REVIEWER_FALLBACK'),
    updated_at = COALESCE(t.updated_at, t.created_at)
FROM public.terminal_warning_record w
WHERE t.warning_id = w.id
  AND (t.created_by IS NULL OR t.assignee_source IS NULL);

-- 6.5 同一 warning 仅保留一个 OPEN 工单
UPDATE tw.disposal_ticket t
SET status = 'CLOSED',
    closed_at = COALESCE(t.closed_at, now()),
    closed_by = COALESCE(t.closed_by, 'V46_MIGRATION'),
    close_reason = COALESCE(NULLIF(t.close_reason, ''), 'V46：同一预警合并重复 OPEN 工单')
WHERE t.status = 'OPEN'
  AND t.id <> (
      SELECT MIN(t2.id) FROM tw.disposal_ticket t2
      WHERE t2.status = 'OPEN' AND t2.warning_id = t.warning_id
  );

CREATE UNIQUE INDEX IF NOT EXISTS ux_tw_disposal_ticket_open_warning
    ON tw.disposal_ticket (warning_id)
    WHERE status = 'OPEN';

-- 6.6 复核版本号兜底
UPDATE public.terminal_warning_record
SET review_version = 0
WHERE review_version IS NULL;
