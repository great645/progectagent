from pathlib import Path
import re

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Inches, Pt, RGBColor

ROOT = Path(r"D:\AAAA-ProjectAgent")
MD_PATH = ROOT / "docs" / "答辩演讲稿-逐字版.md"
OUT = ROOT / "docs" / "答辩演讲稿-逐字版.docx"

doc = Document()

# ---------- page setup ----------
for section in doc.sections:
    section.top_margin = Cm(2.2)
    section.bottom_margin = Cm(2.0)
    section.left_margin = Cm(2.3)
    section.right_margin = Cm(2.3)

# ---------- fonts / styles ----------
def set_east_asia(style_or_run, name):
    font = style_or_run.font
    font.name = name
    rpr = style_or_run.element.get_or_add_rPr() if hasattr(style_or_run, "element") else None
    if rpr is not None:
        rfonts = rpr.find(qn("w:rFonts"))
        if rfonts is None:
            rfonts = OxmlElement("w:rFonts")
            rpr.append(rfonts)
        rfonts.set(qn("w:eastAsia"), name)

normal = doc.styles["Normal"]
normal.font.name = "宋体"
normal.font.size = Pt(10.5)
normal.paragraph_format.line_spacing = 1.5
normal.paragraph_format.space_after = Pt(6)
set_east_asia(normal, "宋体")

for name, size, color in (("Heading 1", 18, "1F3864"), ("Heading 2", 14, "2E5496"), ("Heading 3", 12, "1F4E79"), ("Heading 4", 11, "1F4E79")):
    st = doc.styles[name]
    st.font.name = "微软雅黑"
    st.font.size = Pt(size)
    st.font.bold = True
    st.font.italic = False
    st.font.color.rgb = RGBColor.from_string(color)
    st.paragraph_format.space_before = Pt(12)
    st.paragraph_format.space_after = Pt(6)
    st.paragraph_format.line_spacing = 1.2
    set_east_asia(st, "微软雅黑")

# code style
from docx.enum.style import WD_STYLE_TYPE
code_style = doc.styles.add_style("Code Block", WD_STYLE_TYPE.PARAGRAPH)
code_style.font.name = "Consolas"
code_style.font.size = Pt(8.5)
code_style.font.color.rgb = RGBColor(0x33, 0x33, 0x33)
code_style.paragraph_format.left_indent = Cm(0.4)
code_style.paragraph_format.space_before = Pt(2)
code_style.paragraph_format.space_after = Pt(2)
code_style.paragraph_format.line_spacing = 1.0
set_east_asia(code_style, "Consolas")

# header
header = doc.sections[0].header
hp = header.paragraphs[0]
hp.text = "基于大模型的企业销售数据分析平台｜答辩演示逐字演讲稿"
hp.alignment = WD_ALIGN_PARAGRAPH.CENTER
for run in hp.runs:
    run.font.name = "微软雅黑"
    run.font.size = Pt(8)
    run.font.color.rgb = RGBColor(0x70, 0x70, 0x70)
    set_east_asia(run, "微软雅黑")

# footer page number
footer_p = doc.sections[0].footer.paragraphs[0]
footer_p.alignment = WD_ALIGN_PARAGRAPH.CENTER
r1 = footer_p.add_run("第 ")
r1.font.size = Pt(8)
fld_begin = OxmlElement("w:fldChar"); fld_begin.set(qn("w:fldCharType"), "begin")
instr = OxmlElement("w:instrText"); instr.set(qn("xml:space"), "preserve"); instr.text = " PAGE "
fld_end = OxmlElement("w:fldChar"); fld_end.set(qn("w:fldCharType"), "end")
run_fld = footer_p.add_run()
run_fld._r.append(fld_begin)
run_fld._r.append(instr)
run_fld._r.append(fld_end)
r2 = footer_p.add_run(" 页")
r2.font.size = Pt(8)

# ---------- cover ----------
for _ in range(3):
    doc.add_paragraph()
p = doc.add_paragraph(); p.alignment = WD_ALIGN_PARAGRAPH.CENTER
r = p.add_run("基于大模型的企业销售数据分析平台")
r.font.name = "微软雅黑"; r.font.size = Pt(26); r.bold = True
r.font.color.rgb = RGBColor(0x1F, 0x38, 0x64); set_east_asia(r, "微软雅黑")

