# 面向药企的规划管控平台——模块演进设计规格书（Spec v2.2）

> **文档状态**：审核修订版（v2.2）
> **论文题目（当前稿）**：**面向药企的规划管控平台的设计与实现**
> **演示企业**：**中华人康医药（化名，系虚构企业，与现实企业无关）**
> **适用工程**：`platform-server`（Java 21 + Spring Boot 3.5.11 + Spring AI 1.1.8 + PostgreSQL 16/pgvector）+ `unified-front`（React 18 + Ant Design + ECharts）
> **系统定位**：**药企轻量化业务管控平台（与企业现有 ERP 协同，不替代生产制造 MES/MRP、法定总账凭证、税务开票申报与完整个人所得税算薪引擎）**。以主数据与统一组织为底座，构建**六大核心业务模块**与**平台工程及治理底座**，实现“预警—核算—诊断—审批—支付—复盘”闭环。

> **题目口径说明**：当前论文题目中的“规划管控”容易被理解为战略规划或 MRP 生产排程，与本 Spec 的“业务管控平台”不完全一致。建议在导师确认后改为《面向药企的业财一体化经营管控平台的设计与实现》或《面向药企的数据驱动型经营管控平台的设计与实现》；本 Spec 内部统一使用“业务管控平台”，不把“规划管控”作为业务概念。

> **本版修订重点**：①把“两票制”从一条硬编码规则改成按终端类型、省份、药品类别、开票证据配置的政策矩阵；②明确“一级商/二级商”是商业层级而非监管术语；③统一 V7 遗留表的就地扩展策略，禁止重复建 canonical 表；④补全销售出库—批次成本—财务—绩效奖金的连接键；⑤补全 `OrgDataScope` 对两个现有 `UserContext` 的兼容方案；⑥压缩 P0 范围，保证 16 周可交付。

---

## 1. 行业调研与真实需求分析

### 1.1 药企真实监管与经营痛点

在药品经营质量管理规范（GSP）、“两票制”、国家集采与药品追溯码全链条监管背景下，我国医药生产与流通企业普遍面临以下业务断点：

1. **多轨渠道并存与终端流向失真**
   - 在实际医药商业生态中，“两票制”与多级分销并非非此即彼，而是**按终端监管属性分轨并存**：
     - **院内公立医疗机构（两票制硬约束）**：药品从生产企业到公立医院最多开两次发票（**药企 → 一级商 → 公立医院**）。针对偏远或运力不足区域，政策允许具备资质的**委托配送方（3PL/SPO）**或受托区域物流企业仅承担仓储运输与代配送（不买断货权、不开具买卖发票，不计入一票），发票仍由一级商直开医院。若无集团内部调拨、视同生产、委托配送等有效豁免证据，出现一级商转开二级商再进公立医院（三票）或跨授权区域销售，才构成合规违纪或窜货嫌疑；有豁免证据的按 1.3 节政策矩阵处理。
     - **院外与基层/零售市场（多票制与“双通道”并存）**：零售连锁药店、DTP 药房、民营医院及部分乡镇/基层诊所通常不受院内两票制同等强度约束（以省级实施细则为准），允许**药企 → 一级商 → 二级商 → 终端客户**多级分销下沉；同时医保谈判/集采落标药通过“双通道”外配至 DTP 定点药房。
   - 传统模式下，DDI 日流向、历史月度流向与扫码数据分散在各商业公司报表中，终端异名多对多映射复杂（一客多药、一药多客），导致渠道压货（商业高库存、终端零纯销）、跨区窜货与集中异常退货难以早期识别。
2. **“组织—业—财—链”各自建账，口径割裂**
   - 缺乏统一的公司、大区、部门、岗位、职称、员工及数据权限模型，财务、销售、供应链对同一大区或客户的统计口径不一致。
   - 财务中心关注的营收、支出、利润、应收账龄、应付、预算、成本/利润中心及工资发放调整，与 ToB 销售的客户归属、目标、销售额、毛利率、回款、退货、绩效评分评级及奖金发放缺少系统连接；供应链的供应商准入、采购、批次效期、FEFO、近效期、补货、退货召回与供应商绩效也未与财务应付和销售库存实时联动。
3. **为什么要结合 AI，以及 AI 的边界**
   - 传统 ERP 偏重事务记录，通用 BI 缺乏药企流向、效期与绩效规则；大语言模型具备自然语言理解、多源证据组织与制度推理能力，**但大模型本身不能做精确数值计算、无法保证行/列级数据权限，也不能在无依据时自行审批或编造结论**。
   - 因此，本平台将 AI 定位为**嵌入受控规则底座的智能协同层**：**确定性规则与后端受控 SQL 负责算准数、管住权；AI 负责理解自然语言、调用受控工具取数、通过 RAG 检索 GSP 与企业制度、融合规则事实生成可复核的预警与经营解释；最终资金、绩效与合规决策由人工审批兜底。**

### 1.2 系统业务闭环与模块划分

平台以**六大核心业务模块**为主体，依托**平台工程与治理底座**保障统一权限、脱敏、审计与口径一致性：

