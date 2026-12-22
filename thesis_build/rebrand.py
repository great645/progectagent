from pathlib import Path

ROOT = Path(r"D:\AAAA-ProjectAgent")
skip_parts = {".git", "node_modules", "target", "dist", ".run", ".venv", "只读，不可修改"}
skip_files = {
    "V7__pharma_enterprise_modules.sql",
    "V10__terminal_warning_fake_business_data.sql",
    "V12__expand_terminal_fake_data.sql",
}
exts = {".java", ".md", ".tsx", ".ts", ".html", ".py", ".sql", ".json", ".yml", ".yaml", ".txt"}
count = 0
for p in ROOT.rglob("*"):
    if not p.is_file() or p.suffix.lower() not in exts:
        continue
    if any(part in skip_parts for part in p.parts):
        continue
    if p.name in skip_files:
        continue
    try:
        t = p.read_text(encoding="utf-8")
    except Exception:
        continue
    orig = t
    t = t.replace("中华人康医药", "中华人康医药")
    t = t.replace("中华人康医药", "中华人康医药")
    t = t.replace("中华人康医药商业集团", "中华人康医药商业集团")
    t = t.replace("中华人康医药", "中华人康医药")
    t = t.replace("中华人康月均", "中华人康月均")
    t = t.replace("中华人康历史基准", "中华人康历史基准")
    t = t.replace("中华人康侧", "中华人康侧")
    t = t.replace("中华人康医药", "中华人康医药")
    t = t.replace("zhonghuarenkang", "zhonghuarenkang").replace("ZHONGHUARENKANG", "ZHONGHUARENKANG")
    if t != orig:
        p.write_text(t, encoding="utf-8")
        count += 1
        print(p)
print("updated", count)
