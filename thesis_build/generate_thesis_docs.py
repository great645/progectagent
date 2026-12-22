from pathlib import Path
from shutil import copy2
import re
import zipfile
from lxml import etree as LET
from docx import Document
from docx.shared import Pt, Twips
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn

SRC = Path(r"D:\AAAA-ProjectAgent\docs\只读，不可修改")
OUT = Path(r"D:\AAAA-ProjectAgent\毕业论文材料修改版")
OUT.mkdir(parents=True, exist_ok=True)

TITLE = "面向药企的终端流向预警与经营管控平台的设计与实现"

# ---------------- 任务书内容（严格控制在1页，小四号宋体/TNR，1.5倍行距，首行缩进2汉字） ----------------
TASK_MAIN = (
    "平台含七模块：主数据与组织含公司、大区、部门、岗位、职称、员工及数据权限；"
    "终端流向预警用DDI/OGN/扫码融合AI诊断；财务管营收/支出/利润、应收应付/预算、"
    "成本/利润中心及工资发放调整审批与支付计划；ToB销售含客户归属/区域/目标、"
    "销售额/毛利率/回款/退货、绩效评分评级及奖金规则计算审批发放；供应链含供应商"
    "准入、一级/二级商/委托配送方/终端、采购、批次效期/FEFO/近效期/补货/退货召回"
    "与供应商绩效；AI多模态做问数/RAG/附件解析；治理含脱敏审计。"
)

TASK_REQ = (
    "采用B/S前后端分离架构。后端基于Java 21、Spring Boot 3与Spring AI实现工具调用、"
    "RAG溯源与多模态；PostgreSQL+pgvector、Redis与MinIO存储，Sa-Token管权限；"
    "前端用React与ECharts作SSE交互。"
)

TASK_SCHEDULE = [
    "前期：进行需求调研，论证技术路线可行性。完成开题报告、开题检查。完成需求分析。了解毕业设计（论文）原创承诺书内容。",
    "中期：进行系统分析、设计及实现。完成论文前三章。开展中期自查，根据反馈进行后续调整。",
    "后期：完成并提交毕业设计成果物。准备参加答辩。",
]

TASK_REFS = (
    "要求查阅近三年相关文献，范围涵盖医药GSP供应链、业财管控、大模型智能体与工具调用、"
    "检索增强生成及Web主流框架期刊或专著。"
)

TASK_OUTCOMES = [
    "（1）毕业设计论文",
    "（2）可运行或演示的成果物",
]

# ---------------- 开题报告 Page 2：选题的背景、目的和意义（约750~820字，填满1页） ----------------
OPEN_BG = [
    (
        "医药制造与流通受GSP、两票制、集采及追溯码强监管约束。药品经药企向一级商、二级商、"
        "委托配送方及医院药店终端多层流转，DDI日流向、OGN月度流向与扫码数据分散，终端异名"
        "多对多映射复杂，渠道压货、跨区窜货与异常退货难以早期识别。同时，组织中公司、大区、"
        "部门、岗位、职称、员工及数据权限边界不清，财务营收、支出、利润、应收应付、预算、成本/"
        "利润中心及工资发放调整，ToB销售客户归属、目标、回款、毛利与绩效奖金，以及供应链准入、"
        "批次效期、FEFO、近效期与召回各自建账、口径割裂。"
    ),
    (
        "现有ERP偏重事务记账，通用BI缺乏药企流向、效期与绩效规则；而大模型虽能理解自然语言"
        "并归因推理，却无法保证精确计算、行/列级数据权限与合规审计。因此，药企亟需将AI嵌入受控"
        "规则底座中，通过工具调用精确取数、RAG溯源GSP制度、规则与AI融合生成可解释预警并由人工"
        "审批兜底。基于此，本课题以中华人康医药为业务原型构建面向药企的终端流向预警与经营管控平台。"
    ),
]

OPEN_PURPOSE = [
    (
        "本课题旨在设计并实现一个服务于药企管理员、财务、ToB销售、供应链及管理层的统一平台，"
        "将分散的主数据、终端流向、财务核算、销售绩效与供应链流程接入同一组织底座，形成“主数据"
        "奠基—业务发生—规则预警与核算—AI归因诊断—审批执行—支付复盘”闭环。平台通过受控自然"
        "语言问数与角色驾驶舱消除“提需求—等SQL—人工对账”的延迟；使终端压货、窜货、逾期应收、"
        "近效期及断供风险提前暴露；让ToB销售绩效评级与奖金计算紧扣回款、毛利和合规指标并直连"
        "财务工资调整与支付计划，减少部门口径冲突。"
    ),
    (
        "在理论与工程实践上，课题探索“确定性规则约束+受控工具取数+RAG制度依据+规则与AI融合解释"
        "+人工审批复核”的企业大模型落地方法，严格隔离大模型计算越权与权限越界风险，沉淀可审计、"
        "可脱敏、可复用的药企数字化管控原型，兼具行业应用与工程示范价值。"
    ),
]

