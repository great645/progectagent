from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

FONT = r"C:\Windows\Fonts\msyh.ttc"
OUT = Path(r"D:\AAAA-ProjectAgent\docs\demo")
OUT.mkdir(parents=True, exist_ok=True)

def font(size):
    return ImageFont.truetype(FONT, size)

def box(draw, x, y, w, h, title, lines, fill, outline, title_size=24, text_size=18):
    draw.rounded_rectangle((x, y, x + w, y + h), radius=14, fill=fill, outline=outline, width=2)
    title_font = font(title_size)
    text_font = font(text_size)
    tb = draw.textbbox((0, 0), title, font=title_font)
    draw.text((x + (w - (tb[2] - tb[0])) / 2, y + 12), title, font=title_font, fill="#1f2937")
    cy = y + 46
    for line in lines:
        lb = draw.textbbox((0, 0), line, font=text_font)
        draw.text((x + (w - (lb[2] - lb[0])) / 2, cy), line, font=text_font, fill="#334155")
        cy += 23

def arrow(draw, x1, y1, x2, y2, color="#64748b", width=3):
    draw.line((x1, y1, x2, y2), fill=color, width=width)
    import math
    angle = math.atan2(y2 - y1, x2 - x1)
    for a in (angle + math.pi / 6, angle - math.pi / 6):
        draw.line((x2, y2, x2 - 12 * math.cos(a), y2 - 12 * math.sin(a)), fill=color, width=width)

# ---------------- RAG pipeline ----------------
W, H = 1800, 900
img = Image.new("RGB", (W, H), "#f8fafc")
d = ImageDraw.Draw(img)
d.text((60, 35), "RAG 文档问答：从上传到召回、精排、生成", font=font(34), fill="#0f172a")
d.text((60, 82), "离线索引（写入）+ 在线检索（召回/精排）", font=font(20), fill="#64748b")

# indexing row
d.text((60, 135), "① 离线索引", font=font(22), fill="#1d4ed8")
y = 175
bw, bh, gap = 255, 120, 28
items1 = [
    ("文件上传", ["PDF / DOCX / TXT / MD", "kb_document → PENDING"], "#dbeafe", "#2563eb"),
    ("MinIO 原文件", ["bucket: rag-documents", "对象路径 kb/{kbId}/..."], "#e0f2fe", "#0284c7"),
    ("解析", ["PDFBox / POI / flexmark", "保留段落、表格、标题"], "#ede9fe", "#7c3aed"),
    ("分块", ["512 tokens", "overlap 64"], "#fef3c7", "#d97706"),
    ("Qwen Embedding", ["qwen3.7-text-embedding-", "flash · 1024 维", "batch=10"], "#dcfce7", "#16a34a"),
    ("写入索引", ["pgvector HNSW", "tsvector + GIN"], "#fce7f3", "#db2777"),
]
for i, (t, lines, fill, outline) in enumerate(items1):
    x = 60 + i * (bw + gap)
    box(d, x, y, bw, bh, t, lines, fill, outline)
    if i < len(items1) - 1:
        arrow(d, x + bw, y + bh / 2, x + bw + gap, y + bh / 2)

# query row
d.text((60, 380), "② 在线检索", font=font(22), fill="#047857")
y2 = 420
items2 = [
    ("用户问题", ["自然语言问题", "可带知识库范围"], "#dbeafe", "#2563eb"),
    ("Query Embedding", ["Qwen3.7 同一模型", "Redis 缓存"], "#dcfce7", "#16a34a"),
    ("双路召回", ["向量 Top20", "全文 Top20"], "#fef3c7", "#d97706"),
    ("RRF 融合", ["1/(60+rank)", "多知识库交错"], "#ede9fe", "#7c3aed"),
    ("Qwen Rerank", ["qwen3.7-text-rerank", "精排 Top5"], "#fce7f3", "#db2777"),
    ("生成与引用", ["上下文裁剪", "答案 + sources"], "#e0f2fe", "#0284c7"),
]
for i, (t, lines, fill, outline) in enumerate(items2):
    x = 60 + i * (bw + gap)
    box(d, x, y2, bw, bh, t, lines, fill, outline)
    if i < len(items2) - 1:
        arrow(d, x + bw, y2 + bh / 2, x + bw + gap, y2 + bh / 2)

# link index to query
arrow(d, 60 + 4 * (bw + gap) + bw / 2, y + bh, 60 + 2 * (bw + gap) + bw / 2, y2, color="#94a3b8", width=2)
d.text((70, 610), "向量库 / 全文索引同时服务在线召回", font=font(18), fill="#64748b")

