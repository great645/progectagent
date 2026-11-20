# 07 · 开发与运行指南

## 1. 环境要求

| 组件 | 版本/说明 |
| --- | --- |
| JDK | 21（两个后端 `java.version=21`） |
| Maven | 3.9+ |
| Node.js | 18+（Vite 6 要求） |
| PostgreSQL | 14+，安装 `pgvector` 扩展 |
| MySQL | 8.0+ |
| Redis | 5+ |
| MinIO | 任意近期版本，bucket `rag-documents` |
| 模型服务 | 阿里云 DashScope API Key（`QIANWEN_API_KEY`） |

## 2. 环境变量与外部服务

```powershell
$env:QIANWEN_API_KEY = "sk-..."   # 两个后端共用
```

- PostgreSQL：创建 `ragkb` 库，执行 `rag-kb/src/main/resources/schema.sql`（含 `CREATE EXTENSION vector`、HNSW/GIN 索引、触发器）。若库已存在，JPA `ddl-auto=update` 只补表，不会创建扩展与索引，需手动执行脚本。
- MySQL：创建 `sales_agent` 库；建表与演示数据由 `schema.sql` / `data.sql` 自动执行。
- Redis：RAG 用 db 1，销售用 db 0。
- MinIO：启动后创建 `rag-documents` bucket（或改配置）。
- 数据库账号口令目前在 yml 中为本地开发值，按需修改，**不要提交生产口令**。

## 3. 启动命令

```powershell
# RAG
cd d:\AAAA-ProjectAgent\rag-KnowldegeDatabase\rag-kb
mvn spring-boot:run                 # http://localhost:8080

# 销售
cd d:\AAAA-ProjectAgent\salesAgent\sales-agent
mvn spring-boot:run                 # http://localhost:8087

# 前端
cd d:\AAAA-ProjectAgent\unified-front
npm install
npm run dev                         # http://localhost:3000
```

打包：

```powershell
mvn -q clean package -DskipTests     # 各后端 target/*.jar
npm run build                        # 前端 dist/
```

## 4. 测试

```powershell
cd d:\AAAA-ProjectAgent\rag-KnowldegeDatabase\rag-kb
mvn test

cd d:\AAAA-ProjectAgent\salesAgent\sales-agent
mvn test

cd d:\AAAA-ProjectAgent\unified-front
npm test
```

现状：RAG 20 个测试类、销售 21 个测试类、前端 1 个 Vitest 文件。多为 Mockito 单元测试；`SalesAgentSmokeTest` 等 Spring 上下文测试可能需要可用的数据库/模型配置，失败时先检查外部依赖。

## 5. 关键配置速查

### RAG `application.yml`
| 配置 | 当前值 | 作用 |
| --- | --- | --- |
| `spring.datasource.url` | `jdbc:postgresql://localhost:5432/ragkb` | 数据库 |
| `spring.ai.openai.base-url` | `https://dashscope.aliyuncs.com/compatible-mode` | 模型网关（不要加 `/v1`） |
| `spring.ai.openai.chat.options.model` | `qwen3.7-max` | 对话模型 |
| `spring.ai.openai.embedding.options.model` | `text-embedding-v4` | 向量模型（1024 维） |
| `rag.chunk.size / overlap` | 512 / 64 | 分块 |
| `rag.retrieval.vector-top-k / fulltext-top-k` | 20 / 20 | 两路召回 |
| `rag.retrieval.return-top-n` | 5 | 最终上下文条数 |
| `rag.retrieval.min-score` | 0.5 | 置信度阈值 |
| `rag.context.max-tokens` | 3000 | 上下文预算 |
| `reranker.endpoint / model / timeout-ms / top-n` | DashScope / gte-rerank-v2 / 800 / 5 | 精排 |
| `minio.*` | localhost:9000 / rag-documents | 对象存储 |
| `sa-token.token-name` | `Authorization` + `Bearer` | 鉴权头 |
| `spring.servlet.multipart.max-file-size` | 50MB | 上传限制 |