# ---------------- 开题报告 Page 3：课题的主要研究内容（约820~860字，填满1页） ----------------
OPEN_MAIN_CONTENT = (
    "平台构建七大闭环模块：（1）主数据与组织：统一药品、仓库、供应商及一级商、二级商、"
    "委托配送方、终端编码，管理公司、大区、部门、岗位、职称、员工及五级数据权限。（2）终端"
    "流向预警：接入DDI、OGN与扫码，支持一客多药、一药多客映射，规则分级并融合AI输出处置"
    "工单。（3）财务中心：归集营收、支出、利润，管应收应付及预算，绑定成本/利润中心，支撑"
    "工资发放调整、审批与支付计划。（4）ToB销售与绩效：管客户归属、区域与目标，算销售额、"
    "毛利率、回款、退货，做绩效评分评级及奖金规则计算、审批发放。（5）供应链协同：覆盖供应"
    "商准入、多级流转、采购、批次效期、FEFO、近效期、补货、退货召回与供应商绩效。（6）AI"
    "助手与多模态：受控问数、RAG溯源及表格图片解析。（7）平台治理：脱敏、审计与口径治理。"
)

OPEN_CORE_TECH = (
    "采用B/S前后端分离。后端基于Java 21、Spring Boot 3与Spring AI，经ToolContext注入"
    "权限执行工具调用；PostgreSQL pgvector实现向量与全文混合检索、重排溯源RAG及多模态解析；"
    "Sa-Token鉴权、Flyway迁移、Redis缓存、MinIO存储；前端用React 18、Ant Design与ECharts作SSE流式交互。"
)

OPEN_ENV = (
    "操作系统为Windows 11；后端用Java 21、Spring Boot 3、Spring AI与Maven；数据库为"
    "PostgreSQL 16（pgvector），Redis缓存，MinIO存文档；前端用React 18、Vite与ECharts，单体部署。"
)

OPEN_INNOVATION = (
    "一是提出“规则事实约束+Agent融合诊断”预警机制，规则保证数字零幻觉，Agent关联事件与"
    "财务供应链证据生成可复核归因及处置建议；二是基于统一组织与多级渠道构建“业—财—人—链”"
    "闭环，打通终端流向、成本利润中心、回款驱动奖金与工资支付计划及GSP批次FEFO召回；三是"
    "权限前置到工具执行期的多模态智能体，角色工具严格隔离且结论绑定数据与制度出处。"
)

OPEN_OUTCOME = "可运行或演示的成果物及符合毕业设计要求的论文。"


def set_run_fonts(run, size_pt=12, bold=False, is_ascii=False, color_rgb=None):
    run.font.name = "Times New Roman" if is_ascii else "宋体"
    rPr = run._element.get_or_add_rPr()
    rFonts = rPr.rFonts
    if rFonts is None:
        rFonts = OxmlElement("w:rFonts")
        rPr.insert(0, rFonts)
    if is_ascii:
        rFonts.set(qn("w:ascii"), "Times New Roman")
        rFonts.set(qn("w:hAnsi"), "Times New Roman")
        rFonts.set(qn("w:cs"), "Times New Roman")
        rFonts.set(qn("w:eastAsia"), "宋体")
    else:
        rFonts.set(qn("w:ascii"), "宋体")
        rFonts.set(qn("w:hAnsi"), "宋体")
        rFonts.set(qn("w:cs"), "宋体")
        rFonts.set(qn("w:eastAsia"), "宋体")
    if qn("w:hint") in rFonts.attrib:
        del rFonts.attrib[qn("w:hint")]
    run.font.size = Pt(size_pt)
    run.bold = bold
    if color_rgb is not None:
        run.font.color.rgb = color_rgb


def add_mixed_runs(p, text, size_pt=12, bold=False):
    """按 ASCII 与中文拆 Run：中文显式宋体，英文/数字显式 Times New Roman。"""
    for seg in re.findall(r"[A-Za-z0-9_+./-]+|[^A-Za-z0-9_+./-]+", text):
        is_ascii = bool(re.fullmatch(r"[A-Za-z0-9_+./-]+", seg))
        run = p.add_run(seg)
        set_run_fonts(run, size_pt=size_pt, bold=bold, is_ascii=is_ascii)


