from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

W, H = 2000, 1120
img = Image.new("RGB", (W, H), "#f7f9fc")
draw = ImageDraw.Draw(img)

font_path = r"C:\Windows\Fonts\msyh.ttc"
title_font = ImageFont.truetype(font_path, 38)
sub_font = ImageFont.truetype(font_path, 22)
box_title = ImageFont.truetype(font_path, 24)
box_text = ImageFont.truetype(font_path, 18)
small = ImageFont.truetype(font_path, 17)
arrow_font = ImageFont.truetype(font_path, 17)

def rounded_box(x1, y1, x2, y2, fill, outline, radius=18, width=2):
    draw.rounded_rectangle((x1, y1, x2, y2), radius=radius, fill=fill, outline=outline, width=width)

def center_text(x, y, lines, font, fill="#1f2937"):
    if isinstance(lines, str):
        lines = [lines]
    heights = [draw.textbbox((0, 0), line, font=font)[3] for line in lines]
    total = sum(heights) + (len(lines) - 1) * 8
    cur = y - total // 2
    for line, h in zip(lines, heights):
        bb = draw.textbbox((0, 0), line, font=font)
        w = bb[2] - bb[0]
        draw.text((x - w // 2, cur), line, font=font, fill=fill)
        cur += h + 8

def arrow(x1, y1, x2, y2, color="#64748b", width=3):
    draw.line((x1, y1, x2, y2), fill=color, width=width)
    import math
    angle = math.atan2(y2 - y1, x2 - x1)
    length = 14
    for a in (angle + math.pi / 6, angle - math.pi / 6):
        draw.line((x2, y2, x2 - length * math.cos(a), y2 - length * math.sin(a)), fill=color, width=width)

# Title
center_text(W // 2, 45, "基于大模型的企业销售数据分析平台｜总体架构", title_font)
center_text(W // 2, 90, "统一入口 · 自动路由 · Agent 工具调用 · RAG 文档问答", sub_font, "#64748b")

# Browser
rounded_box(700, 130, 1300, 215, "#e0e7ff", "#6366f1")
center_text(1000, 155, "浏览器（React 18 + Vite + Ant Design + ECharts）", box_title, "#312e81")
center_text(1000, 190, "登录 / 统一对话 / 会话 / 知识库管理 / 图表", box_text, "#3730a3")

# API
rounded_box(660, 270, 1340, 370, "#dbeafe", "#2563eb")
center_text(1000, 295, "Spring Boot 3.5 API 层", box_title, "#1e3a8a")
center_text(1000, 330, "Sa-Token 鉴权 · SSE 流式输出 · 统一异常处理", box_text, "#1d4ed8")
center_text(1000, 355, "Spring AI ChatClient · ToolCallback · ChatMemory", box_text, "#1d4ed8")

# Modules
module_y1, module_y2 = 430, 610
modules = [
    ("统一编排", ["UnifiedChatController", "DOC/DATA 自动路由", "会话与 SSE 事件"], "#fef3c7", "#d97706", 80),
    ("销售 Agent", ["SalesAgentService", "SalesInsightTool", "KnowledgeSearchTool"], "#dcfce7", "#16a34a", 470),
    ("RAG 管道", ["解析 → 分块 → Embedding", "向量 + 全文 + RRF", "Rerank → 裁剪 → 生成"], "#fce7f3", "#db2777", 860),
    ("业务服务", ["会话 / 知识库 / 权限", "SalesQueryService", "Flyway / Repository"], "#e0f2fe", "#0284c7", 1250),
]
for title, lines, fill, outline, x in modules:
    rounded_box(x, module_y1, x + 330, module_y2, fill, outline)
    center_text(x + 165, module_y1 + 45, title, box_title)
    center_text(x + 165, module_y1 + 100, lines, small)

# Data stores
store_y1, store_y2 = 700, 825
stores = [
    ("PostgreSQL 16 + pgvector", ["业务数据 / 向量 / 全文索引", "HNSW · GIN · Flyway"], "#f1f5f9", "#475569", 120),
    ("Redis", ["Embedding 缓存", "登录会话 / 查询缓存"], "#fef2f2", "#dc2626", 650),
    ("MinIO", ["原始文档对象", "bucket: rag-documents"], "#f0fdf4", "#15803d", 1180),
]
for title, lines, fill, outline, x in stores:
    rounded_box(x, store_y1, x + 380, store_y2, fill, outline)
    center_text(x + 190, store_y1 + 35, title, box_title)
    center_text(x + 190, store_y1 + 85, lines, small)

# External models
rounded_box(1630, 270, 1960, 370, "#ede9fe", "#7c3aed")
center_text(1795, 295, "OpenCode Go", box_title, "#4c1d95")
center_text(1795, 335, ["deepseek-v4.1-flash", "OpenAI 兼容 / x-opencode-session"], small, "#5b21b6")

rounded_box(1630, 430, 1960, 530, "#cffafe", "#0891b2")
center_text(1795, 455, "DashScope Qwen", box_title, "#164e63")
center_text(1795, 495, ["qwen3.7-text-embedding-flash", "qwen3.7-text-rerank"], small, "#155e75")

# Arrows browser -> API
arrow(1000, 215, 1000, 268)
# API -> modules
for x in (245, 635, 1025, 1415):
    arrow(1000, 370, x, 428)
# Modules -> stores
for x in (310, 840, 1370):
    arrow(x, 610, x, 698)
# API -> external
arrow(1340, 320, 1628, 320)
arrow(1340, 345, 1628, 480)
# Store links
draw.line((500, 762, 650, 762), fill="#94a3b8", width=2)
draw.line((1030, 762, 1180, 762), fill="#94a3b8", width=2)

# Legend
center_text(600, 930, "数据流：浏览器 → API → 编排/Agent/RAG → PostgreSQL / Redis / MinIO → 模型", arrow_font, "#475569")
center_text(600, 965, "控制流：权限在服务层过滤；图表以结构化 chart 事件下发；文档以 sources 事件引用", arrow_font, "#475569")

# Footer
center_text(W // 2, 1040, "模块化单体 · 前后端分离 · Spring AI Tool Calling · Hybrid RAG · pgvector", small, "#94a3b8")

out = Path(r"D:\AAAA-ProjectAgent\docs\demo\architecture.png")
out.parent.mkdir(parents=True, exist_ok=True)
img.save(out)
print(out)