```mermaid
flowchart LR
    MD["1.主数据与组织<br/>公司/大区/部门/岗位/职称/员工/数据权限<br/>药品/一级商/二级商/委托配送方/终端/供应商/仓库"]
    SC["5.供应链协同<br/>供应商准入/两票制与多级履约/采购三单<br/>批次效期/FEFO/近效期/补货/退货召回/绩效"]
    TW["2.终端流向预警<br/>DDI日流向/历史月度流向/扫码明细<br/>规则分级/窜货压货识别/AI融合诊断与工单"]
    SALES["4.ToB 销售与绩效<br/>客户归属/区域/目标/销售额/毛利率/回款/退货<br/>绩效评分评级/奖金规则计算/跨期追回与审批"]
    FIN["3.财务中心<br/>营收/支出/利润/应收应付/预算<br/>成本利润中心/工资发放调整/多级审批/支付计划"]
    AI["6.AI 助手与多模态<br/>角色隔离工具调用 + RAG制度溯源 + 多模态单据解析 + 规则AI融合解释"]
    GOV["平台工程与治理底座（横切基础层）<br/>Sa-Token/OrgDataScope/JdbcTemplate行级过滤/动态脱敏/统一审批流/审计与指标字典"]

    MD --> SC
    MD --> SALES
    MD --> FIN
    MD --> TW
    SC -->|"出库批次成本/可用库存/退货召回"| SALES
    SC -->|"采购应付三单/批次成本/近效期损失"| FIN
    SC -->|"商业库存与委托配送流转"| TW
    TW -->|"终端纯销/退货/压货窜货风控"| SALES
    TW -->|"客户信用/返利核查建议"| FIN
    SALES -->|"开票收入/回款/退货/审批后奖金"| FIN
    FIN -->|"回款率/毛利/预算与资金计划反馈"| SALES
    AI -.->|"受控取数/诊断解释/制度检索"| TW
    AI -.->|"跨域问数与单据核验"| FIN
    AI -.->|"业绩归因与奖金制度问答"| SALES
    AI -.->|"效期预警与GSP合规问答"| SC
    GOV -.->|"贯穿全部六大模块"| MD
```

### 1.3 “两票制”口径澄清与渠道层级（本版重点）

> 本节用于纠正“把所有多级分销都当成两票制违规”以及“把所有二级商都当成三票”的两种常见误读。规则设计以**政策适用对象 + 开票证据**为准，不以“一级商/二级商”的称呼为准。

1. **政策适用对象**：国家层面推行“两票制”的核心对象是**公立医疗机构药品采购**；零售药店、DTP 药房、民营医院、基层诊所等院外/基层市场通常不受同一强度的两票制约束，但地方细则可能扩展适用范围。系统必须把“终端类型 + 省份 + 生效日期”作为政策参数，而不是全局硬编码。
2. **标准链路**：对适用两票制的公立医院，标准链路为**生产企业（或视同生产企业的主体）→ 一级流通企业 → 公立医院**，最多两次药品购销发票。
3. **视同生产企业的例外**（需在系统内留证）：
   - 药品生产企业或科工贸一体化集团设立的、仅销售本企业（集团）药品的全资或控股商业公司（全国仅限 1 家）；
   - 境外药品国内总代理（全国仅限 1 家）；
   - 具体名单、授权文件、有效期以企业资质档案为准。
4. **集团内部调拨的例外**：药品流通集团型企业内部向全资（控股）子公司或全资（控股）子公司之间调拨药品，可按政策规定不视为一票，但最多允许再开一次发票；系统必须记录调拨关系、股权关系和审批证据，不能仅凭“同一集团”自动放行。
5. **委托配送（3PL/SPO）**：受托方只承担仓储、运输、代配送，不买断货权、不开具药品购销发票的，通常不增加药品购销开票层级；但委托协议、受托方资质、温控记录和发票流必须可核验。是否计入票据层级以属地实施细则为准，系统按省份政策配置。
6. **“一级商/二级商”只是商业称谓**：一级商可能同时是生产企业的集团商业公司；二级商可能只服务院外零售，也可能通过集团内部调拨参与公立医院链路。**不能用“上游是 TIER2”直接判三票**，必须看实际开票主体、发票链和豁免证据。
7. **证据不足的处理**：当流向有终端、有上游，但缺少发票号/开票主体/授权关系时，应标记为 `DATA_GAP`（数据缺口，转人工核验），而不是直接判“高风险三票”。规则输出必须区分“事实确定”“规则推断”“证据不足”。
8. **政策依据**：国办发〔2017〕13 号；国医改办发〔2016〕4 号及各省实施细则。各省对偏远地区、短缺药、麻醉/精神药品、中药饮片、集采/国谈药品、双通道药房等可能有专门规定，平台以“省份 + 终端类型 + 药品类别 + 生效日期”的规则表承载，不把国家文件当成唯一细则。

```mermaid
flowchart TD
    A["公立医院采购"] --> B{"终端类型是否为 PUBLIC_HOSPITAL"}
    B -- 否 --> C["按院外/零售政策：可多级分销；仍校验授权与窜货"]
    B -- 是 --> D["读取省级两票制政策 + 药品例外 + 日期"]
    D --> E["核验发票链：生产/视同生产 → 一级流通 → 医院"]
    E --> F{"发票层级 ≤ 政策上限?"}
    F -- 是 --> G["合规或需补充证据"]
    F -- 否 --> H["两票制层级超限（高风险）"]
    E --> I{"缺少发票/授权证据?"}
    I -- 是 --> J["DATA_GAP：转人工核验，不直接判三票"]
```

---

## 2. 现有系统基线与遗留资产迁移策略

### 2.1 当前代码库已实现基线（经代码与迁移文件核验）

| 模块/层面 | 当前已实现资产 | 当前缺口 |
| --- | --- | --- |
| **工程基座** | `platform-server`（Java 21 + Spring Boot 3.5.11 + Spring AI 1.1.8 + Flyway `V1`~`V12` + PostgreSQL 16/pgvector + Redis + MinIO + Sa-Token 1.39）；`unified-front`（React 18 + Ant Design + ECharts）。同时使用 JPA 与原生 `JdbcTemplate`。 | 缺少统一审计日志表、敏感字段动态脱敏、原生 SQL 行级 Scope 拦截器、幂等控制及企业指标口径字典。 |
| **主数据与组织** | `V7` 在 `public` 下建有 `md_customer`、`md_supplier`、`md_warehouse`、`md_department`；`sales.product` 扩展了药企字段；`RawTableService` + `MasterData.tsx` 只读浏览 12 张原始表。 | 缺少公司/大区/部门/岗位/职称/员工完整组织树、多级渠道分类（一级商/二级商/委托配送方/终端）、实体消歧及数据范围策略表。 |
| **终端流向预警** | `V9`~`V12` 建有 `terminal_warning_record`、`terminal_rank`、`sku_rank`、`raw_ddi_daily_flow`、`raw_ogn_monthly_flow`（遗留命名，对应历史月度流向）、`raw_scan_detail`；`TerminalWarningDiagnosisService` + `TerminalWarningDailyJob` 实现每日规则+AI融合说明；`TerminalReportTool` 暴露查询工具。 | 静态报告页与后台工单未打通；缺少多级渠道两票制校验、商业压货比对及人工复核结论回写。 |
| **财务与供应链原型（`V7`/`V8`）** | `V7`/`V8` 已在 `public` 下创建 `fin_invoice`、`fin_payment`、`fin_expense`、`fin_budget`、`sc_inventory`、`sc_purchase_order`、`biz_approval`（共 7 张业务原型表，加上 4 张 `md_*` 共 11 张表），当前前端对应入口已撤下并重定向至 `/master-data` 等待重构。 | 缺少成本/利润中心、应付三单、工资发放调整/支付计划、供应商准入、出库批次关联、FEFO、近效期处置、补货与召回。 |
| **销售与 AI 助手** | `sales.sales_region`、`sales_order`、`sales_target`、`sales_event`；`SalesInsightTool` 支持 6 项通用销售指标、趋势与事件归因；`UnifiedChatController` + `DocChatService` + `ChatAttachmentService` + `SalesToolCallback` 实现统一 SSE、混合检索 RAG 与多模态附件解析。 | `UserContext.UserInfo` 仅含单个 `regionId`；未接入客户归属、回款率、绩效评分评级、奖金计算及财务/供应链跨域工具。 |

