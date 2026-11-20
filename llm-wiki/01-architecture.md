# 01 · 总体架构

## 1. 系统上下文

```
                    ┌──────────────────────────────┐
                    │      unified-front :3000     │
                    │ React + TS + AntD + ECharts  │
                    └───────┬──────────────┬───────┘
             /api/** Bearer  │              │  /auth/**, /agent/**  sa-token
                            ▼              ▼
              ┌─────────────────────┐  ┌──────────────────────────┐
              │   rag-kb :8080      │  │   sales-agent :8087      │
              │ Spring Boot+SpringAI│  │ Spring Boot+LangChain4j  │
              └──┬────┬────┬────┬────┘  └──┬──────┬──────┬─────────┘
                 │    │    │    │          │      │      │
         PostgreSQL  Redis MinIO DashScope  MySQL Redis  DashScope
         (+pgvector)                        (对话记忆/缓存)
```

- **两个后端完全独立**：独立进程、独立端口、独立数据库、独立鉴权体系，仅在前端聚合。不要假设它们之间存在 RPC 调用（当前代码中也没有）。
- **模型访问统一走 DashScope 的 OpenAI 兼容接口**，通过 `base-url` 指向阿里云，未使用本地模型。

## 2. 请求链路

### 2.1 RAG 子系统

```
浏览器 ──axios(Bearer)──► KbAuthInterceptor ──► Controller
                                                   │
                          ┌────────────────────────┴───────────────────────┐
                          ▼                                                ▼
                  同步/流式问答                                     知识库/文档/评估
             StreamingRagService / FullRagPipeline            KnowledgeBaseService / IndexService
                          │                                                │
              EnhancedRetriever → Reranker →                MinIO + 异步索引线程池
              ConfidenceFilter → ContextTrimmer             解析→分块→Embedding→pgvector
                          │
                    ChatClient(qwen) → SSE token
```

关键点：
- 聊天入口 `ChatController` 捕获当前线程的 `UserContext`，再提交到专用 SSE 线程池（`sse-rag-*`），避免 ThreadLocal 丢失；结束后清理。
- 同步接口 `POST /api/v1/chat` 与流式接口 `GET /api/v1/chat/stream` 共用同一检索管道，仅生成方式不同。

### 2.2 销售智能体

```
浏览器 ──fetch(sa-token)──► SaInterceptor → UserContextInterceptor → Controller
                                                                     │
                                              SalesAgent (LangChain4j AiServices)
                                                                     │
                                     LLM 决定调用 @Tool ──► Tool → SalesQueryService
                                                                     │
                                                        角色过滤后的 SQL 查询（MySQL）
                                                                     │
                                                   SSE token 流 / 同步 JSON 返回
```

- `WebMvcConfig` 注册两个拦截器：Sa-Token 登录校验 + `UserContext` 注入/清理。
- `SalesQueryService` 是唯一的数据访问出口，所有工具都必须经过它，从而保证 SALES_REP / SALES_MANAGER / SALES_DIRECTOR 的数据范围限制。

## 3. 双 Token 鉴权模型

| 项 | RAG (`rag-kb`) | 销售 (`sales-agent`) |
| --- | --- | --- |
| 框架 | Sa-Token + Redis 持久化 | Sa-Token |
| 请求头 | `Authorization: Bearer <token>` | `sa-token: <token>` |
| 放行路径 | `/api/v1/auth/**`、`/actuator/**` | `/auth/login`、`/auth/login-by-username`、`/auth/register`、`/actuator/**`、`/static/**` |
| Token 有效期 | 86400 秒，`is-share=false` | 86400 秒，`is-share=true`，uuid 风格 |
| 用户来源 | `SysUser` 表 / 内置 demo 用户 | `sa_sales_rep` 表 / demo 账号 |
| 角色 | `ADMIN` / `MEMBER` + `departmentId` | `SALES_REP` / `SALES_MANAGER` / `SALES_DIRECTOR` |
| 注册策略 | 注册用户固定 `MEMBER`，按 IP 限流 | 允许注册，但申请 MANAGER/DIRECTOR 会被降级并记 `pending_promotion=1` |

