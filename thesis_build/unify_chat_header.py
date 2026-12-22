from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\unified-front\src\pages\UnifiedChatPage.tsx")
t = p.read_text(encoding="utf-8")
t = t.replace(
    "import type { KnowledgeBase } from '@/types';",
    "import type { KnowledgeBase } from '@/types';\nimport { PageHeader } from '@/components/enterprise/EnterpriseUI';",
)
old_root = '  return (\n    <div className="flex h-[calc(100vh-64px)] bg-gray-50">'
new_root = '''  return (
    <>
      <PageHeader
        title="智能经营助手"
        subtitle="文档问答 + 经营数据问答，按角色自动路由并保留来源"
      />
      <div className="flex h-[calc(100vh-278px)] min-h-[560px] bg-gray-50">'''
if old_root not in t:
    raise SystemExit("chat root not found")
t = t.replace(old_root, new_root, 1)
tail = "    </div>\n  );\n}\n"
if not t.endswith(tail):
    raise SystemExit("chat tail not found")
t = t[: -len(tail)] + "      </div>\n    </>\n  );\n}\n"
p.write_text(t, encoding="utf-8")
print("patched chat")