### 2.2 `V7` 遗留 11 张表的平滑迁移方案（消除 Flyway 迁移断点）

**结论先行**：V13 **不移动** V7 的任何表，也不新建同义 canonical 表；先就地扩展 V7 表，把新模块表放到 `org/fin/sc/perf/tw/audit` schema。这样既保住 `fin_invoice.customer_id → md_customer.id`、`sc_inventory.warehouse_id → md_warehouse.id` 等既有外键，也不破坏 `RawTableService` 现有的 `public` 白名单。只有在 V15 之后、所有 Repository/SQL 已完成切换时，才评估是否把表 `SET SCHEMA` 并用兼容视图过渡；`SET SCHEMA` 不作为 V13 的前置条件。

| V7 遗留表 | 处置 | V13 动作 | 兼容/回滚 |
| --- | --- | --- | --- |
| `public.md_customer` | **保留为 canonical 渠道伙伴表** | 增加 `partner_role`（TIER1/TIER2/3PL/TERMINAL）、`terminal_type`（PUBLIC_HOSPITAL/PRIVATE_HOSPITAL/RETAIL_PHARMACY/DTP_PHARMACY/GRASSROOTS_CLINIC）、`parent_partner_id`、`billing_role`（ISSUING/LOGISTICS_ONLY/INTERNAL_TRANSFER）、`is_manufacturer_affiliate`、`is_import_agent`、`province_authorization`、`gsp_cert_no`、`gsp_expiry_date`、`two_invoice_exempt`、`exempt_reason` | 不建 `public.md_channel_partner` 物理表；用只读视图 `public.v_md_channel_partner` 提供域语义；`fin_invoice.customer_id` 继续引用 `md_customer.id` |
| `public.md_supplier` | 保留并扩展 | 增加 `gsp_cert_no`、`gsp_expiry_date`、`gmp_cert_no`、`quality_agreement_no`、`qualification_status` | 原查询不变；新字段可空，旧数据按“待补证”处理 |
| `public.md_warehouse` | 保留并扩展 | 增加 `zone_type`（NORMAL/COOL/COLD/QUARANTINE/NEAR_EXPIRY）、`temperature_min/max`、`gsp_cert_no` | 原 `type` 保留，新增字段可空 |
| `public.md_department` | **保留为部门主数据** | 增加 `company_id`、`region_id`、`parent_dept_id`、`org_level`、`profit_center_code`；另建 `org.company`、`org.region`、`org.position`、`org.title`、`org.employee` | 不新建 `org.department` 物理表，避免与 V7 部门表双写；`sys_user.department_id` 继续可用 |
| `public.fin_invoice` | **保留为 AR 发票主表** | 增加 `sales_order_id`、`outbound_delivery_id`、`rep_id`、`profit_center_id`、`invoice_type`（AR/CREDIT_NOTE） | 不新建 `fin.ar_invoice`；财务新表只建 `fin.ap_payable`、`fin.payroll_adjustment`、`fin.payment_plan` 等 |
| `public.fin_payment` | 保留为回款/付款流水 | 增加 `payment_type`（AR_RECEIPT/AP_PAYMENT/PAYROLL）、`business_id`、`idempotency_key` | 旧记录按 `AR_RECEIPT` 回填 |
| `public.fin_expense` | 保留 | 增加 `expense_claim_id`、`cost_center_id`、`approval_id` | 旧记录可为空 |
| `public.fin_budget` | 保留 | 增加 `budget_version`、`frozen_amount`、`responsible_center_id` | 旧记录版本置 1 |
| `public.sc_inventory` | 保留为库存汇总/库位记录 | 增加 `zone_type`、`quality_status`、`batch_required`；批次明细另建 `sc.inventory_batch`，用 `inventory_id` 外键 | 不新建重复的 `sc.inventory`；FEFO 以批次表为准 |
| `public.sc_purchase_order` | 保留为采购订单 | 增加 `grn_status`、`invoice_match_status`、`supplier_qualification_snapshot` | 旧单据状态映射为 `LEGACY` |
| `public.biz_approval` | 升级为统一审批主表 | 增加 `biz_type`、`biz_id`、`current_step`、`total_steps`、`snapshot_json`；新增 `public.biz_approval_step` | 旧审批记录回填 `biz_type=LEGACY`；不另建审批实例表 |

