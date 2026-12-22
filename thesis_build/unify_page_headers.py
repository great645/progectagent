from pathlib import Path
base = Path(r"D:\AAAA-ProjectAgent\unified-front\src\pages")

# Dashboard
p = base / "Dashboard.tsx"
t = p.read_text(encoding="utf-8")
t = t.replace("import type { TokenStats } from '@/types';",
              "import type { TokenStats } from '@/types';\nimport { PageHeader } from '@/components/enterprise/EnterpriseUI';")
old = '''      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold gradient-text">监控面板</h1>
          <p className="text-gray-500 text-sm mt-1">Token 用量与成本监控</p>
        </div>
        <Button
          icon={<ReloadOutlined />}
          onClick={fetchStats}
          loading={loading}
          className="!border-gray-200"
        >
          刷新
        </Button>
      </div>'''
new = '''      <PageHeader
        title="监控面板"
        subtitle="Token 用量与成本监控"
        extra={<Button icon={<ReloadOutlined />} onClick={fetchStats} loading={loading}>刷新</Button>}
      />'''
if old not in t: raise SystemExit("dashboard header not found")
t = t.replace(old, new)
p.write_text(t, encoding="utf-8")

# Evaluation
p = base / "Evaluation.tsx"
t = p.read_text(encoding="utf-8")
t = t.replace("import type { KnowledgeBase, EvalReport, EvalDataset, ChunkSummary } from '@/types';",
              "import type { KnowledgeBase, EvalReport, EvalDataset, ChunkSummary } from '@/types';\nimport { PageHeader } from '@/components/enterprise/EnterpriseUI';")
old = '''      <div>
        <h1 className="text-2xl font-bold gradient-text">RAG 效果评估</h1>
        <p className="text-gray-500 text-sm mt-1">
          管理评估数据集、运行评估流水线、对比不同版本的检索和生成质量
        </p>
      </div>'''
new = '''      <PageHeader
        title="RAG 效果评估"
        subtitle="管理评估数据集、运行评估流水线、对比不同版本的检索和生成质量"
      />'''
if old not in t: raise SystemExit("eval header not found")
t = t.replace(old, new)
p.write_text(t, encoding="utf-8")

# KnowledgeBase
p = base / "KnowledgeBase.tsx"
t = p.read_text(encoding="utf-8")
t = t.replace("import type { KnowledgeBase, KnowledgeBaseCreateRequest } from '@/types';",
              "import type { KnowledgeBase, KnowledgeBaseCreateRequest } from '@/types';\nimport { PageHeader } from '@/components/enterprise/EnterpriseUI';")
old = '''      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold gradient-text">知识库管理</h1>
          <p className="text-gray-500 text-sm mt-1">创建和管理您的企业知识库</p>
        </div>
        <Button
          type="primary"
          icon={<PlusOutlined />}
          onClick={() => setCreateModalOpen(true)}
          className="!bg-gradient-to-r !from-primary-600 !to-primary-500 !border-none h-10 px-6"
        >
          新建知识库
        </Button>
      </div>'''
new = '''      <PageHeader
        title="知识库管理"
        subtitle="创建和管理您的企业知识库"
        extra={<Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateModalOpen(true)}>新建知识库</Button>}
      />'''
if old not in t: raise SystemExit("kb header not found")
t = t.replace(old, new)
p.write_text(t, encoding="utf-8")

# KbDocuments
p = base / "KbDocuments.tsx"
t = p.read_text(encoding="utf-8")
t = t.replace("import type { KbDocument } from '@/types';",
              "import type { KbDocument } from '@/types';\nimport { PageHeader } from '@/components/enterprise/EnterpriseUI';")
old = '''      <div className="flex items-center justify-between">
        <div className="flex items-center gap-4">
          <Button
            icon={<ArrowLeftOutlined />}
            onClick={() => navigate('/kb')}
            className="!border-gray-200"
          >
            返回
          </Button>
          <div>
            <h1 className="text-2xl font-bold gradient-text">文档管理</h1>
            <p className="text-gray-500 text-sm mt-0.5">知识库 #{kbId}</p>
          </div>
        </div>

        <Upload {...uploadProps}>
          <Button
            type="primary"
            icon={<UploadOutlined />}
            loading={uploading}
            className="!bg-gradient-to-r !from-primary-600 !to-primary-500 !border-none h-10 px-6"
          >
            上传文档
          </Button>
        </Upload>
      </div>'''
new = '''      <PageHeader
        title="文档管理"
        subtitle={`知识库 #${kbId}`}
        extra={
          <div className="flex items-center gap-2">
            <Button icon={<ArrowLeftOutlined />} onClick={() => navigate('/kb')}>返回</Button>
            <Upload {...uploadProps}>
              <Button type="primary" icon={<UploadOutlined />} loading={uploading}>上传文档</Button>
            </Upload>
          </div>
        }
      />'''
if old not in t: raise SystemExit("kbdoc header not found")
t = t.replace(old, new)
p.write_text(t, encoding="utf-8")
print("patched pages")
