# LLM Wiki — 项目知识库

本目录是面向大语言模型（LLM）与开发者的人读/机读知识库，用最少的篇幅完整描述 `AAAA-ProjectAgent` 仓库的架构、模块、数据、接口、运行方式与约定。修改代码前，建议先读本文件与对应专题文档。

## 1. 项目定位

一个前后端分离的**一体化企业智能助手平台**，由两个独立后端服务和一个统一前端组成：

| 子系统 | 目录 | 端口 | 核心能力 |
| --- | --- | --- | --- |
| RAG 知识库 `rag-kb` | `rag-KnowldegeDatabase/rag-kb` | 8080（默认） | 多知识库管理、文档入库、混合检索、RAG 问答、引用溯源、效果评估、Token 监控 |
| 销售分析智能体 `sales-agent` | `salesAgent/sales-agent` | 8087 | 自然语言问数、工具调用、销售汇总/排名/趋势/图表/异常检测、角色数据隔离 |
| 统一前端 `unified-front` | `unified-front` | 3000（Vite dev） | 双系统统一登录与导航、SSE 流式对话、知识库/文档/评估/监控/销售助手页面 |

前端通过 Vite 代理分流：`/api` → `localhost:8080`，`/auth`、`/agent` → `localhost:8087`。

## 2. 技术栈速览

- 后端：Java 21、Spring Boot 3.5.11、Maven
- AI：`rag-kb` 用 Spring AI 1.1.2（ChatClient / OpenAI 兼容协议）；`sales-agent` 用 LangChain4j 1.12.1（AiServices + `@Tool`）
- 模型服务：阿里云 DashScope OpenAI 兼容接口，对话 `qwen3.7-max`，向量 `text-embedding-v4`（1024 维），精排 `gte-rerank-v2`
- 数据：PostgreSQL 16+（`ragkb` 库，pgvector + HNSW + GIN 全文索引）；MySQL 8（`sales_agent` 库）；Redis（缓存/会话/Token 统计）；MinIO（原始文档对象存储）
- 前端：React 18、TypeScript 5.7、Vite 6、Ant Design 5、Zustand 5、React Router 7、ECharts 6、react-markdown
- 鉴权：Sa-Token 1.39（RAG 用 `Authorization: Bearer`；销售用 `sa-token` 请求头）+ BCrypt
- 文档解析：PDFBox 3、Apache POI 5（docx）、Flexmark（Markdown）
- 测试：JUnit 5 + Mockito（两个后端，共 41 个测试类）、Vitest + jsdom（前端）
- 监控：Spring Boot Actuator + Micrometer + Prometheus

## 3. 快速启动

前置：JDK 21、Maven、Node.js 18+、PostgreSQL（含 vector 扩展）、MySQL 8、Redis、MinIO，以及环境变量 `QIANWEN_API_KEY`。

```powershell
# 1) RAG 后端
# 先创建数据库 ragkb，并执行 rag-kb/src/main/resources/schema.sql
cd d:\AAAA-ProjectAgent\rag-KnowldegeDatabase\rag-kb
mvn spring-boot:run

# 2) 销售智能体后端
# schema.sql / data.sql 会自动初始化（spring.sql.init.mode=always）
cd d:\AAAA-ProjectAgent\salesAgent\sales-agent
mvn spring-boot:run

# 3) 前端
cd d:\AAAA-ProjectAgent\unified-front
npm install
npm run dev      # http://localhost:3000
```

常用演示账号：

- RAG：`hr001 / demo123`（HR，MEMBER）、`tech001 / demo123`（TECH，MEMBER）、`admin / demo123`（ALL，ADMIN）
- 销售：`data.sql` 预置销售员由 `DemoAccountInitializer` 自动补 `username`（取自邮箱 @ 前缀），统一密码 `demo123`；也可使用注册账号。

## 4. 仓库地图

