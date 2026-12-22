from docx import Document
from pathlib import Path

base = Path(r"D:\AAAA-ProjectAgent\docs\只读，不可修改")
for name in ["毕业论文任务书模板（软件开发、软件测试、游戏类方向）.docx", "开题报告.docx"]:
    p = base / name
    print("\n" + "=" * 100)
    print("FILE:", name)
    doc = Document(p)
    print("PARAGRAPHS:", len(doc.paragraphs), "TABLES:", len(doc.tables), "SECTIONS:", len(doc.sections))
    print("\n--- PARAGRAPHS ---")
    for i, para in enumerate(doc.paragraphs):
        txt = para.text.strip()
        if txt:
            print(f"[P{i}] ({para.style.name}) {txt}")
    for ti, table in enumerate(doc.tables):
        print(f"\n--- TABLE {ti} rows={len(table.rows)} cols={len(table.columns)} ---")
        for ri, row in enumerate(table.rows):
            cells = []
            seen = set()
            for cell in row.cells:
                if id(cell._tc) in seen:
                    continue
                seen.add(id(cell._tc))
                cells.append(cell.text.replace("\n", " / ").strip())
            print(f"[R{ri}] " + " | ".join(cells))