**迁移顺序（必须按此执行）**：
1. V13-a：先 `ALTER TABLE ... ADD COLUMN IF NOT EXISTS` 扩展 11 张表，全部新列可空或有默认值；不移动 schema、不改主键、不删旧列。
2. V13-b：建 `org.*`、`tw.two_invoice_policy`、`tw.invoice_chain`、`audit.operation_log`、`public.biz_approval_step` 等新表；`org.employee.department_id` 引用 `public.md_department.id`。
3. V13-c：同步更新 `RawTableService.TABLES`：保留 `public.md_customer` 等 12 张白名单，新增 `org.company/org.region/org.position/org.title/org.employee`、`tw.two_invoice_policy` 等；主数据浏览器仍可读旧表。
4. V14：终端两票制核验与复核（`tw.disposal_ticket`、复核字段、终端档案和发票链演示数据）；V15–V17 做品牌清理和发票链修正，保证演示结论可解释。
5. V18：供应链批次/出库/GRN/召回表；`sc.inventory_batch` 引用 `sc_inventory.id`，`sc.outbound_delivery_batch` 引用 `inventory_batch.id`。
6. V19：财务/绩效表；`fin_invoice.sales_order_id` 和 `outbound_delivery_id` 通过外键或显式校验建立关联；奖金追回台账引用 `fin.payroll_adjustment.id`。
7. V20：仅当所有代码已切换到新查询后，才评估把表 `SET SCHEMA`；若执行，必须先建 `public` 兼容视图并跑全量回归。毕业设计阶段**默认不做 schema 迁移**。

**禁止事项**：不得直接 DROP V7 表；不得在同一版本中既保留 `public.fin_invoice` 又新建 `fin.ar_invoice` 双写；不得让 `RawTableService` 的白名单引用不存在的 schema/table；不得在未迁移数据前给 `md_customer` 改名。


---

## 3. 六大业务模块与治理底座详细设计

### 3.1 模块一：主数据与组织管理（`org` + `public.md_*`）

1. **完整组织树与人员资质**：
   - 涵盖 **公司（`org.company`）→ 大区（`org.region`）→ 部门（`public.md_department`，兼容视图 `org.department`）→ 岗位（`org.position`）→ 职称（`org.title`，含执业药师/专业技术职称与资质到期日）→ 员工（`org.employee`，关联 `sys_user.id` 及直属上级、任职生效起止日期）**。
   - 部门与大区直接绑定财务成本中心编码（`cost_center_code`）或利润中心编码（`profit_center_code`）。
2. **多级渠道与业务主数据**：
   - **药品主数据（`sales.product`）**：维护批准文号、通用名、剂型、规格、包装转换比、储存条件（常温 / 阴凉 / 冷链 2–8℃）、有效期月数、标准成本与首营状态。
   - **渠道伙伴主数据（`public.md_customer`，域视图 `public.v_md_channel_partner`）**：V7 的 `md_customer` 保留为唯一物理主表，避免财务发票外键断裂；通过新增列统一管理四类角色及终端细分：
     - `TIER1_DISTRIBUTOR`（一级商：与中华人康医药直接签协议并完成第一票购销的商业公司）
     - `TIER2_DISTRIBUTOR`（二级商：从一级商进货、服务院外/基层/零售市场的分销商；能否进入公立医院链路由两票制政策与发票证据决定，不能仅凭角色直接判违规）
     - `LOGISTICS_3PL`（委托配送方：受托承运仓储物流，不买断货权、不开具药品购销发票；是否计入票据层级按属地细则配置）
     - `TERMINAL`（终端客户：细分 `PUBLIC_HOSPITAL` 公立医院 / `PRIVATE_HOSPITAL` 民营医院 / `GRASSROOTS_CLINIC` 基层诊所 / `DTP_PHARMACY` 双通道 DTP 药房 / `RETAIL_PHARMACY` 零售药店）
     - 关键票据属性：`billing_role`（ISSUING / LOGISTICS_ONLY / INTERNAL_TRANSFER）、`parent_partner_id`、`is_manufacturer_affiliate`、`is_import_agent`、`province_authorization`、`gsp_cert_no`、`gsp_expiry_date`、`two_invoice_exempt`、`exempt_reason`。
   - **实体消歧映射表（`public.md_terminal_alias`）**：将 DDI 与历史月度流向中的原始名称 `terminal_raw` / `upstreams` 映射至标准 `partner_id`。
3. **数据权限策略（`org.data_scope_policy`）**：
   - 定义五级行级数据范围：`SELF`（仅本人）、`DEPT`（本部门）、`REGION`（本大区及下属）、`COMPANY`（本公司全量）、`CUSTOM_PARTNERS`（指定渠道/终端清单），并配置列级脱敏字段集（如薪资、奖金、底价、采购单价）。

---

### 3.2 模块二：终端流向预警（流向穿透、两票制合规与处置闭环）

1. **多源流向接入与去噪**：
   - 保留现有 DDI 日流向（`raw_ddi_daily_flow`）、历史月度流向（物理表名 `raw_ogn_monthly_flow`，仅为遗留命名，不代表行业通用口径）和扫码明细（`raw_scan_detail`）数据结构与 `terminal_warning_record` 一对多/多对多（一终端多产品、一产品多终端）模型。
   - 导入流向批次时通过 `md_terminal_alias` 自动匹配标准渠道层级与大区；未匹配记录进入“主数据消歧待办队列”。
2. **分级规则与新增药企风控规则**：
   - 保留既有核心规则：较 25/26 年月均倍数分级（`≥20倍` 高风险、`≥10倍` 中风险）、突破单月历史最高点、扫码倍数背离、负向大额退货（直接高风险）。
   - **新增两票制与多轨渠道规则（政策驱动，不硬编码“二级商=三票”）**：
     - 新增 `tw.two_invoice_policy`：按 `province_code`、`terminal_type`、`drug_category`、`effective_from/to` 配置最大开票层级（通常公立医院为 2 票；院外/零售可配置为“不限制”或按地方细则），以及 `allow_3pl_no_invoice`、`allow_group_internal_transfer`、`allow_manufacturer_affiliate`、`allow_import_agent`、`max_internal_invoices`、`legal_basis`。
     - 新增 `tw.invoice_chain`：记录每个终端/产品的实际链路上游、开票主体、受票主体、发票号、发票日期、金额、票据类型（SALES_INVOICE / LOGISTICS_ONLY / INTERNAL_TRANSFER）和证据来源。
     - 规则先按终端类型与省份读取政策；对 `PUBLIC_HOSPITAL` 且政策上限为 2 时，按“实际开票层级”而非上游角色判断：若发票链存在 >2 次购销发票且无集团内部调拨/视同生产/委托配送等有效豁免证据，触发`两票制层级超限（高风险）`；若豁免证据齐全，输出`豁免通过`并保留依据。
     - 视同生产企业/集团内部调拨不自动放行：必须匹配 `is_manufacturer_affiliate`/`is_import_agent`/`parent_partner_id`/授权文件，并记录审批快照；缺证据时输出 `DATA_GAP`（转人工核验），不直接判高风险。
     - 院外零售、DTP、民营医院等按省级政策判断，不得套用公立医院两票制硬规则；跨区窜货按实际授权大区判断，商业压货按库存/纯销比判断。
     - **跨区窜货识别**：实际流向终端所属大区 ≠ 供货一级商/二级商授权大区 → 触发`疑似跨区窜货（高风险）`。
     - **商业压货识别**：联动供应链商业流转台账，当一级商/二级商期末库存与近 3 月终端纯销月均比值 `> 2.5`，且终端扫码环比未同步放大时 → 触发`渠道压货预警`。
