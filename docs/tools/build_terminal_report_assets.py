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
        "terminal": ["中华人康医药·华东一区", "中华人康医药·华南二区", "仁泽医院", "安和堂药房", "云川医药", "星海医疗", "康宁医院", "远山医药"][i - 1],
        "terminal_raw": ["中华人康医药·华东一区", "中华人康医药·华南二区", "仁泽医院", "安和堂药房", "云川医药", "星海医疗", "康宁医院", "远山医药"][i - 1],
        "product": f"HC-{i:03d}",
        "cur_qty": [16800, 14200, 12600, 11800, 10400, 9800, -12000, 11200][i - 1],
        "upstreams": "中华人康医药商业集团",
        "y25_tot": [7000, 12000, 10000, 6000, 20000, 0, 15000, 8000][i - 1],
        "y25_n": [10, 10, 10, 10, 10, 0, 10, 10][i - 1],
        "y25_max": [9000, 15000, 12000, 8000, 24000, 0, 18000, 10000][i - 1],
        "y26_tot": [50000 + i * 4000][0],
        "y26_n": 9,
        "y26_max": 15000 + i * 600,
        "scan_type": "销售出库",
        "scan_tot": 50000 + i * 2000,
        "scan_n": 9,
        "scan_cur": 0,
        "scan_mapped": True,
        "has_type": True,
        "party_id": f"HC-P-{i:03d}",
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
    party_map[term[1]] = f"HC-90-{idx:03d}"
    term[2] = party_map[term[1]]
for row in ranking.get("rows", []):
    row[1] = 0
    row[3] = party_map.get(row[2], "HC-90-000")
# 排名页默认筛选“医院”；把 SKU 的全量聚合复制到该类型，避免演示页出现大量空值
sku_metrics = {}
for row in ranking.get("rows", []):
    try:
        sku_metrics[ranking["skus"][row[0]]] = row[5]
    except Exception:
        pass
for i, sku in enumerate(ranking.get("skus", [])):
    metrics = sku_metrics.get(sku)
    if metrics:
        bucket = ranking["skuAgg"][i]
        ranking["skuAgg"][i] = [metrics] * len(bucket)

meta = {
    "title": "终端客户异常预警日报",
    "run_date": "2026-11-12",
    "cutoff": b["cutoff"].isoformat(),
    "summary": b["summary"],
    "subject": "终端客户异常预警 · 本期批次",
    "report_links": [("终端客户异常预警报告", "/reports/terminal-warning.html")],
    "batch_note": "",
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
    # 数据已全部是合成数据；这里只处理品牌和主题色
    html = html.replace("OGN", "中华人康医药").replace("DEMO", "HC").replace("示例", "中华人康医药")
    import re
    html = re.sub(r"\bognLv\b", "hcLv", html)
    html = re.sub(r"\bognLevel\b", "hcLevel", html)
    html = re.sub(r"\bogn\b", "hcBase", html)

    # 宝红 -> 蓝色主题
    color_map = {
        "#E20177": "#002FA7",
        "#e20177": "#002fa7",
        "#1D4ED8": "#002FA7",
        "#1d4ed8": "#002fa7",
        "#002fa7": "#002fa7",
        "#F8C9E1": "#DCE6FF",
        "#FDE7F2": "#EAF0FF",
        "#FBD9EA": "#DCE6FF",
        "#fff5fa": "#F4F7FF",
        "#fdf0f6": "#F4F7FF",
        "#fbe4f0": "#E3EBFF",
        "#fac9e0": "#DCE6FF",
        "#FCE7F3": "#EAF0FF",
        "#fce7f3": "#dbeafe",
    }
    for old, new in color_map.items():
        html = html.replace(old, new)

    # 原有报告头部偏大，压缩封面高度和字号
    compact_css = """
<style>
.cover { padding: 24px 0 18px !important; margin-bottom: 20px !important; }
.cover .eyebrow { font-size: 10px !important; margin-bottom: 6px !important; }
.cover h1 { font-size: 22px !important; margin-bottom: 6px !important; line-height: 1.3 !important; }
.cover .subtitle { font-size: 12px !important; margin-bottom: 12px !important; }
.cover .meta-grid { gap: 8px !important; }
.cover .meta-item { padding: 7px 10px !important; }
.cover .meta-item .k { font-size: 10px !important; }
.cover .meta-item .v { font-size: 12px !important; }
.cover .cover-note { margin-top: 10px !important; font-size: 11px !important; line-height: 1.6 !important; }
</style>
"""
    html = html.replace("</head>", compact_css + "</head>")
    html = html.replace("终端客户异常预警 · 终端客户异常预警报告", "终端客户异常预警报告")
    html = html.replace("试跑数据报告", "终端客户异常预警报告").replace("试跑数据", "预警数据").replace("试跑确认稿", "数据确认稿").replace("试跑", "预警")
    html = html.replace("本报告为数据确认稿，非正式运行结果。目的是请业务方确认数据质量与预警规则，确认无误后再上线自动邮件推送。", "本报告按定稿口径生成，用于核对数据质量与预警规则。")

    if name == "terminal-email.html":
        # 邮件头部也压缩一档
        html = html.replace("padding:38px 34px 30px", "padding:22px 26px 18px")
        html = html.replace("font-size:28px;font-weight:700;line-height:1.35;",
                            "font-size:20px;font-weight:700;line-height:1.35;")
        html = html.replace("font-size:14px;color:#EAF0FF;margin-top:8px;line-height:1.7;",
                            "font-size:12px;color:#EAF0FF;margin-top:6px;line-height:1.6;")
        html = html.replace('href="/reports/terminal-warning.html"',
                            'href="/reports/terminal-warning.html" target="_top"')

    if name in ("terminal-warning.html", "terminal-ranking.html"):
        html = html.replace("</body>", """
<a href="/terminal-diagnosis" target="_top" style="position:fixed;right:22px;top:22px;z-index:99;background:#fff;color:#002FA7;border:1px solid #002FA7;border-radius:8px;padding:8px 14px;font:600 13px 'Microsoft YaHei',sans-serif;text-decoration:none;box-shadow:0 4px 14px rgba(0,47,167,.16);">AI 异常诊断 →</a>
</body>""")

    if name == "terminal-ranking.html":
        html = html.replace("</body>", """
<script>
window.addEventListener('load', function () {
  var params = new URLSearchParams(location.search);
  var panel = params.get('panel') || 'panel-rank';
  var btn = document.querySelector('[data-panel="' + panel + '"]');
  if (btn) btn.click();
  if (params.get('only') === '1') {
    var bar = document.getElementById('rk-tabbar');
    if (bar) bar.style.display = 'none';
  }
});
</script>
</body>""")

    (OUT / name).write_text(html, encoding="utf-8")
    print(name, len(html))
