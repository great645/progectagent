from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\docs\pharma-platform-evolution-spec.md")
lines = p.read_text(encoding="utf-8").splitlines()

# 1.1 nuance
for i, line in enumerate(lines):
    if "若出现一级商转开二级商再进公立医院（三票）" in line:
        lines[i] = line.replace(
            "若出现一级商转开二级商再进公立医院（三票）或跨授权区域销售，即涉嫌合规违纪或窜货。",
            "若无集团内部调拨、视同生产、委托配送等有效豁免证据，出现一级商转开二级商再进公立医院（三票）或跨授权区域销售，才构成合规违纪或窜货嫌疑；有豁免证据的按 1.3 节政策矩阵处理。"
        )
    if "不受院内两票制强制限制，允许" in line:
        lines[i] = line.replace(
            "不受院内两票制强制限制，允许",
            "通常不受院内两票制同等强度约束（以省级实施细则为准），允许"
        )

# 3.2 fix indentation: normalize leading spaces around the block
for i, line in enumerate(lines):
    if "**新增两票制与多轨渠道规则（政策驱动" in line:
        lines[i] = "    " + line.lstrip()
    if "**公立医院两票制强校验**" in line:
        lines[i] = "      " + line.lstrip()
    if "新增 `tw.two_invoice_policy`" in line or "新增 `tw.invoice_chain`" in line or "规则先按终端类型" in line or "视同生产企业/集团内部调拨" in line or "院外零售、DTP" in line:
        lines[i] = "      " + line.lstrip()
    if "**跨区窜货识别**" in line or "**商业压货识别**" in line:
        lines[i] = "      " + line.lstrip()

# 3.1 channel bullet indentation
for i, line in enumerate(lines):
    if "**渠道伙伴主数据（`public.md_customer`" in line:
        lines[i] = "    " + line.lstrip()
    if line.startswith("     - `TIER1_DISTRIBUTOR`") or line.startswith("     - `TIER2_DISTRIBUTOR`") or line.startswith("     - `LOGISTICS_3PL`") or line.startswith("     - `TERMINAL`") or line.startswith("     - 关键票据属性"):
        lines[i] = "      " + line.lstrip()

# 3.3 bridge indentation
for i, line in enumerate(lines):
    if "**单据桥接**" in line:
        lines[i] = "    " + line.lstrip()

# 3.5 nuance
for i, line in enumerate(lines):
    if "公立医院流向严格校验“药企→一级商→医院”两票制链路" in line:
        lines[i] = line.replace(
            "公立医院流向严格校验“药企→一级商→医院”两票制链路。",
            "公立医院流向按 1.3 节政策矩阵校验实际发票链；有视同生产、集团内部调拨、委托配送等豁免证据的，记录依据后放行，缺证据的转人工核验。"
        )

# 4.2 replace P0/P1
start = next(i for i, line in enumerate(lines) if "为确保本科毕业设计在有限周期内" in line)
end = next(i for i in range(start + 1, len(lines)) if "### 4.3" in lines[i])
new = """为确保本科毕业设计在有限周期内**高质量可运行交付、论文与代码严丝合缝**，工程实现按 **P0（核心闭环必做可演示）** 与 **P1（扩展增强与架构预留）** 分期推进。P0 采用“薄切片闭环”，每个模块只做一条能跑通的主链路，不追求大而全。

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
""".splitlines()
lines[start:end] = new

# 4.3 two-invoice test nuance
for i, line in enumerate(lines):
    if "公立医院二级开票阻断、FEFO 最早效期自动分配" in line:
        lines[i] = line.replace(
            "公立医院二级开票阻断、FEFO 最早效期自动分配",
            "公立医院超政策层级且无豁免证据时阻断、有视同生产/集团调拨/3PL 证据时放行、FEFO 最早效期自动分配"
        )

p.write_text("\n".join(lines) + "\n", encoding="utf-8")
print("patched", len(lines))