3. **规则事实 + AI 融合诊断与处置工单（`public.tw_disposal_ticket`）**：
   - 保留 `TerminalWarningDiagnosisService`“固定规则数字事实 + Agent 关联事件库与证据生成判断/证据/处置建议”机制；
   - 新增人工复核状态（`UNREVIEWED` / `CONFIRMED_RISK` / `FALSE_POSITIVE` / `EXTERNAL_EVENT`）及闭环核查工单：支持派单给**销售**（核查终端收货与真实纯销）、**供应链**（核对批次出库与商业库存）、**财务**（暂缓客户授信或冻结商业返利），复核结果回写事件库/映射表。

---

### 3.3 模块三：财务中心（`fin` Schema — 业财融合与管理会计）

> **边界约束**：定位于中华人康医药的**管理会计与业财协同工作台**，聚焦经营核算、往来账龄、预算管控、责任中心与工资奖金发放衔接，不替代法定总账凭证、税务开票申报与外部个税算薪系统。

1. **营收、支出、利润（管理损益多维视图）**：
   - **营收**：对接销售开票（`public.fin_invoice`，含红冲/贷记单）及退货红冲、商业折让（Rebate），汇总毛收入与不含税净营收；
   - **单据桥接**：`sales_order.id` → `sc.outbound_delivery.sales_order_id` → `sc.outbound_delivery_batch.inventory_batch_id` → `sc.inventory_batch.batch_no/expiry_date`；`public.fin_invoice.outbound_delivery_id` 回写同一出库单，财务按批次加权成本计算毛利，避免“无批次号只能估成本”。
   - **成本与支出**：**通过出库批次关联表（`sc.outbound_delivery`）获取销售订单对应的实际 FEFO 批次加权成本**，归集期间费用（`fin.expense_claim`：学术推广、差旅、市场活动、冷链物流、办公费用）与人员薪酬分摊；
   - **利润**：按“期间 × 公司 × 大区 × 利润中心 × 产品线 × 客户”穿透输出**毛利、毛利率、费用率、营业利润与净利率**。
2. **应收应付、预算**：
   - **应收账款（AR）**：按客户与账期计算应收余额、**账龄分布（未到期、1–30天、31–60天、61–90天、90天+）**；超期或“在途+应收 > 授信额度”时自动锁定新订单发货，需经统一审批流特批放行。
   - **应付账款（AP）**：新建 `fin.ap_payable`，对接供应链**采购订单（PO）— 到货入库单（GRN）— 供应商发票**三单匹配（校验数量、含税单价与批号一致），支持采购退货红字冲抵应付。
   - **预算控制**：支持按年度/月度、成本中心与费用科目编制预算，实时追踪**预算总额、审批中冻结额、已发生额、可用余额**，超预算提交强制触发审批升级。
3. **成本 / 利润中心（`fin.responsibility_center`）**：
   - 职能、仓储物流及质管部门定义为**成本中心（COST_CENTER）**，考核费用预算偏差与单箱履约/损耗成本；
   - 销售大区与主力产品线定义为**利润中心（PROFIT_CENTER）**，除扣减产品成本与直接推广费外，还可按内部资金利率摊算**逾期应收资金占用成本**，纠偏“只冲量不回款”行为。
4. **工资发放调整、审批和支付计划**：
   - **调整单（`fin.payroll_adjustment`）**：汇总（a）ToB 销售模块审批通过的月/季度奖金；（b）组织异动引起的跨区补贴、岗位/职称调整差额；（c）终端窜货/压货或退货追回触发的合规扣减。
   - **多级审批与支付计划（`fin.payment_plan` / `fin.payment_plan_line`）**：经统一审批流完成`业务初审 → 人资/合规核验 → 财务复核 → 管理层终审`后，生成按付款日与资金科目汇总的**工资发放及对公应付支付计划**，对照可用资金预算与回款预测提示缺口并记录回执号。

---

### 3.4 模块四：ToB 销售与绩效（`sales` + `perf` Schema）

1. **客户归属、区域、目标**：
   - **客户归属矩阵（`sales.customer_assignment`）**：维护销售代表/商务经理 ↔ 渠道客户（一级商/二级商/终端）↔ 区域 ↔ 产品线的归属关系，支持**主责/协管分成比例（合计 100%）**与**生效/失效时间窗**，解决人员调区或离职交接时的历史订单切分。
   - **分级目标（`perf.sales_target_plan`）**：公司 → 大区 → 销售代表按月/季拆解**商业开票额、终端纯销流向额、回款额、新开发终端数**四维目标。
2. **销售额、毛利率、回款、退货**：
   - 统一指标口径：统计开票发货销售额与终端纯销参考额；基于财务关联的 `outbound_delivery` 批次成本与折让计算真实**毛利率**；关联 `fin.ar_receipt` 计算当期与累计**回款率**；关联供应链退货单与终端负向流向计算**退货额与退货率**。