前端用两套 localStorage：`token`（RAG）与 `sa-token` + `sales-user`（销售）。`App.tsx` 的 `PrivateRoute` 只要任一登录态存在即可进入布局；`RagRoute` / `SalesRoute` 再分别调用 `/auth/me` 校验对应系统，失败跳回登录页对应 Tab。退出支持“单独退出某系统”和“全部退出”。

## 4. 权限模型

### 4.1 RAG：知识库级 ACL

- 表 `kb_permission`：`subject_type` 为 `USER` 或 `DEPARTMENT`，`permission` 为 `READ/WRITE/ADMIN`。
- 知识库有 `is_public`；公开库对登录用户默认 READ。
- `KnowledgeBaseService.listAccessible()`：ADMIN 看全部；普通用户合并“部门权限 + 用户权限 + 公开库”，取最高权限。
- 双重校验：
  1. `PermissionService.requireRead/requireWrite` 在 Controller 入口拒绝越权；
  2. `HybridRetrieverService.retrieveWithPermissionCheck` 在检索前过滤 kbIds（防止直接查底层 chunk）。
- 部门来源：`SysUser.departmentId`（demo：HR / TECH / ALL）。

### 4.2 销售：行级数据隔离

- `SALES_REP`：强制 `repId = 本人`，忽略传入大区；
- `SALES_MANAGER`：强制 `regionId = 本人所属大区`；
- `SALES_DIRECTOR`：可使用入参（可查全公司）；
- 角色未知或关键字段缺失 → 返回 `-1L` 哨兵，查询结果为空（默认拒绝）。
- 工具返回结果会追加 `UserContext.getPermissionScopeHint()`，提示当前可见范围。

## 5. 流式输出

| | RAG | 销售 |
| --- | --- | --- |
| 服务端 | `SseEmitter`（60s 超时） | `Flux<ServerSentEvent<String>>` |
| 事件名 | `status`（RETRIEVING/GENERATING）、`token`、`done`（含 sources/latency）、`error` | `token`、`done`（`[DONE]`）、`error` |
| 客户端 | `fetch` + `ReadableStream` 手动解析 SSE（GET，查询参数传 question/kbIds/sessionId，请求头带 Bearer） | `fetch` + `ReadableStream` 手动解析 SSE（POST JSON，请求头带 `sa-token`） |

注意：前端没有使用原生 `EventSource`（因为它无法自定义请求头），两个流式客户端都在 `Chat.tsx` / `salesApi.ts` 中用 `fetch` 读取 `response.body` 并按 `event:` / `data:` 行自行分发。RAG 的 `done` 事件会把 `[参考N]` 替换为可读来源名并保存 sources。

## 6. 部署形态

当前仓库提供的是“开发态”配置：

- 无 Dockerfile / docker-compose / CI 配置；
- 前端 `dist/` 为已构建静态产物，可挂到任意静态服务器；
- 生产部署需自行补充反向代理（统一域名、Cookie/鉴权头透传）、HTTPS、密钥管理与数据库备份。

## 7. 非功能性设计

- **降级**：Reranker 超时/失败自动回退 RRF 排序；HyDE 失败回退原始问题；幻觉检测失败默认通过。
- **异步与重试**：索引任务线程池（core 4 / max 8 / queue 100），任务表记录 retry_count，最多 3 次。
- **缓存**：HyDE 结果 10 分钟；Redis 查询缓存；销售汇总查询 300 秒。
- **可观测**：`traceId` 写入日志 MDC；Actuator 暴露 health/info/metrics/prometheus；Token 双写 Micrometer + Redis。
- **限流**：注册按客户端 IP 限流（两个后端各自实现）。
