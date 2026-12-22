from pathlib import Path
from shutil import copy2
from docx import Document
from docx.shared import Pt, Cm
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_ROW_HEIGHT_RULE
from docx.oxml.ns import qn

SRC = Path(r"D:\AAAA-ProjectAgent\docs\只读，不可修改")
OUT = Path(r"D:\AAAA-ProjectAgent\毕业论文材料修改版")
OUT.mkdir(parents=True, exist_ok=True)

TITLE = "面向药企的业财一体化经营管控平台的设计与实现"

TASK = [
    ("h", "一、课题主要任务"),
    ("b", "药企在 GSP、两票制、集采和追溯监管下，终端流向、财务、销售绩效、组织与供应链数据分散，异常发现滞后、口径割裂。本平台定位为药企轻量化业务管控平台，以主数据和统一组织为底座，建设主数据与组织、终端流向预警、财务中心、ToB 销售绩效、供应链、AI 助手和平台治理七个模块，打通终端流向—财务利润—销售奖金—库存效期，形成预警、诊断、审批和复盘闭环。AI 不直接算数，而是嵌入受控工具层：负责理解问题、调用工具、组织证据和生成解释，指标计算、权限过滤和审批仍由后端规则完成。"),
    ("h", "二、课题基本要求"),
    ("b", "采用 B/S 架构与前后端分离。后端基于 Java 21、Spring Boot 3 与 Spring AI，通过 Agent 工具调用完成受控取数、RAG 制度检索和多模态附件解析；数据层 PostgreSQL+pgvector、Redis 与 MinIO；前端使用 React、Ant Design 与 ECharts；Sa-Token 管权限，SSE 做流式交互。"),
    ("h", "三、进度安排"),
    ("b", "前期：进行需求调研，论证技术路线可行性。完成开题报告、开题检查。完成需求分析。了解毕业设计（论文）原创承诺书内容。"),
    ("b", "中期：进行系统分析、设计及实现。完成论文前三章。开展中期自查，根据反馈进行后续调整。"),
    ("b", "后期：完成并提交毕业设计成果物。准备参加答辩。"),
    ("h", "四、参考文献"),
    ("b", "要求查阅近三年为主的相关领域文献资料，参考文献主要范围是：智能体与工具调用、检索增强生成、Web 前端主流框架开发等方面的期刊或专著类文献。"),
    ("h", "五、预期成果物"),
    ("b", "（1）毕业设计论文"),
    ("b", "（2）可运行或演示的成果物"),
]

OPEN_R1 = [
    ("h", "（1）选题的背景"),
    ("b", "医药制造与流通受 GSP、两票制、集采及追溯码强监管约束。药品经药企向一级商、二级商、委托配送方及医院药店终端多层流转，DDI 日流向、月度流向与扫码数据分散，终端异名多对多映射复杂，渠道压货、跨区窜货与异常退货难以早期识别。同时，组织中公司、大区、部门、岗位、职称、员工及数据权限边界不清，财务营收、支出、利润、应收应付、预算、成本/利润中心及工资发放调整，ToB 销售客户归属、目标、回款、毛利与绩效奖金，以及供应链准入、批次效期、FEFO、近效期与召回各自建账、口径割裂。"),
    ("b", "现有 ERP 偏重事务记账，通用 BI 缺乏药企流向、效期与绩效规则；大模型虽能理解自然语言并归因推理，却无法保证精确计算、行/列级数据权限与合规审计。因此，将 AI 嵌入受控规则底座中，通过工具调用精确取数、RAG 溯源 GSP 制度、规则与 AI 融合生成可解释预警并由人工审批兜底。基于此，本课题以星阙医药（化名，系虚构企业，现实中不存在）为业务原型，构建面向药企的业财一体化经营管控平台。"),
    ("h", "（2）目的和意义"),
    ("b", "本课题旨在设计并实现一个服务于药企管理员、财务、ToB 销售、供应链及管理层的统一平台，将分散的主数据、终端流向、财务核算、销售绩效与供应链流程接入同一组织底座，形成“主数据奠基—业务发生—规则预警与核算—AI 归因诊断—审批执行—支付复盘”闭环。平台通过受控自然语言问数与角色驾驶舱消除“提需求—等 SQL—人工对账”的延迟；使终端压货、窜货、逾期应收、近效期及断供风险提前暴露；让 ToB 销售绩效评级与奖金计算紧扣回款、毛利和合规指标并直连财务工资调整与支付计划。"),
    ("b", "课题探索“确定性规则约束 + 受控工具取数 + RAG 制度依据 + AI 融合解释 + 人工复核”的企业大模型落地方法，隔离模型越权与权限风险，沉淀可审计、可脱敏的药企数字化原型。"),
]