3. **绩效评分、绩效评级**：
   - **可配置评分卡（`perf.eval_scheme` / `perf.scorecard`）**：按岗位配置权重（如销售额达成 35%、回款率 25%、毛利贡献 20%、终端纯销与合规拜访 20%），自动带入终端高风险窜货/压货核实扣分项；支持跨大区校准、**S/A/B/C/D 五档评级**及员工线上申诉复核。
4. **奖金规则、奖金计算、审批、跨期追回与发放**：
   - **规则引擎（`perf.bonus_rule`）**：支持阶梯达成提成率、回款率折算系数（如回款率低于门槛按比例暂缓发放）、毛利率保护红线与团队管理奖。
   - **跨期退货/窜货追回台账（`perf.bonus_clawback_ledger`）**：解决“上月奖金已发、次月发生大额退货或确认窜货”的真实难题——系统自动按原归属订单测算应追回奖金金额记入待扣台账，并在下期奖金计算时自动抵扣，抵扣后生成净额推送至财务。
   - **审批与发放闭环**：提供试算模拟、逐单可钻取的奖金明细（`perf.bonus_detail`）→ 经统一审批流（大区经理 → 销售总监 → 财务 → 管理层）通过后，通过**幂等接口**写入 `fin.payroll_adjustment` 进入支付计划。

---

### 3.5 模块五：供应链协同（`sc` Schema — GSP 约束下多轨协同）

1. **供应商准入（首营审核与硬阻断）**：
   - `sc.supplier_qualification` 记录营业执照、药品生产/经营许可证、GMP/GSP 证书、质量协议、授权书及效期；提前 60/30/7 天预警，**证照过期或资质冻结时系统自动硬阻断采购下单与到货收货**。
2. **多级流通履约网络（一级商、二级商、委托配送方与终端）**：
   - `sc.distribution_shipment` 统一管理药企发货至一级商、**委托配送方（3PL/SPO）**温控承运单（记录温控区间、委托协议号、不计票据层级），以及院外/零售通道的一级商向二级商调拨至终端流向台账；公立医院流向按 1.3 节政策矩阵校验实际发票链；有视同生产、集团内部调拨、委托配送等豁免证据的，记录依据后放行，缺证据的转人工核验。
3. **采购、批次效期、FEFO 与近效期**：
   - **采购流程**：补货触发请购（PR）→ 比价/配额 → 采购订单（PO）→ 到货质量验收（GRN，强制采集批号、生产日期、有效期、到达温度）→ 三单推送财务 AP。
   - **出库桥接与 FEFO**：新增 **`sc.outbound_delivery`（销售出库单）** 与 **`sc.outbound_delivery_batch`（出库批次明细）**，将 `sales_order` / `ar_invoice` 精确绑定到 `sc.inventory_batch`（精确到仓库、库区[常温/阴凉/冷链/待检/近效期专区/不合格/退货隔离]、批号、效期、状态）。出库强制执行 **FEFO（先到期先出）**，按 `expiry_date ASC` 分配批次，跳过 FEFO 需走审批流特批并记审计日志。
   - **近效期管控**：距失效 ≤180 天预警、≤90 天转入`NEAR_EXPIRY`锁定状态，生成促销消化、协议退换供应商或双人复核合规销毁工单。
4. **智能补货**：
   - 结合**近 3–6 月终端真实纯销（剔除压货异常脉冲）**、可用库存、在途采购、安全库存天数、提前期（LT）与最小起订量（MOQ）生成动态补货建议（`sc.replenishment_plan`）。
5. **退货召回与供应商绩效**：
   - **退货隔离（`sc.return_order`）**：销售退货强制先入“退货待验隔离区”，质管核验随货单、批号及冷链连续温度记录后方可判回可用库或转销毁，同时联动财务应收/应付冲红与销售奖金追回。
   - **分级召回（`sc.recall_task`）**：按批号一键穿透反查在库剩余、在途运输及已售一级商、二级商、委托配送方与终端客户清单，立即冻结库存并生成闭环召回通知单。
   - **供应商绩效（`sc.supplier_eval`）**：按 OTD/OTIF 准时足量率、到货合格率、来货剩余效期占比、价格差异率、冷链/证照合规率自动评分分级（A/B/C/淘汰），反馈采购配额。

---

### 3.6 模块六：AI 助手与多模态（受控、隔离、可溯源）

1. **平滑兼容现有 `ToolContext` 的权限升级**：
   - **现状审计**：代码库存在两个 `UserContext`：`com.jiangwei.ragkb.security.UserContext`（ThreadLocal 的 userId/departmentId/role）与 `com.jiangwei.salesAgent.security.UserContext.UserInfo`（含 regionId/repId，供销售工具使用）。不能直接替换，需做兼容适配。
   - **目标模型**：新增 `OrgDataScope`（`userId, role, companyId, regionIds, deptId, positionId, titleId, partnerIds, maskedFields, scopeVersion`），作为新模块唯一权限入参。
   - **兼容策略**：`SalesToolCallback` 在构造 `ToolContext` 时，同时写入原 `UserInfo`（保留 `regionId`/`repId` 供旧工具和单测）与 `OrgDataScope`；旧 `UserInfo.regionId` 仅作为 `regionIds` 的单元素兼容视图，禁止新代码读取。
   - **原生 SQL 强制**：新增 `ScopedJdbcTemplate.query(sql, params, scope, scopeColumns)`；`scopeColumns` 声明本次查询涉及的 `company_id/region_id/dept_id/owner_emp_id`，缺失则直接异常；新代码禁止直接注入 `JdbcTemplate`。用 ArchUnit 规则禁止 `com.jiangwei.platform.*` 新模块直接引用 `JdbcTemplate`。
   - **测试**：保留现有销售单测，新增 8 角色 × 5 种 scope 的矩阵测试，验证 JPA、ScopedJdbcTemplate、AI 工具、导出四条路径均不能越权。