def set_para_format(p, line_spacing=1.5, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY, num_id=None):
    p.alignment = align
    pf = p.paragraph_format
    pf.line_spacing = line_spacing
    pf.space_before = Pt(0)
    pf.space_after = Pt(0)
    pPr = p._p.get_or_add_pPr()
    for tag in ("w:ind", "w:numPr"):
        old = pPr.find(qn(tag))
        if old is not None:
            pPr.remove(old)
    if num_id is not None:
        numPr = OxmlElement("w:numPr")
        ilvl = OxmlElement("w:ilvl")
        ilvl.set(qn("w:val"), "0")
        nid = OxmlElement("w:numId")
        nid.set(qn("w:val"), str(num_id))
        numPr.append(ilvl)
        numPr.append(nid)
        pPr.insert(0, numPr)
    elif indent_2_chars:
        ind = OxmlElement("w:ind")
        ind.set(qn("w:firstLineChars"), "200")
        ind.set(qn("w:firstLine"), "480")
        pPr.append(ind)
    else:
        ind = OxmlElement("w:ind")
        ind.set(qn("w:firstLineChars"), "0")
        ind.set(qn("w:firstLine"), "0")
        pPr.append(ind)


def clear_cell(cell):
    for p in list(cell.paragraphs):
        p._element.getparent().remove(p._element)


def add_p(cell, text, size_pt=12, bold=False, indent_2_chars=True,
          align=WD_ALIGN_PARAGRAPH.JUSTIFY, num_id=None, style_name=None):
    p = cell.add_paragraph()
    if style_name:
        try:
            p.style = style_name
        except Exception:
            pass
    set_para_format(p, line_spacing=1.5, indent_2_chars=indent_2_chars, align=align, num_id=num_id)
    add_mixed_runs(p, text, size_pt=size_pt, bold=bold)
    return p


