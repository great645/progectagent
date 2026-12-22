from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\docs\pharma-platform-evolution-spec.md")
lines = p.read_text(encoding="utf-8").splitlines()

# Fix org table reference consistency
for i, line in enumerate(lines):
    if "部门（`org.department`）" in line:
        lines[i] = line.replace("部门（`org.department`）", "部门（`public.md_department`，兼容视图 `org.department`）")

# Normalize indentation for 3.1 channel block
for i, line in enumerate(lines):
    if "**渠道伙伴主数据（`public.md_customer`" in line:
        lines[i] = "   " + line.lstrip()
    if line.lstrip().startswith(("- `TIER1_DISTRIBUTOR`", "- `TIER2_DISTRIBUTOR`", "- `LOGISTICS_3PL`", "- `TERMINAL`", "- 关键票据属性")):
        lines[i] = "     " + line.lstrip()

# Normalize indentation for 3.2 rules block
for i, line in enumerate(lines):
    if "**新增两票制与多轨渠道规则（政策驱动" in line:
        lines[i] = "   " + line.lstrip()
    if line.lstrip().startswith(("- 新增 `tw.two_invoice_policy`", "- 新增 `tw.invoice_chain`", "- 规则先按终端类型", "- 视同生产企业/集团内部调拨", "- 院外零售、DTP", "- **跨区窜货识别**", "- **商业压货识别**")):
        lines[i] = "     " + line.lstrip()

# Normalize 3.3 bridge indentation
for i, line in enumerate(lines):
    if "**单据桥接**" in line:
        lines[i] = "   " + line.lstrip()

# Append policy basis section if absent
if not any("## 6. 口径依据" in line for line in lines):
    lines += [
        "",
        "---",
        "",
        "## 6. 口径依据与待确认事项",
        "",
        "1. **两票制**：国办发〔2017〕13 号《国务院办公厅关于进一步改革完善药品生产流通使用政策的若干意见》；国医改办发〔2016〕4 号《关于在公立医疗机构药品采购中推行“两票制”的实施意见（试行）》及各省实施细则。具体豁免、3PL、集团内部调拨、偏远地区增票、药品类别例外，以属地省级细则和有效期为准；系统中必须配置，不写死在代码里。",
        "2. **GSP**：药品经营质量管理规范及其附录；首营企业/首营品种、证照效期、批次/效期、冷链、FEFO、退货召回按 GSP 要求落地。",
        "3. **论文题目待确认**：当前稿为《面向药企的规划管控平台的设计与实现》。“规划管控”在软件工程语境中易与战略规划/MRP 混淆，建议改为《面向药企的业财一体化经营管控平台的设计与实现》或《面向药企的数据驱动型经营管控平台的设计与实现》；Spec 内部统一用“业务管控平台”。",
        "4. **企业名**：中华人康医药为化名，系虚构企业，与现实企业无关；所有演示数据应使用脱敏/编造数据，不复制真实客户、员工、价格和发票信息。",
    ]

p.write_text("\n".join(lines) + "\n", encoding="utf-8")
print("patched", len(lines))