2. **角色隔离的跨域工具矩阵**：
   - 延续“按角色装配工具，绝不让财务/薪酬工具暴露给无关角色”的原则：
     - `OrgMasterDataTool`（全员可读受限主数据与组织树）；
     - `TerminalReportTool`（终端流向预警摘要、排名与诊断）；
     - `FinanceCenterTool`（限 `FINANCE` / `MANAGEMENT` / `ADMIN`：损益、AR 账龄、预算、工资调整审批进度与支付计划）；
     - `SalesPerformanceTool`（限 `SALES_*` / `MANAGEMENT` / `ADMIN`：归属实绩、绩效评分卡、奖金试算与追回明细解释）；
     - `SupplyChainTool`（限 `SUPPLY_CHAIN` / `MANAGEMENT` / `ADMIN`：批次效期/FEFO 建议、近效期预警、补货与召回穿透、供应商绩效）。
3. **RAG 知识库与多模态单据协同**：
   - 在现有 pgvector + 全文混合检索、HyDE、Reranker 链路下扩建 GSP 规范、两票制合规政策、首营 SOP、绩效奖金与财务报销制度库，确保数据回答附带制度条款出处；
   - 增强 `ChatAttachmentService`：支持上传 Excel/CSV 流向表核对别名与倍数、供应商证照图片/PDF 提取到期日、冷链温度单/发票截图辅助财务与质管核验。

---

### 3.7 平台工程与治理底座（横切基础层）

1. **JPA + `JdbcTemplate` 混合栈的行级权限强制落地**：
   - 鉴于 `platform-server` 同时使用 Spring Data JPA 与大量原生 `JdbcTemplate` SQL，仅靠 JPA Filter 无法约束原生查询。规定新增模块所有原生 SQL 查询必须通过统一的 **`DataScopeSqlBuilder` / `ScopedJdbcTemplate`** 拼装基于 `OrgDataScope` 的 `WHERE` 过滤条件（`company_id / region_id / dept_id / owner_emp_id`），并在权限集成测试矩阵中验证跨公司、跨大区、跨人越权 100% 拦截。
2. **字段级动态脱敏（`SensitiveMaskSerializer`）**：
   - 对员工工资金额、奖金明细、客户合同底价、采购单价、单品成本与毛利额使用脱敏注解；非授权角色返回掩码或隐藏列，数据导出二次鉴权。
3. **统一审批工作流引擎（升级 `public.biz_approval`）**：
   - 扩充 `V7` 的 `public.biz_approval` 为多级审批主表（增加 `biz_type`[MD_CHANGE / CREDIT_HOLD / BUDGET_OVER / BONUS_PAYOUT / PAYROLL_ADJ / PAYMENT_PLAN / FEFO_WAIVER]、`biz_id`、`current_step`、`total_steps`、`snapshot_json`）并配套审批明细表 `public.biz_approval_step`，打通全部业务审批流。
4. **全链路审计、幂等与指标口径字典**：
   - 建表 `audit.operation_log` 记录敏感查询、导出、审批、支付计划放行、FEFO 特批、召回指令的变更前后快照与 `traceId`；
   - 金额统一 `NUMERIC(14,2)` + `BigDecimal`，奖金入账/支付计划/FEFO 扣减强制使用乐观锁版本号与 `Idempotency-Key` 幂等键；
   - 建表 `public.sys_metric_dict` 固化净营收、毛利率、回款率、退货率、OTIF、周转天数计算口径，前端图表与 AI 工具共享同一口径。

---

## 4. 核心 API 契约、增量路线与毕设实施分级

### 4.1 核心 REST API 路由规划（紧接现有 `/api/v1/**` 规范）

| 模块 | 核心端点规划 | 权限范围 |
| --- | --- | --- |
| **主数据与组织** | `GET/POST /api/v1/org/tree`、`GET/POST /api/v1/org/employees`、`GET/POST /api/v1/md/partners`、`POST /api/v1/md/aliases/verify`、`POST /api/v1/md/change-requests` | 全员按范围只读；`ADMIN`/HR 维护与发起变更 |
| **终端流向预警** | 保留 `/api/v1/terminal-warning/**`；新增 `POST /api/v1/terminal-warning/{id}/review`、`POST /api/v1/terminal-warning/{id}/tickets` | 销售/供应链/财务/管理层按处置工单协同 |
| **财务中心** | `GET /api/v1/finance/pnl`、`GET /api/v1/finance/ar-aging`、`GET/POST /api/v1/finance/ap-payables`、`GET/POST /api/v1/finance/budgets`、`GET /api/v1/finance/centers`、`GET/POST /api/v1/finance/payroll-adjustments`、`GET/POST /api/v1/finance/payment-plans` | `FINANCE` / `MANAGEMENT` / `ADMIN` |
| **ToB 销售绩效** | `GET/POST /api/v1/sales-perf/assignments`、`GET/POST /api/v1/sales-perf/targets`、`GET /api/v1/sales-perf/metrics`、`GET/POST /api/v1/sales-perf/scorecards`、`POST /api/v1/sales-perf/bonus-runs`、`POST /api/v1/sales-perf/bonus-runs/{id}/push-payroll` | `SALES_*`（按本人/大区/全司）/ `MANAGEMENT` / `ADMIN` |
| **供应链协同** | `GET/POST /api/v1/sc/qualifications`、`GET/POST /api/v1/sc/purchase-orders`、`POST /api/v1/sc/outbound/allocate-fefo`、`GET /api/v1/sc/inventory/expiry-alerts`、`GET /api/v1/sc/replenishment/suggestions`、`GET/POST /api/v1/sc/returns`、`POST /api/v1/sc/recalls`、`GET /api/v1/sc/supplier-evals` | `SUPPLY_CHAIN` / `MANAGEMENT` / `ADMIN` |
| **统一审批与审计** | `GET /api/v1/approvals/pending`、`POST /api/v1/approvals/{id}/action`、`GET /api/v1/audit/logs` | 对应审批人 / `ADMIN` / `MANAGEMENT` |

### 4.2 数据库迁移与毕设交付优先级分级（P0 / P1）

为确保本科毕业设计在有限周期内**高质量可运行交付、论文与代码严丝合缝**，工程实现按 **P0（核心闭环必做可演示）** 与 **P1（扩展增强与架构预留）** 分期推进。P0 采用“薄切片闭环”，每个模块只做一条能跑通的主链路，不追求大而全。