# notes
d.rounded_rectangle((60, 670, 1740, 820), radius=14, fill="#f1f5f9", outline="#cbd5e1", width=2)
notes = [
    "检索目标：先扩大召回覆盖，再通过重排提高 Top5 精度；不是把整篇文档直接塞给模型。",
    "向量召回解决语义相近（换一种说法也能找到）；全文召回解决专有名词/型号/精确词；RRF 融合两路排名。",
    "多知识库不能直接 flatMap 后做 RRF，本项目按“每库第1名、每库第2名……”交错，避免第一个库霸榜。",
]
yy = 690
for n in notes:
    d.text((85, yy), "• " + n, font=font(19), fill="#334155")
    yy += 36

img.save(OUT / "rag-pipeline.png")

# ---------------- Agent loop ----------------
W, H = 1800, 920
img = Image.new("RGB", (W, H), "#f8fafc")
d = ImageDraw.Draw(img)
d.text((60, 35), "Agent 执行链：工具调用不是“模型直接算数”", font=font(34), fill="#0f172a")
d.text((60, 82), "可观测的决策/执行链；不是模型内部隐式思维链", font=font(20), fill="#64748b")

# top flow
y = 150
boxes = [
    ("用户问题", ["自然语言", "六项指标/区域/时间"], "#dbeafe", "#2563eb", 60, 260),
    ("自动路由", ["DOC / DATA", "按意图 + 角色"], "#fef3c7", "#d97706", 360, 260),
    ("System Prompt + Tools", ["六项指标工具", "RAG 工具 / 图表工具"], "#ede9fe", "#7c3aed", 660, 330),
    ("模型选择工具", ["工具名 + 参数", "可多次调用"], "#fce7f3", "#db2777", 1030, 300),
]
for t, lines, fill, outline, x, w in boxes:
    box(d, x, y, w, 120, t, lines, fill, outline)
    if x + w < 1650:
        arrow(d, x + w, y + 60, x + w + 30, y + 60)

# callback row
y2 = 380
b1 = (60, y2, 520, 130, "ToolCallback 包装", ["恢复销售身份 principal", "注入 chartCollector / kbIds", "JSON 解码 / 权限 fail-closed"], "#dbeafe", "#2563eb")
b2 = (620, y2, 540, 130, "后端受控执行", ["SalesQueryService 权限过滤", "SQL 聚合 / 向量+全文检索", "返回可核验结果"], "#dcfce7", "#16a34a")
b3 = (1200, y2, 520, 130, "Observation", ["工具结果回到模型", "模型继续决策", "需要时再调工具"], "#fef3c7", "#d97706")
for x, yy, w, h, t, lines, fill, outline in (b1, b2, b3):
    box(d, x, yy, w, h, t, lines, fill, outline)
arrow(d, 1180, 210, 580, y2, color="#94a3b8", width=2)
arrow(d, 580, y2 + 65, 620, y2 + 65)
arrow(d, 1160, y2 + 65, 1200, y2 + 65)

# answer row
y3 = 600
b4 = (60, y3, 520, 130, "模型组织答案", ["基于工具结果", "不编造数字", "区分外部事件/经营异常"], "#e0f2fe", "#0284c7")
b5 = (620, y3, 540, 130, "结构化输出", ["token 文本", "sources 来源", "chart 图表事件"], "#ede9fe", "#7c3aed")
b6 = (1200, y3, 520, 130, "SSE 返回前端", ["meta → token... → done", "前端渲染/持久化"], "#fce7f3", "#db2777")
for x, yy, w, h, t, lines, fill, outline in (b4, b5, b6):
    box(d, x, yy, w, h, t, lines, fill, outline)
arrow(d, 1460, y2 + 130, 1460, y3)
arrow(d, 580, y3 + 65, 620, y3 + 65)
arrow(d, 1160, y3 + 65, 1200, y3 + 65)

# loop arrow
d.line((1460, y2, 1460, 305, 1180, 305, 1180, 272), fill="#dc2626", width=3)
arrow(d, 1180, 272, 1176, 272, color="#dc2626", width=3)
d.text((1480, 300), "工具结果回填\n继续决策", font=font(17), fill="#dc2626")

# note
d.rounded_rectangle((60, 785, 1740, 860), radius=12, fill="#f1f5f9", outline="#cbd5e1", width=2)
d.text((85, 800), "关键边界：模型只负责理解与选择工具；权限、SQL、指标口径、召回/重排都在后端完成。", font=font(20), fill="#334155")
d.text((85, 830), "图中是系统可观测的执行链；模型内部隐式思维链不可见，也不应伪造。", font=font(18), fill="#64748b")

img.save(OUT / "agent-loop.png")
print("ok")
