from docx import Document
from pathlib import Path

base = Path(r"D:\AAAA-ProjectAgent\docs\只读，不可修改")
for name in ["毕业论文任务书模板（软件开发、软件测试、游戏类方向）.docx", "开题报告.docx"]:
    print("\nFILE", name)
    doc = Document(base / name)
    for ti, table in enumerate(doc.tables):
        print("TABLE", ti)
        for ri, row in enumerate(table.rows):
            cell = row.cells[0]
            if not cell.text.strip():
                continue
            print(" ROW", ri, "width", cell.width, "paras", len(cell.paragraphs))
            for pi, p in enumerate(cell.paragraphs[:5]):
                if not p.text.strip():
                    continue
                print("  P", pi, "style", p.style.name, "align", p.alignment,
                      "spacing", p.paragraph_format.line_spacing, p.paragraph_format.space_before, p.paragraph_format.space_after)
                for run in p.runs[:3]:
                    print("   run:", repr(run.text[:30]), "font", run.font.name, "size", run.font.size,
                          "bold", run.bold, "eastAsia", run._element.rPr.rFonts.get('{http://schemas.openxmlformats.org/wordprocessingml/2006/main}eastAsia') if run._element.rPr is not None and run._element.rPr.rFonts is not None else None)