```
AAAA-ProjectAgent/
├─ rag-KnowldegeDatabase/rag-kb/          # RAG 知识库后端
│  ├─ src/main/java/com/jiangwei/ragkb/
│  │  ├─ controller/      # auth/chat/kb/eval/feedback/stats/rag/document-update
│  │  ├─ service/         # 索引、检索、生成、评估、权限、缓存、存储
│  │  ├─ service/loader/  # PDF/DOCX/MD/TXT 解析器
│  │  ├─ service/splitter/# 结构感知 / 滑动窗口分块
│  │  ├─ entity/ repository/ dto/ security/ config/
│  │  └─ RagKbApplication.java
│  └─ src/main/resources/ # application.yml, schema.sql, data.sql, test-docs/
├─ salesAgent/sales-agent/                # 销售数据分析智能体后端
│  ├─ src/main/java/com/jiangwei/salesAgent/
│  │  ├─ agent/           # SalesAgent 接口 + AiServices 装配
│  │  ├─ tool/            # 5 个 LangChain4j 工具
│  │  ├─ controller/      # auth/agent/quick-questions/tool-test
│  │  ├─ service/         # 查询、缓存
│  │  ├─ memory/          # MySQL 会话记忆
│  │  ├─ security/ config/ entity/ repository/ dto/
│  └─ src/main/resources/ # application.yml, db/schema.sql, db/data.sql
├─ unified-front/                         # React 统一前端
│  ├─ src/pages/          # Login/Chat/KnowledgeBase/KbDocuments/Evaluation/Dashboard/SalesChat
│  ├─ src/api/            # request.ts, salesApi.ts, index.ts
│  ├─ src/store/          # useAuthStore, useChatStore, useSalesChatStore
│  ├─ src/layout/         # MainLayout（侧边栏 + 顶栏 + 双系统登录态）
│  └─ dist/               # 已构建产物
└─ llm-wiki/              # 本知识库
```

## 5. 文档索引

| 文档 | 内容 |
| --- | --- |
| [01-architecture.md](01-architecture.md) | 总体架构、请求链路、双 Token 鉴权、权限模型、流式输出 |
| [02-rag-kb.md](02-rag-kb.md) | RAG 子系统：入库管道、检索生成管道、评估、缓存与降级、遗留代码 |
| [03-sales-agent.md](03-sales-agent.md) | 销售智能体：Agent 装配、工具清单、角色隔离、记忆、快捷问题 |
| [04-frontend.md](04-frontend.md) | 前端路由、守卫、状态管理、页面与 API 客户端 |
| [05-data-model.md](05-data-model.md) | PostgreSQL / MySQL 表结构与索引 |
| [06-api.md](06-api.md) | 两套后端的 HTTP / SSE 接口目录 |
| [07-dev-guide.md](07-dev-guide.md) | 构建、运行、测试、配置项、约定与常见坑 |
| [08-glossary.md](08-glossary.md) | RAG / Agent / 业务术语表 |

## 6. 给 LLM 的工作约定（重要）

1. **不要跨系统混用鉴权**：RAG 接口在 `/api/v1/**` 下走 Bearer；销售接口是 `/auth/**`、`/agent/**` 且走 `sa-token` 头。
2. **两个后端不共享数据库**：RAG 用 PostgreSQL，销售用 MySQL，不要写跨库 JOIN 或假设同一事务。
3. **流式协议不同**：RAG 用 `SseEmitter`（事件 `status` / `token` / `done` / `error`）；销售用 WebFlux `Flux<ServerSentEvent>`（`token` / `done` / `error`）。
4. **权限在服务层兜底**：`sales-agent` 的工具层通过 `UserContext` + `SalesQueryService` 强制角色过滤，新增查询必须复用同一套过滤逻辑；RAG 在 `PermissionService`、`HybridRetrieverService` 双处校验 kbId。
5. **修改 AI 流程先看配置**：分块、召回、精排、上下文预算均由 `application.yml` 的 `rag.*` / `reranker.*` 控制，避免把魔法数写死。
6. **密码/密钥不写进代码或文档**：数据库口令、`QIANWEN_API_KEY` 只通过环境变量/本地配置提供。