def strip_comments_from_docx(docx_path: Path):
    """使用 lxml 移除模板中的批注节点和 comments XML，保留所有原始命名空间。"""
    tmp_path = docx_path.with_suffix(".tmp.docx")
    w_ns = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    comment_files = {
        "word/comments.xml",
        "word/commentsExtended.xml",
        "word/commentsIds.xml",
        "word/people.xml",
    }
    remove_tags = {
        f"{{{w_ns}}}commentRangeStart",
        f"{{{w_ns}}}commentRangeEnd",
        f"{{{w_ns}}}commentReference",
    }
    with zipfile.ZipFile(docx_path, "r") as zin, zipfile.ZipFile(tmp_path, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            if item.filename in comment_files:
                continue
            data = zin.read(item.filename)
            if item.filename == "word/document.xml":
                root = LET.fromstring(data)
                for el in list(root.iter()):
                    if el.tag in remove_tags:
                        parent = el.getparent()
                        if parent is not None:
                            if el.tag == f"{{{w_ns}}}commentReference" and parent.tag == f"{{{w_ns}}}r":
                                has_text = parent.find(f"{{{w_ns}}}t") is not None
                                if not has_text:
                                    r_parent = parent.getparent()
                                    if r_parent is not None:
                                        r_parent.remove(parent)
                                        continue
                            parent.remove(el)
                data = LET.tostring(root, encoding="utf-8", xml_declaration=True)
            elif item.filename == "word/_rels/document.xml.rels":
                rel_root = LET.fromstring(data)
                for rel in list(rel_root):
                    target = rel.attrib.get("Target", "")
                    if any(x in target for x in ("comments", "people")):
                        rel_root.remove(rel)
                data = LET.tostring(rel_root, encoding="utf-8", xml_declaration=True)
            elif item.filename == "[Content_Types].xml":
                ct_root = LET.fromstring(data)
                for ov in list(ct_root):
                    part = ov.attrib.get("PartName", "")
                    if any(x in part for x in ("comments", "people")):
                        ct_root.remove(ov)
                data = LET.tostring(ct_root, encoding="utf-8", xml_declaration=True)
            zout.writestr(item, data)
    tmp_path.replace(docx_path)


def build_task_doc() -> Path:
    src = SRC / "毕业论文任务书模板（软件开发、软件测试、游戏类方向）.docx"
    out = OUT / "毕业论文任务书-修改版.docx"
    copy2(src, out)
    doc = Document(out)
    table = doc.tables[0]

    # 题目单元格（Row 1）
    title_cell = table.rows[1].cells[0]
    clear_cell(title_cell)
    add_p(title_cell, TITLE, size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.CENTER)

    # 内容单元格（Row 3）
    body_cell = table.rows[3].cells[0]
    clear_cell(body_cell)

    add_p(body_cell, "一、课题主要任务", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT)
    add_p(body_cell, TASK_MAIN, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)

    add_p(body_cell, "二、课题基本要求", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT)
    add_p(body_cell, TASK_REQ, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)

    add_p(body_cell, "三、进度安排", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT)
    for line in TASK_SCHEDULE:
        add_p(body_cell, line, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)

    add_p(body_cell, "四、参考文献", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT)
    add_p(body_cell, TASK_REFS, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)

    add_p(body_cell, "五、预期成果物", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT)
    for line in TASK_OUTCOMES:
        add_p(body_cell, line, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.LEFT)

    # 模板表格后存在一个 16pt 空段落用于排版占位，将其高度压缩为 1pt，避免出现空白第二页
    if doc.paragraphs:
        tail_p = doc.paragraphs[-1]
        if not tail_p.text.strip():
            pf = tail_p.paragraph_format
            pf.space_before = Pt(0)
            pf.space_after = Pt(0)
            pf.line_spacing = Pt(1)
            pPr = tail_p._p.get_or_add_pPr()
            rPr = pPr.find(qn("w:rPr"))
            if rPr is None:
                rPr = OxmlElement("w:rPr")
                pPr.append(rPr)
            for tag in ("w:sz", "w:szCs"):
                old = rPr.find(qn(tag))
                if old is not None:
                    rPr.remove(old)
                el = OxmlElement(tag)
                el.set(qn("w:val"), "2")
                rPr.append(el)

    doc.core_properties.title = TITLE
    doc.save(out)
    strip_comments_from_docx(out)
    return out


def build_open_doc() -> Path:
    src = SRC / "开题报告.docx"
    out = OUT / "开题报告-修改版.docx"
    copy2(src, out)
    doc = Document(out)
    t = doc.tables[1]

    # Row 0：论文题目
    title_cell = t.rows[0].cells[1]
    clear_cell(title_cell)
    add_p(title_cell, TITLE, size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.CENTER)

    # Row 1：选题的背景、目的和意义（模板 numId=1 自动生成（1）（2））
    r1_cell = t.rows[1].cells[1]
    clear_cell(r1_cell)
    add_p(r1_cell, "选题的背景", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=1)
    for para in OPEN_BG:
        add_p(r1_cell, para, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)
    add_p(r1_cell, "目的和意义", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=1)
    for para in OPEN_PURPOSE:
        add_p(r1_cell, para, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)

    # Row 2：课题的主要研究内容（模板 numId=2 自动生成（1）~（5））
    r2_cell = t.rows[2].cells[1]
    clear_cell(r2_cell)
    add_p(r2_cell, "主要内容", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=2)
    add_p(r2_cell, OPEN_MAIN_CONTENT, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)
    add_p(r2_cell, "核心技术", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=2)
    add_p(r2_cell, OPEN_CORE_TECH, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)
    add_p(r2_cell, "开发和运行环境", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=2)
    add_p(r2_cell, OPEN_ENV, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)
    add_p(r2_cell, "创新点", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=2)
    add_p(r2_cell, OPEN_INNOVATION, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.JUSTIFY)
    add_p(r2_cell, "预期成果", size_pt=12, bold=False, indent_2_chars=False, align=WD_ALIGN_PARAGRAPH.LEFT, num_id=2)
    add_p(r2_cell, OPEN_OUTCOME, size_pt=12, bold=False, indent_2_chars=True, align=WD_ALIGN_PARAGRAPH.LEFT)

    # Row 3：工作进度计划（按模板固定写法，保留不动，但确保无红色或奇怪字体）
    doc.core_properties.title = TITLE
    doc.save(out)
    strip_comments_from_docx(out)
    return out


if __name__ == "__main__":
    t_path = build_task_doc()
    o_path = build_open_doc()
    task_chars = sum(len(x) for x in [TASK_MAIN, TASK_REQ, *TASK_SCHEDULE, TASK_REFS, *TASK_OUTCOMES])
    bg_chars = sum(len(x) for x in [*OPEN_BG, *OPEN_PURPOSE])
    main_chars = sum(len(x) for x in [OPEN_MAIN_CONTENT, OPEN_CORE_TECH, OPEN_ENV, OPEN_INNOVATION, OPEN_OUTCOME])
    print("Generated:", t_path)
    print("Generated:", o_path)
    print(f"Char counts (body only) -> Task: {task_chars}, Open R1 (BG+Purpose): {bg_chars}, Open R2 (Main): {main_chars}")