* **P0（必须完成并全链路可演示的核心闭环，约 10 周开发）**：
  - `V13`：V7 表就地扩展 + `org.*` 组织树 + `md_customer` 渠道属性/别名 + `OrgDataScope` + 统一审批/审计基础 + `tw.two_invoice_policy`/`tw.invoice_chain`。
  - **终端预警闭环**：保留现有 DDI/历史月度流向/扫码规则与 AI 说明；新增“公立医院发票层级核验 + 豁免证据 + 人工复核 + 处置工单”；院外/零售按政策配置，不套用公立医院规则。
  - **供应链 GSP 核心**：供应商首营资质阻断、采购订单/收货单/批次效期、`sc.outbound_delivery` 关联销售订单与 **FEFO 强制出库**、近效期预警、批号穿透召回演示；不要求完整 S&OP 预测。
  - **财务核心**：`public.fin_invoice` 扩展 AR、回款/账龄、费用、管理损益、成本/利润中心、工资发放调整单与支付计划最小闭环；AP 三单匹配只做“能匹配、能展示差异”的 P0 子集。
  - **ToB 销售绩效核心**：客户归属/区域/目标、销售额/毛利/回款/退货指标、评分卡与 S/A/B/C/D 评级、阶梯奖金试算/审批/推送财务工资调整。
  - **AI 与治理核心**：按角色装配 Terminal/Finance/SalesPerf/SupplyChain/Org 工具；`ScopedJdbcTemplate` 行级过滤；审计日志与敏感字段脱敏；RAG 引用 GSP/SOP。
* **P1（进阶增强项，论文架构完整覆盖，按周期弹性实现）**：
  - 跨期奖金负数追回自动结转、复杂动态表达式沙盒试算；
  - 供应链 S&OP 季节性预测、委托配送冷链温度时序接口、三单全自动容差匹配；
  - 多模态附件自动抽取入库建档、批量证照识别；
  - 预算版本/多级调整、完整 AP 账龄、资金缺口预测；
  - 全省份两票制细则库、集采/国谈/双通道药品例外库。

> **P0 接受标准**：能演示“销售订单/出库批次 → 财务营收与毛利 → 回款 → 绩效评分/奖金 → 工资调整与支付计划”一条闭环；能演示“终端异常 → 两票制/窜货/压货规则 → AI 说明 → 人工复核工单”；所有敏感数据按角色可见。P1 只要求在论文架构、接口和迁移脚本中预留，不要求全部可演示。
### 4.3 验收测试门禁
1. **8 角色越权测试**：验证界面路由、REST 接口、`ScopedJdbcTemplate` 原生 SQL、敏感字段脱敏及 AI 工具调用五层防越权 100% 通过；
2. **闭环数字一致性核对**：单月测试数据中，`销售出库单(FEFO批次成本) → 财务营收/毛利/AR回款 → 销售绩效评分/奖金核算 → 工资调整单 → 支付计划` 金额与数量零误差对齐；
3. **GSP 与两票制硬规则测试**：过期供应商下单阻断、公立医院超政策层级且无豁免证据时阻断、有视同生产/集团调拨/3PL 证据时放行、FEFO 最早效期自动分配、批号召回穿透全部已售多级渠道客户；
4. **AI 幻觉与检索门禁**：AI 输出所有业务数字 100% 源自受控工具返回，RAG 检索保持 Hit@K 与 MRR 达标。

---

## 5. 开发计划（摘要）

完整计划见 [`pharma-platform-development-plan.md`](pharma-platform-development-plan.md)。16 周按 P0 薄切片推进：

| 阶段 | 周次 | 交付 |
| --- | --- | --- |
| S0 范围与基线 | 1–2 | P0/P1 清单、角色矩阵、ER 图、V13 草稿、现有测试基线 |
| S1 组织/主数据/权限 | 3–4 | V13、组织树、渠道伙伴、别名、`OrgDataScope`、审批/审计 |
| S2 终端预警增强 | 5–6 | 两票制政策矩阵、发票链证据、复核/工单、报告详情 |
| S3 供应链核心 | 7–8 | 首营资质、采购/收货、批次效期、FEFO、出库、近效期、召回 |
| S4 财务核心 | 9–10 | 营收/费用/毛利、AR 账龄、成本利润中心、工资调整、支付计划 |
| S5 销售绩效 | 11–12 | 客户归属、目标、评分评级、奖金试算/审批/推送财务 |
| S6 AI 与治理 | 13 | 跨域工具、RAG、多模态、脱敏、审计、越权测试 |
| S7 集成与答辩 | 14–16 | 全链路验收、论文、PPT、演示脚本、备份 |

**P0 只承诺两条闭环**：业务闭环（订单/出库批次→财务毛利/回款→绩效/奖金→工资/支付）和风控闭环（终端异常→两票制/窜货/压货→AI 说明→复核工单）。P1（S&OP、完整 AP 三单容差、追回自动结转、证照自动抽取等）只做架构预留，不作为答辩必须演示项。


---

## 6. 口径依据与待确认事项

1. **两票制**：国办发〔2017〕13 号《国务院办公厅关于进一步改革完善药品生产流通使用政策的若干意见》；国医改办发〔2016〕4 号《关于在公立医疗机构药品采购中推行“两票制”的实施意见（试行）》及各省实施细则。具体豁免、3PL、集团内部调拨、偏远地区增票、药品类别例外，以属地省级细则和有效期为准；系统中必须配置，不写死在代码里。
2. **GSP**：药品经营质量管理规范及其附录；首营企业/首营品种、证照效期、批次/效期、冷链、FEFO、退货召回按 GSP 要求落地。
3. **论文题目待确认**：当前稿为《面向药企的规划管控平台的设计与实现》。“规划管控”在软件工程语境中易与战略规划/MRP 混淆，建议改为《面向药企的业财一体化经营管控平台的设计与实现》或《面向药企的数据驱动型经营管控平台的设计与实现》；Spec 内部统一用“业务管控平台”。
4. **企业名**：中华人康医药为化名，系虚构企业，与现实企业无关；所有演示数据应使用脱敏/编造数据，不复制真实客户、员工、价格和发票信息。
