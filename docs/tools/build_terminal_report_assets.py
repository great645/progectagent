from pathlib import Path
import json
import sys
from datetime import date

PROJECT = Path(r"C:\Users\15102\Desktop\terminal-warning")
OUT = Path(r"D:\AAAA-ProjectAgent\unified-front\public\reports")
OUT.mkdir(parents=True, exist_ok=True)

sys.path.insert(0, str(PROJECT))
sys.path.insert(0, str(PROJECT / "src"))
sys.path.insert(0, str(PROJECT / ".venv" / "Lib" / "site-packages"))

import run_daily  # noqa: E402
import render  # noqa: E402
import report_template  # noqa: E402
import ranking_view  # noqa: E402

# 合成数据：仅用于版式演示，不含任何真实终端/客户/产品/业务数值
rows = []
for i in range(1, 9):
    rows.append({
        "terminal": f"示例终端 {chr(64 + i)}",
        "terminal_raw": f"示例终端 {chr(64 + i)}",
        "product": f"DEMO-{i:03d}",
        "cur_qty": [16800, 14200, 12600, 11800, 10400, 9800, -12000, 11200][i - 1],
        "upstreams": "示例上游企业",
        "y25_tot": [7000, 12000, 10000, 6000, 20000, 0, 15000, 8000][i - 1],
        "y25_n": [10, 10, 10, 10, 10, 0, 10, 10][i - 1],
        "y25_max": [9000, 15000, 12000, 8000, 24000, 0, 18000, 10000][i - 1],
        "y26_tot": [50000 + i * 4000][0],
        "y26_n": 9,
        "y26_max": 15000 + i * 600,
        "scan_type": "示例销售出库",
        "scan_tot": 50000 + i * 2000,
        "scan_n": 9,
        "scan_cur": 0,
        "scan_mapped": True,
        "has_type": True,
        "party_id": f"DEMO-P-{i:03d}",
    })

fixture = {"batches": [{
    "month": "2026-11",
    "cutoff": "2026-11-09",
    "y26_months": 10,
    "rows": rows,
}]}
fixture_path = Path(r"D:\AAAA-ProjectAgent\.run\terminal-warning-demo-fixture.json")
fixture_path.parent.mkdir(parents=True, exist_ok=True)
fixture_path.write_text(json.dumps(fixture, ensure_ascii=False, indent=2), encoding="utf-8")

raw_batches = run_daily.load_fixture(str(fixture_path), 10000)
batches = run_daily.assemble(raw_batches, 10000)
b = batches[-1]
# 演示排名统一归入“医院”类型，保证默认筛选下能看到全部合成终端；
# 90 码也改成明显的 DEMO 编号，避免看起来像真实机构编码。
ranking = b.get("ranking") or {}
party_map = {}
for idx, term in enumerate(ranking.get("terminals", []), start=1):
    term[0] = 0
    party_map[term[1]] = f"DEMO-90-{idx:03d}"
    term[2] = party_map[term[1]]
for row in ranking.get("rows", []):
    row[1] = 0
    row[3] = party_map.get(row[2], "DEMO-90-000")

meta = {
    "title": "终端客户异常预警日报",
    "run_date": "2026-11-12",
    "cutoff": b["cutoff"].isoformat(),
    "summary": b["summary"],
    "subject": "终端客户异常预警 · 演示批次",
    "batch_note": "演示批次：仅用于版式展示，数据为脱敏占位数据。",
    "report_links": [],
}

template_path = PROJECT / "outputs" / "preview_two_months" / "20261112" / "终端客户异常预警_试跑数据_202611_20261112.html"
template = template_path.read_text(encoding="utf-8")

warning_html = report_template.render_report_from_template(
    template, b, meta, meta["run_date"], meta["cutoff"], b["months"], is_current=True)
ranking_html = ranking_view.merge(warning_html, b["ranking"], b["ym"], b["label"])
email_html = render.render_email(batches, meta)

for name, html in (("terminal-warning.html", warning_html),
                   ("terminal-ranking.html", ranking_html),
                   ("terminal-email.html", email_html)):
    html = html.replace("OGN", "DEMO")
    import re
    html = re.sub(r"\bognLv\b", "demoLv", html)
    html = re.sub(r"\bognLevel\b", "demoLevel", html)
    html = re.sub(r"\bogn\b", "demoBase", html)
    if name == "terminal-ranking.html":
        html = html.replace("</body>", """
<script>
window.addEventListener('load', function () {
  var p = new URLSearchParams(location.search).get('panel') || 'panel-rank';
  var btn = document.querySelector('[data-panel="' + p + '"]');
  if (btn) btn.click();
});
</script>
</body>""")
    (OUT / name).write_text(html, encoding="utf-8")
    print(name, len(html))