p = doc.add_paragraph(); p.alignment = WD_ALIGN_PARAGRAPH.CENTER
r = p.add_run("答辩演示逐字演讲稿")
r.font.name = "微软雅黑"; r.font.size = Pt(20); r.bold = True
r.font.color.rgb = RGBColor(0x2E, 0x54, 0x96); set_east_asia(r, "微软雅黑")

p = doc.add_paragraph(); p.alignment = WD_ALIGN_PARAGRAPH.CENTER
r = p.add_run("—— 导师演示版 · 可逐字朗读 ——")
r.font.name = "微软雅黑"; r.font.size = Pt(12)
r.font.color.rgb = RGBColor(0x80, 0x80, 0x80); set_east_asia(r, "微软雅黑")

doc.add_paragraph()
doc.add_paragraph()

info = doc.add_table(rows=5, cols=2)
info.alignment = WD_TABLE_ALIGNMENT.CENTER
info.style = "Table Grid"
info_data = [
    ("学    生", "姜维"),
    ("班    级", "软件23007"),
    ("学    号", "23001020705"),
    ("专    业", "软件工程"),
    ("学    院", "软件学院"),
]
for i, (k, v) in enumerate(info_data):
    c0, c1 = info.rows[i].cells
    c0.text = ""; c1.text = ""
    pr = c0.paragraphs[0]; pr.alignment = WD_ALIGN_PARAGRAPH.CENTER
    rr = pr.add_run(k); rr.font.size = Pt(10.5); rr.bold = True
    pr2 = c1.paragraphs[0]; pr2.alignment = WD_ALIGN_PARAGRAPH.CENTER
    rr2 = pr2.add_run(v); rr2.font.size = Pt(10.5)
for row in info.rows:
    for cell in row.cells:
        cell.width = Cm(5.6)

doc.add_paragraph()
p = doc.add_paragraph(); p.alignment = WD_ALIGN_PARAGRAPH.CENTER
r = p.add_run("2026 年 11 月")
r.font.size = Pt(11); r.font.color.rgb = RGBColor(0x60, 0x60, 0x60)

doc.add_page_break()

# ---------- inline helpers ----------
BOLD_RE = re.compile(r"(\*\*.+?\*\*)")
CODE_RE = re.compile(r"(`[^`]+`)")

def add_inline(paragraph, text):
    # split bold and inline code first
    parts = re.split(r"(\*\*.*?\*\*|`[^`]+`)", text)
    for part in parts:
        if not part:
            continue
        if part.startswith("**") and part.endswith("**") and len(part) > 4:
            run = paragraph.add_run(part[2:-2]); run.bold = True
        elif part.startswith("`") and part.endswith("`") and len(part) > 2:
            run = paragraph.add_run(part[1:-1])
            run.font.name = "Consolas"
            run.font.size = Pt(9)
            run.font.color.rgb = RGBColor(0xB0, 0x30, 0x30)
        else:
            paragraph.add_run(part)

def shade(cell_or_par, color):
    tcPr = cell_or_par._tc.get_or_add_tcPr() if hasattr(cell_or_par, "_tc") else cell_or_par._p.get_or_add_pPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), color)
    tcPr.append(shd)

def add_code_block(lines):
    p = doc.add_paragraph(style="Code Block")
    for i, line in enumerate(lines):
        if i:
            p.add_run().add_break()
        p.add_run(line)
    shade(p, "F2F2F2")

def add_table(rows):
    if not rows:
        return
    header = [c.strip() for c in rows[0].strip().strip("|").split("|")]
    data = []
    for row in rows[1:]:
        if re.match(r"^\s*\|?[\s:|-]+\|?\s*$", row):
            continue
        cells = [c.strip() for c in row.strip().strip("|").split("|")]
        if len(cells) < len(header):
            cells += [""] * (len(header) - len(cells))
        data.append(cells[:len(header)])

    table = doc.add_table(rows=1 + len(data), cols=len(header))
    table.style = "Table Grid"
    table.alignment = WD_TABLE_ALIGNMENT.CENTER
    table.autofit = True
    # repeat header row on page break
    tr_pr = table.rows[0]._tr.get_or_add_trPr()
    tbl_header = OxmlElement("w:tblHeader")
    tbl_header.set(qn("w:val"), "true")
    tr_pr.append(tbl_header)
    for row in table.rows:
        tr_pr = row._tr.get_or_add_trPr()
        cant_split = OxmlElement("w:cantSplit")
        cant_split.set(qn("w:val"), "true")
        tr_pr.append(cant_split)
    for j, h in enumerate(header):
        cell = table.rows[0].cells[j]
        cell.text = ""
        p = cell.paragraphs[0]
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        add_inline(p, h)
        for run in p.runs:
            run.bold = True
            run.font.size = Pt(9)
        shade(cell, "D9E2F3")
    for i, row in enumerate(data, start=1):
        for j, value in enumerate(row):
            cell = table.rows[i].cells[j]
            cell.text = ""
            p = cell.paragraphs[0]
            add_inline(p, value)
            for run in p.runs:
                run.font.size = Pt(9)
    doc.add_paragraph()

