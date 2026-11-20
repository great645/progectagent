# 04 · 统一前端（unified-front）

## 1. 技术栈与构建

- React 18 + TypeScript 5.7 + Vite 6 + React Router 7
- UI：Ant Design 5 + `@ant-design/icons`，Tailwind CSS 3（`tailwind.config.js` / `postcss.config.js`）
- 状态：Zustand 5（三个 store，均直接读写 localStorage）
- 图表：ECharts 6（`EChartsRenderer` 统一封装）
- Markdown：`react-markdown` + `remark-gfm` + `rehype-raw` + `react-syntax-highlighter`
- 测试：Vitest 4 + jsdom

命令：

```bash
npm run dev      # 3000 端口，/api→8080，/auth、/agent→8087
npm run build    # tsc -b && vite build
npm run test     # vitest run
```

路径别名 `@` → `src`。Vite 手动分包：react、antd、markdown、echarts 四个 vendor chunk。

## 2. 路由与守卫

| 路径 | 页面 | 守卫 |
| --- | --- | --- |
| `/login` | `Login` | 公开；支持 `?tab=rag|sales` 切换 |
| `/` | `MainLayout` | `PrivateRoute`（任一系统登录即可进入） |
| `/chat` | `Chat` | `RagRoute`：本地有 token 且 `/auth/me` 成功 |
| `/kb` | `KnowledgeBase` | `RagRoute` |
| `/kb/:kbId/documents` | `KbDocuments` | `RagRoute` |
| `/eval` | `Evaluation` | `RagRoute` |
| `/dashboard` | `Dashboard` | `RagRoute` |
| `/sales` | `SalesChat` | `SalesRoute`：本地有 sa-token 且销售 `/auth/me` 成功 |

- `SmartIndex`：RAG 已登录跳 `/chat`，否则销售已登录跳 `/sales`，再否则 `/login`。
- 守卫失败会带 `reason=rag-required|sales-required` 跳登录页，登录页据此提示“需要先登录某系统”。
- `MainLayout` 会拦截菜单点击：访问他系统模块时弹确认框引导登录，不直接跳转。

## 3. 双登录态

| 存储键 | 用途 |
| --- | --- |
| `token` | RAG Bearer Token |
| `user` | RAG 用户信息（userId/username/departmentId/role） |
| `sa-token` | 销售 Token |
| `sales-user` | 销售用户信息（repId/username/role/regionId） |
| `sales-chat-sessions:<username>` | 销售会话历史（按用户隔离） |

- `useAuthStore`：RAG 登录态，`setAuth/logout/isAuthenticated`。
- `useSalesChatStore`：销售登录态 + 会话 + 流式控制；`clearSalesAuth` 会级联清理聊天数据；`logout` 会 best-effort 调后端登出。
- 顶栏头像菜单支持“退出知识库”“退出销售系统”“全部退出”。全部退出会同时调用两个后端 logout、清两套 token 与所有用户聊天历史。

## 4. API 客户端

| 文件 | baseURL | 鉴权头 | 职责 |
| --- | --- | --- | --- |
| `api/request.ts` | `/api/v1` | `Authorization: Bearer <token>` | RAG 所有 JSON 接口；401 去重跳登录 |
| `api/index.ts` | 基于 request | 同上 | `authApi` / `kbApi` / `chatApi` / `evalApi` / `feedbackApi` / `statsApi` |
| `api/salesApi.ts` | `/` | `sa-token: <token>` | `salesAuthApi` / `salesAgentApi`；401 清理并跳 `?tab=sales` |

流式接口：
- RAG：`GET /api/v1/chat/stream?...`，`fetch` + Bearer，手动解析 SSE（`status` / `token` / `done` / `error`）。
- 销售：`POST /agent/chat/stream`，`fetch` + `sa-token`，解析 `token` / `done` / `error`，遇到 `CHART_JSON:` 前缀转为 `chartOption`。

## 5. 页面说明

### 5.1 Login
双 Tab（知识库 / 销售分析）。RAG 支持登录/注册（部门 HR/TECH/ALL）；销售支持用户名密码登录、演示账号登录（repId）与注册。前端做非空与错误信息提取，401 交给拦截器统一处理。

### 5.2 Chat（RAG 智能问答）
- 顶部选择知识库（多选）与会话；侧栏历史会话可切换。
- 发送后创建 assistant 占位消息，流式追加 token；`done` 时把 `[参考N]` 替换成来源标题并展示来源卡片（文档名、页码、片段、相似度、耗时）。
- 支持点赞/点踩（`feedbackApi.submit`）、停止生成（AbortController）、清空会话、Markdown 代码高亮。
- 历史消息从 `/chat/sessions/{id}/messages` 加载，sources 为 JSON 字符串需自行 parse。

### 5.3 KnowledgeBase
知识库列表（名称、描述、归属部门、公开/私有、权限标签），创建弹窗（名称/描述/部门/是否公开），点击进入文档页。403 时提示无权限。

### 5.4 KbDocuments
文档上传（PDF/DOCX/MD/TXT）、状态标签（PENDING/PROCESSING/DONE/FAILED）、索引进度轮询、失败原因、重建索引、下载原文件、删除（软删除）。上传后立即轮询状态接口。

### 5.5 Evaluation
选择知识库 → 维护评估数据集（问题、期望答案、期望 chunk）→ 运行评估（填写版本号）→ 查看 Hit Rate / MRR / Faithfulness 历史报告；支持 chunk 列表选择、增删改问题。

### 5.6 Dashboard
读取 `/stats/tokens`，展示 Embedding / Context / Generation / 总 Token 四张卡片，可手动刷新。数据来自 Redis 按用户维度的统计。

### 5.7 SalesChat
- 左侧会话列表（新建/切换/删除），按用户隔离持久化。
- 按角色加载快捷问题（专员/经理/总监三套）。
- 支持流式输出、停止生成、Markdown、图表渲染（`EChartsRenderer`）。
- 图表消息保存 `chartOption`，历史会话恢复时可直接重绘。
- 防御性校验：localStorage 中 `sales-user` 与 store 不一致时清空聊天数据。

## 6. 组件与样式

- `EChartsRenderer`：懒加载/初始化 ECharts，`option` 变化时 `setOption`，容器 resize 监听。
- `ErrorBoundary`：包裹路由内容，避免单页异常导致白屏。
- `MainLayout`：240px 可折叠侧栏 + 64px 顶栏 + 内容区；侧栏分组“知识库 / 销售分析”，未登录模块显示锁图标。
- 样式：`index.css` 定义 Tailwind 指令与 `glass-card`、`gradient-text` 等自定义类；主色 indigo `#4f46e5`，销售模块青色 `#06b6d4`。

## 7. 前端测试

仅 `src/store/useSalesChatStore.test.ts`（Vitest）。覆盖会话创建/切换/持久化/流式更新等核心状态逻辑。新增 store 逻辑时建议同步补测试；页面级测试尚未建立。

## 8. 已知问题 / 注意点

- RAG 与销售各自维护 401 拦截与跳转，逻辑重复；修改登录流程需同时改 `request.ts` 与 `salesApi.ts`。
- `Chat.tsx` 的 SSE 解析是手写的，未复用；空行分帧、`\r` 处理、末尾残留帧都有专门逻辑，改动时需保持。
- `useChatStore` 不做持久化，刷新页面会丢失当前 RAG 会话（历史需从后端会话列表恢复）。
- 销售会话存 localStorage，换浏览器/清缓存即丢失（后端仅存记忆消息，不提供会话列表接口）。
- 生产构建后需配置反向代理；开发代理只适用于本地。
