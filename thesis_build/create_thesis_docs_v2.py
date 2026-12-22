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

TITLE = "面向药企的终端流向预警与经营管控平台的设计与实现"

TASK = [
    ("h", "一、课题主要任务"),
    ("b", "平台面向药企终端流向预警与经营管控，分管理员、财务、销售、供应链和管理层五类角色。管理员维护主数据、组织、权限和知识文档；财务维护营收、支出、利润、预算和工资发放调整；销售维护客户、目标、订单并查看销售额、毛利率、回款、退货、绩效与奖金；供应链维护供应商、采购、库存批次效期、补货和召回；管理层查看经营指标、预警和审批。平台支持终端流向预警、财务/销售/供应链联动、文档问答和 AI 诊断。"),
    ("h", "二、课题基本要求"),
    ("b", "采用 B/S 架构与前后端分离。后端基于 Java 21、Spring Boot 3 与 Spring AI，通过 Agent 工具调用完成受控取数、预警诊断和经营分析；使用检索增强生成构建企业制度、SOP 和产品文档知识库；数据层 PostgreSQL+pgvector、Redis 与 MinIO；前端使用 React、Ant Design 与 ECharts。"),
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
    ("b", "医药行业受 GSP、批次与效期、冷链、追溯码和两票制约束，终端流向由商业公司、经销商、医院和药店多层传递，终端进货、库存、扫码和回款数据分散；财务的营收、费用、利润和工资，销售的客户归属、目标和奖金绩效，供应链的采购、库存和效期也往往各自为政。现有 ERP 偏重事务记录，通用 BI 缺少药企口径，大模型又难以直接保证计算准确与数据权限。"),
    ("b", "因此，本课题以中华人康医药（化名）为原型，建设一个面向药企真实业务的终端流向预警与经营管控平台，把主数据、终端预警、财务中心、ToB 销售绩效、组织管理和供应链放在同一数据底座上，形成“数据—预警—诊断—决策—执行”的闭环。"),
    ("h", "（2）目的和意义"),
    ("b", "课题的目的是让财务、销售、供应链和管理层在同一平台上工作：终端异常能追溯到客户、产品和触发指标；营收、费用、利润、回款、库存和绩效能相互核对；销售奖金和绩效评级有规则、有审批、有留痕。对业务人员，减少等待报表和跨部门对账；对管理层，提前发现压货、退货、近效期和绩效异常。"),
    ("b", "理论上，课题将药企规则、统一指标与大模型工具调用、检索增强生成结合，探索“规则约束 + 模型解释 + 人工复核”的企业决策方法；实践中形成可运行、可审计的药企业务平台原型，为后续真实部署提供参考。"),
]

OPEN_R2 = [
    ("h", "（1）主要内容"),
    ("b", "平台面向药企终端流向预警与经营管控。终端预警接入 DDI 日流向、OGN 历史月度流向和扫码明细，按批次、历史月均、单月最高点、扫码倍数和负向退货规则分级；支持一个客户对应多个产品、一个产品对应多个客户，报告可按客户展开查看当月、历史基准、倍数、触发指标和预警说明。"),
    ("b", "主数据与组织模块统一药品、客户、供应商、仓库、大区、部门、岗位、职称和员工，建立编码、生效日期和数据范围。财务中心覆盖营收、支出、利润、应收应付、预算、成本/利润中心和工资发放调整，并与销售订单、回款、库存成本联动。ToB 销售模块管理客户归属、目标、订单、销售额、毛利率、回款、退货、绩效评分、奖金规则、发放审批和绩效评级。"),
    ("b", "供应链模块调研了供应商准入与资质、采购申请/订单/收货/发票匹配、批次与效期、冷链、FEFO、近效期、安全库存、补货预测、退货召回和供应商绩效，并与财务应付、销售可用库存和质量管理联动。AI 助手通过工具调用完成受控取数、排名和诊断，通过 RAG 检索制度、SOP 和产品资料，支持 PDF、Word、Excel、CSV 和图片附件问答。"),
    ("h", "（2）核心技术"),
    ("b", "系统采用 B/S 架构和前后端分离。后端基于 Java 21、Spring Boot 3 与 Spring AI，通过 ChatClient 和工具调用实现 Agent，把指标计算和权限过滤放在后端；通过检索增强生成构建企业知识库，将文档解析分块后写入 PostgreSQL 的 pgvector 字段，检索时融合向量与关键词并重排；通过 Sa-Token 完成认证授权，通过 SSE 输出流式结果；前端使用 React、Ant Design 与 ECharts。"),
    ("h", "（3）开发和运行环境"),
    ("b", "操作系统使用 Windows 11；后端使用 Java 21、Spring Boot 3、Spring AI 和 Maven；数据库为 PostgreSQL 16（pgvector 扩展），Redis 用于缓存，MinIO 用于文档存储；前端使用 React 18、Vite 和 ECharts，服务以单体方式部署。"),
    ("h", "（4）创新点"),
    ("b", "针对药企终端预警只列现象、缺少解释的问题，提出“规则事实 + AI 判断”的融合预警：规则保证数字可核验，AI 负责证据组织、风险解释和跨部门处置建议，并保留人工复核。平台还把终端流向、财务利润、销售绩效和供应链库存放在同一主数据和期间口径下，支持 ToB 销售奖金与绩效评级的规则化、可追溯，并结合 GSP 的批次效期、FEFO 和近效期要求形成供应链预警。"),
    ("h", "（5）预期成果"),
    ("b", "可运行或演示的药企终端预警与经营管控平台，以及符合毕业设计要求的论文。"),
]


def set_run(run, size=10, bold=False):
    run.font.name = "Times New Roman"
    run._element.get_or_add_rPr().rFonts.set(qn("w:eastAsia"), "宋体")
    run.font.size = Pt(size)
    run.bold = bold


def add_para(cell, kind, text, size=10, line=1.0, indent=True):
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
        pf.first_line_indent = Cm(0.74) if indent else Cm(0)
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


# ---------------- 任务书：一页 ----------------
task_src = SRC / "毕业论文任务书模板（软件开发、软件测试、游戏类方向）.docx"
task_out = OUT / "毕业论文任务书-修改版.docx"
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
# 删除表格后用于占位的空段落，避免任务书出现空白第二页
for p in list(task_doc.paragraphs):
    if not p.text.strip():
        p._element.getparent().remove(p._element)
task_doc.core_properties.title = TITLE
task_doc.save(task_out)

# ---------------- 开题报告：保留原格式/字数 ----------------
open_src = SRC / "开题报告.docx"
open_out = OUT / "开题报告-修改版.docx"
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
# R3 进度计划保留原文不动

open_doc.core_properties.title = TITLE
open_doc.save(open_out)
print(task_out)
print(open_out)