### 销售 `application.yml`
| 配置 | 当前值 | 作用 |
| --- | --- | --- |
| `server.port` | 8087 | 端口 |
| `spring.datasource.url` | `jdbc:mysql://localhost:3306/sales_agent` | MySQL |
| `spring.sql.init.mode` | `always` | 自动建表/种子数据 |
| `langchain4j.open-ai.chat-model.model-name` | `qwen3.7-max` | 对话模型 |
| `langchain4j...temperature` | 0.1 | 降低随机性 |
| `sa-token.token-name` | `sa-token` | 必须与前端一致 |
| `app.auth.enabled` | `true` | 关闭时仅跳过登录校验（仍注入用户上下文） |
| `sales-agent.tool.anomaly-threshold-days` | 5 | 零销售阈值 |
| `sales-agent.tool.trend-drop-threshold` | 0.3 | 业绩骤降阈值 |

## 6. 代码约定

### 后端
- 分层：`controller → service → repository`；Controller 只做参数校验与权限入口，业务在 Service。
- DTO 用 Lombok `@Data/@Builder`；实体用 `@Getter/@Setter`，不直接暴露给前端时转 VO/DTO。
- 统一响应：RAG 用 `ApiResponse.ok/error`；销售返回领域对象并靠 HTTP 状态码表达错误。
- 异常：RAG `GlobalExceptionHandler` 统一包装；销售同样有 `GlobalExceptionHandler`。
- 日志：`Slf4j`，关键链路打印耗时、召回数、Token；日志格式含 `%X{traceId}`。
- 事务边界：文件上传/记录更新在事务内，异步索引在事务提交后触发（`DocumentUpdateService` 是典型）。
- 新增工具：在 `tool/` 加 `@Component` + `@Tool` 方法，并在 `SalesAgentConfig.tools(...)` 注册；必须复用 `SalesQueryService` 以继承角色过滤。

### 前端
- 组件函数式 + Hooks；页面放 `pages/`，可复用组件放 `components/`。
- 全局状态只放跨页面数据（登录态、会话）；局部状态用 `useState`。
- API 调用集中在 `api/`，组件不直接 `axios`；新增接口同步补 `types/`。
- 样式优先 Tailwind 原子类，复杂样式写 `index.css`；主色 indigo，销售模块青色。
- TypeScript 严格模式，构建前 `tsc -b` 会做类型检查。

## 7. 常见坑

1. **EventSource 无法带鉴权头**：项目统一改用 `fetch` + `ReadableStream`，不要改回 `new EventSource`。
2. **Sa-Token 头名不一致**：RAG 是 `Authorization: Bearer`，销售是 `sa-token`；配置与前端必须成对修改。
3. **两个 401 拦截器**：修改登录/退出流程要同时改 `request.ts` 与 `salesApi.ts`，否则会出现“清了一半”的状态。
4. **索引看不到结果**：确认 `kb_index_task` 状态、`kb_document.error_msg`；Embedding 需要有效 `QIANWEN_API_KEY` 与网络。
5. **pgvector 维度**：`embedding VECTOR(1024)` 与 `text-embedding-v4` 维度必须一致，换模型需改表并重建索引。
6. **中文全文检索弱**：`to_tsvector('simple', ...)` 不切词，精确词匹配有限；主要依赖向量召回。
7. **Reranker 降级**：800ms 超时会回退 RRF，此时相关性分数很小，置信度过滤会只保留 1 条。
8. **同步/流式双管道**：改检索或 Prompt 逻辑时，`FullRagPipeline` 与 `StreamingRagService` 要同步改。
9. **`data.sql` 幂等**：销售使用 `INSERT IGNORE` + 动态日期；改种子数据时不要改成 `TRUNCATE`，否则会破坏已有演示数据。
10. **前端 dist 是旧产物**：改完源码要重新 `npm run build`，不要直接部署 `dist/`。
11. **注册角色不可信**：销售端申请 MANAGER/DIRECTOR 会被降级，测试高级角色请用预置账号（如李明/SALES_MANAGER、总监账号）。
12. **H2/内存库不可用**：当前未引入 H2，测试需 Mock 或连接真实库。

## 8. 改动后的验证清单

- 后端：`mvn test` 通过；启动无 Bean 冲突；Swagger 未引入，用 curl/前端验证关键接口。
- RAG：上传一个小 txt → 轮询 status 到 DONE → 问答能看到来源；`/api/v1/eval/{kbId}/run` 能产出报告。
- 销售：用不同角色账号问同一问题，确认数据范围不同；图表问题能返回 `CHART_JSON` 并渲染。
- 前端：`npm run build` 通过；刷新页面登录态不丢；401 能正确跳转；流式可中断。
- 安全：越权 kbId 被拒绝；销售跨区查询被过滤；注册限流生效。