# ---------- parse markdown body ----------
text = MD_PATH.read_text(encoding="utf-8")
lines = text.splitlines()
start = next(i for i, line in enumerate(lines) if line.strip() == "## 使用说明")
body = lines[start:]

i = 0
in_code = False
code_lines = []
table_buf = []
first_h2 = True

def flush_table():
    global table_buf
    if table_buf:
        add_table(table_buf)
        table_buf = []

while i < len(body):
    line = body[i]
    stripped = line.strip()

    if stripped.startswith("```"):
        if in_code:
            add_code_block(code_lines)
            code_lines = []
            in_code = False
        else:
            flush_table()
            in_code = True
        i += 1
        continue
    if in_code:
        code_lines.append(line)
        i += 1
        continue

    if stripped.startswith("|") and stripped.endswith("|"):
        table_buf.append(stripped)
        i += 1
        continue
    else:
        flush_table()

    if not stripped:
        i += 1
        continue

    if stripped.startswith("!["):
        m = re.match(r"!\[(.*?)\]\((.*?)\)", stripped)
        if m:
            img_path = ROOT / "docs" / m.group(2)
            if img_path.exists():
                p = doc.add_paragraph()
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
                run = p.add_run()
                run.add_picture(str(img_path), width=Inches(6.2))
                cap = doc.add_paragraph()
                cap.alignment = WD_ALIGN_PARAGRAPH.CENTER
                cr = cap.add_run(m.group(1))
                cr.font.size = Pt(9)
                cr.font.color.rgb = RGBColor(0x70, 0x70, 0x70)
            i += 1
            continue

    if stripped.startswith("#### "):
        doc.add_heading(stripped[5:], level=4)
        i += 1
        continue
    if stripped.startswith("### "):
        doc.add_heading(stripped[4:], level=3)
        i += 1
        continue
    if stripped.startswith("## "):
        title = stripped[3:]
        heading = doc.add_heading(title, level=2)
        if title.startswith("附录"):
            # 用段前分页，避免 add_page_break 恰好落在页首产生空白页
            heading.paragraph_format.page_break_before = True
        i += 1
        continue
    if stripped.startswith("# "):
        doc.add_heading(stripped[2:], level=1)
        i += 1
        continue

    if stripped.startswith("- "):
        p = doc.add_paragraph(style="List Bullet")
        add_inline(p, stripped[2:])
        i += 1
        continue
    if re.match(r"^\d+\.\s+", stripped):
        # 手写编号，避免 Word List Number 跨章节继续编号（出现 19、20…）
        p = doc.add_paragraph()
        p.paragraph_format.left_indent = Cm(0.74)
        p.paragraph_format.first_line_indent = Cm(-0.37)
        add_inline(p, stripped)
        i += 1
        continue

    p = doc.add_paragraph()
    add_inline(p, stripped)
    if stripped.startswith("【"):
        for run in p.runs:
            run.italic = True
            run.font.color.rgb = RGBColor(0x80, 0x80, 0x80)
    i += 1

flush_table()
if in_code and code_lines:
    add_code_block(code_lines)

# core properties
doc.core_properties.title = "基于大模型的企业销售数据分析平台 - 答辩演示逐字演讲稿"
doc.core_properties.author = "姜维"
doc.core_properties.subject = "导师演示版"
doc.core_properties.comments = "由答辩演讲稿 Markdown 生成"

OUT.parent.mkdir(parents=True, exist_ok=True)
doc.save(OUT)
print(OUT)
