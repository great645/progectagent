from pathlib import Path

migration_dir = Path(r"D:\AAAA-ProjectAgent\platform-server\src\main\resources\db\migration")
changed = []
for p in migration_dir.glob("*.sql"):
    text = p.read_text(encoding="utf-8")
    if "华康" not in text and "huakang" not in text.lower():
        continue
    new = (text
           .replace("华康医院", "中华人康医院")
           .replace("华康药房", "中华人康药房")
           .replace("华康医药", "中华人康医药")
           .replace("华康制药", "中华人康医药")
           .replace("华康", "中华人康")
           .replace("huakang-demo.com", "zhonghuarenkang-demo.com")
           .replace("huakang", "zhonghuarenkang"))
    p.write_text(new, encoding="utf-8")
    changed.append(p.name)
print(changed)
