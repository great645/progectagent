# 06 · 接口目录

统一约定：

- RAG 接口前缀 `/api/v1`，返回 `ApiResponse<T> {code,message,data}`（流式与同步问答除外，直接返回 `RagResponse`）。
- 销售接口无统一包装：多数返回对象或字符串，错误用 HTTP 状态码。
- 鉴权头：RAG `Authorization: Bearer <token>`；销售 `sa-token: <token>`。

## 1. RAG（rag-kb，:8080）

### 1.1 认证 `/api/v1/auth`
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/login` | 用户名密码登录；demo 用户 `hr001/tech001/admin`，密码 `demo123` |
| POST | `/register` | 注册（HR/TECH/ALL，固定 MEMBER，IP 限流） |
| GET | `/me` | 当前用户 `{userId,username,departmentId,role}` |
| POST | `/logout` | 退出 |

### 1.2 知识库与文档 `/api/v1/kb`
| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/` | 登录 | 当前用户可访问的知识库（含 permission 字段） |
| POST | `/` | 登录 | 创建知识库；创建者自动 ADMIN |
| POST | `/{kbId}/documents` | WRITE | multipart 上传（PDF/DOCX/MD/TXT，≤50MB） |
| GET | `/{kbId}/documents` | READ | 文档列表 |
| GET | `/{kbId}/documents/{docId}/status` | READ | 索引状态 + 重试次数（前端轮询） |
| DELETE | `/{kbId}/documents/{docId}` | WRITE | 软删除文档并清理对象/chunk |
| GET | `/{kbId}/documents/{docId}/download` | READ | 下载原始文件（流） |
| POST | `/{kbId}/documents/{docId}/reindex` | WRITE | 重建索引（版本 +1） |
| PUT | `/{kbId}/documents/{docId}/content` | WRITE | 替换文件内容（docId 不变，版本 +1） |
| POST | `/{kbId}/documents/{docId}/reindex-force` | WRITE | 强制重建索引 |

### 1.3 问答 `/api/v1/chat`
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/stream?question=&kbIds=&sessionId=` | SSE 流式问答；事件 `status/token/done/error` |
| POST | `/` | 同步问答，body `{question,kbIds,sessionId}` → `RagResponse` |
| GET | `/sessions` | 当前用户会话列表 |
| GET | `/sessions/{sessionId}/messages` | 会话消息（sources 为 JSON 字符串） |

### 1.4 旧版问答 `/api/v1/rag`
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/query` | body `{question,kbIds}`，内部走 `FullRagPipeline`（V1/V2/V3 的入口已注释） |

### 1.5 评估 `/api/v1/eval`
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/{kbId}/run?version=` | 运行评估，返回 `EvalReport`（hitRate/mrr/avgFaithfulness） |
| GET | `/{kbId}/history` | 按版本聚合的历史报告 |
| GET | `/{kbId}/dataset` | 评估问题列表 |
| POST | `/{kbId}/dataset` | 新增问题 `{question,expectedAnswer,expectedChunkIds}` |
| PUT | `/{kbId}/dataset/{id}` | 修改问题 |
| DELETE | `/{kbId}/dataset/{id}` | 删除问题 |
| GET | `/{kbId}/chunks` | chunk 摘要（标注期望 chunk 用） |

### 1.6 反馈与统计
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/feedback/{messageId}?feedback=1\|-1&comment=` | 点赞/点踩 |
| GET | `/api/v1/stats/tokens` | 当前用户 Token 统计 `{embeddingTokens,contextTokens,generationTokens,totalTokens}` |
| GET | `/actuator/health`、`/actuator/prometheus` | 健康检查与指标 |

## 2. 销售智能体（sales-agent，:8087）

### 2.1 认证 `/auth`
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/login` | body `{repId,password}`；预置账号无密码时可直接登录（演示用） |
| POST | `/login-by-username` | body `{username,password}` |
| POST | `/register` | body `{username,password,confirmPassword,name,regionId,role}`；高危角色降级 |
| GET | `/me` | `{repId,username,role,regionId}` |
| POST | `/logout` | 退出 |

### 2.2 智能体 `/agent`
| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/chat` | body `{sessionId,message}` → `{sessionId,reply,durationMs}` |
| POST | `/chat/stream` | SSE；事件 `token/done/error`，`done` 数据为 `[DONE]` |
| DELETE | `/session/{sessionId}` | 清空会话记忆 |
| GET | `/quick-questions` | 按角色返回 `{sidebar:[{icon,text}],welcome:[...]}` |

### 2.3 工具调试 `/test/tool`（开发用）
| 方法 | 路径 |
| --- | --- |
| POST | `/query-orders` |
| POST | `/top-reps` |
| POST | `/region-ranking` |
| POST | `/top-products` |
| POST | `/month-over-month` |
| POST | `/year-over-year` |
| POST | `/monthly-trend` |
| POST | `/line-chart` |
| POST | `/bar-chart` |
| POST | `/pie-chart` |
| POST | `/detect-anomalies` |

### 2.4 监控
`GET /actuator/health`、`/actuator/info`、`/actuator/metrics`。

## 3. 错误约定

- RAG 业务错误：HTTP 200 + `ApiResponse.code` 非 200（如 401/403/409/429/500），`message` 为中文提示。
- 未登录由 Sa-Token 过滤/拦截器返回 401 JSON。
- 销售多为 400/401/409/429 + 纯文本错误信息；前端拦截器统一提取。
- 流式错误：发送 `error` 事件后关闭连接，不抛 HTTP 错误。