OPEN_R2 = [
    ("h", "（1）主要内容"),
    ("b", "平台定位为药企轻量化业务管控平台：以主数据和统一组织为底座，覆盖业务过程、财务核算、销售绩效与供应链协同，不做生产制造、法定总账和税务申报。平台构建七大闭环模块：（1）主数据与组织：统一药品、仓库、供应商及一级商、二级商、委托配送方、终端编码，管理公司、大区、部门、岗位、职称、员工及五级数据权限。（2）终端流向预警：接入 DDI 日流向、历史月度流向和扫码明细，支持一客多药、一药多客映射，规则分级并融合 AI 输出处置工单。（3）财务中心：归集营收、支出、利润，管应收应付及预算，绑定成本/利润中心，支撑工资发放调整、审批与支付计划。（4）ToB 销售与绩效：管客户归属、区域与目标，算销售额、毛利率、回款、退货，做绩效评分评级及奖金规则计算、审批发放。（5）供应链协同：覆盖供应商准入、多级流转、采购、批次效期、FEFO、近效期、补货、退货召回与供应商绩效。（6）AI 助手与多模态：受控问数、RAG 溯源及表格图片解析。（7）平台治理：脱敏、审计与口径治理。"),
    ("h", "（2）核心技术"),
    ("b", "采用 B/S 前后端分离。后端基于 Java 21、Spring Boot 3 与 Spring AI，经 ToolContext 注入权限执行工具调用；PostgreSQL pgvector 实现向量与全文混合检索、重排溯源 RAG 及多模态解析；Sa-Token 鉴权、Redis 缓存、MinIO 存储；前端用 React 18、Ant Design 与 ECharts 作 SSE 流式交互。"),
    ("h", "（3）开发和运行环境"),
    ("b", "操作系统为 Windows 11，内存为 16G，通过单体部署形式部署于本地。"),
    ("h", "（4）创新点"),
    ("b", "一是提出“规则事实约束 + Agent 融合诊断”预警机制，规则保证数字零幻觉，Agent 关联事件与财务供应链证据生成可复核归因及处置建议；二是基于统一组织与多级渠道构建“业—财—人—链”闭环，打通终端流向、成本利润中心、回款驱动奖金与工资支付计划及 GSP 批次 FEFO 召回；三是权限前置到工具执行期的多模态智能体，角色工具严格隔离且结论绑定数据与制度出处。"),
    ("h", "（5）预期成果"),
    ("b", "可运行或演示的成果物及符合毕业设计要求的论文。"),
]


def set_run(run, size, bold=False):
    run.font.name = "Times New Roman"
    run._element.get_or_add_rPr().rFonts.set(qn("w:eastAsia"), "宋体")
    run.font.size = Pt(size)
    run.bold = bold


def add_para(cell, kind, text, size, line):
    p = cell.add_paragraph()
    p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
    pf = p.paragraph_format
    pf.line_spacing = line
    pf.space_before = Pt(0)
    pf.space_after = Pt(0)
    if kind == "h":
        pf.first_line_indent = Cm(0)
        pf.space_before = Pt(2)
        run = p.add_run(text)
        set_run(run, size + 0.5, True)
    else:
        pf.first_line_indent = Cm(0.74)
        run = p.add_run(text)
        set_run(run, size, False)


def clear_cell(cell):
    for p in list(cell.paragraphs):
        p._element.getparent().remove(p._element)


def allow_split(table):
    for row in table.rows:
        trPr = row._tr.get_or_add_trPr()
        for cant in trPr.findall(qn("w:cantSplit")):
            trPr.remove(cant)
        try:
            row.height_rule = WD_ROW_HEIGHT_RULE.AUTO
        except Exception:
            pass


task_src = SRC / "毕业论文任务书模板（软件开发、软件测试、游戏类方向）.docx"
task_out = OUT / "毕业论文任务书-最终版.docx"
copy2(task_src, task_out)
task_doc = Document(task_out)
table = task_doc.tables[0]
allow_split(table)

title_cell = table.rows[1].cells[0]
clear_cell(title_cell)
p = title_cell.add_paragraph()
p.alignment = WD_ALIGN_PARAGRAPH.CENTER
p.paragraph_format.line_spacing = 1.0
run = p.add_run(TITLE)
set_run(run, 12, True)

cell = table.rows[3].cells[0]
clear_cell(cell)
for kind, text in TASK:
    add_para(cell, kind, text, size=10.5, line=1.2)
for p in list(task_doc.paragraphs):
    if not p.text.strip():
        p._element.getparent().remove(p._element)
task_doc.core_properties.title = TITLE
task_doc.save(task_out)

open_src = SRC / "开题报告.docx"
open_out = OUT / "开题报告-最终版.docx"
copy2(open_src, open_out)
open_doc = Document(open_out)
ot = open_doc.tables[1]
allow_split(ot)

title_cell = ot.rows[0].cells[1]
clear_cell(title_cell)
p = title_cell.add_paragraph()
p.alignment = WD_ALIGN_PARAGRAPH.CENTER
p.paragraph_format.line_spacing = 1.5
run = p.add_run(TITLE)
set_run(run, 12, True)

for idx, blocks in ((1, OPEN_R1), (2, OPEN_R2)):
    cell = ot.rows[idx].cells[1]
    clear_cell(cell)
    for kind, text in blocks:
        add_para(cell, kind, text, size=12, line=1.5)

open_doc.core_properties.title = TITLE
open_doc.save(open_out)
print(task_out)
print(open_out)
