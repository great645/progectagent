# 08 · 术语表

| 术语 | 解释（结合本项目） |
| --- | --- |
| RAG | Retrieval-Augmented Generation，检索增强生成。先从知识库检索相关片段，再交给大模型生成带依据的回答 |
| 知识库（KB） | 一组文档与权限的集合，对应 `kb_knowledge_base`；一个知识库可被多个用户/部门以 READ/WRITE/ADMIN 访问 |
| Chunk | 文档切分后的最小检索单元，对应 `kb_doc_chunk`，含正文、向量、页码、章节标题 |
| Embedding | 文本向量化，本项目用 `text-embedding-v4` 输出 1024 维向量 |
| pgvector | PostgreSQL 向量扩展；本项目用 `VECTOR(1024)` + HNSW（cosine）索引 |
| HNSW | 分层可导航小世界图索引，用于高效近似最近邻检索（`m=16, ef_construction=128`） |
| 全文检索 | PostgreSQL `tsvector` + GIN；本项目用 `simple` 配置，中文精度有限，作为向量召回的补充 |
| RRF | Reciprocal Rank Fusion，倒数排名融合：`score = Σ 1/(k + rank)`，k=60；用于融合向量/全文/HyDE 多路结果 |
| HyDE | Hypothetical Document Embeddings：先让模型生成假设答案，再对假设答案做向量检索，提升召回 |
| Reranker | 精排模型（`gte-rerank-v2`），对召回候选重新打分排序；本项目 800ms 超时后降级 |
| 置信度过滤 | `ConfidenceFilter` 按 `rag.retrieval.min-score` 丢弃低分片段，全低时保留最高 1 条 |
| 上下文裁剪 | `ContextTrimmerService` 按 `rag.context.max-tokens` 控制送入模型的上下文长度 |
| 引用溯源 | 回答中的 `[参考N]` 映射到具体文档、页码、片段，由 `SourceBuilder` 生成 sources |
| 幻觉检测 | `HallucinationChecker` 让 LLM 自评答案是否忠实于上下文，输出 0~1 分数；仅在评估与抽样时使用 |
| Hit Rate | 评估指标：期望 chunk 是否出现在检索结果中的问题占比 |
| MRR | Mean Reciprocal Rank：命中 chunk 排名倒数的平均值，越高说明相关结果越靠前 |
| Faithfulness | 忠实性：回答中的事实能否在参考内容中找到依据 |
| SSE | Server-Sent Events，服务器单向流式推送；本项目用于逐 token 输出 |
| SseEmitter | Spring MVC 的 SSE 实现，RAG 侧使用，60 秒超时 |
| Token 统计 | 记录 Embedding / Context / Generation 三类 Token 消耗，双写 Micrometer 与 Redis |
| Agent | 智能体：LLM + 工具 + 记忆 + 系统提示；本项目销售子系统用 LangChain4j `AiServices` 构建 |
| 工具调用 | Function Calling：LLM 根据用户问题选择 `@Tool` 方法并填参数，本项目有 5 个工具类、11 个工具方法 |
| LangChain4j | Java 的 LLM 应用框架；本项目用 `AiServices`、`@Tool`、`MessageWindowChatMemory`、`ChatMemoryStore` |
| Spring AI | Spring 官方 AI 框架；本项目用 `ChatClient` 调用 DashScope 的 OpenAI 兼容接口 |
| DashScope | 阿里云模型服务平台；本项目通过其 OpenAI 兼容模式访问 qwen 与 embedding/rerank |
| 会话记忆 | 多轮对话上下文；销售侧存 MySQL `sa_chat_memory`，保留最近 20 条；RAG 侧存 `kb_chat_message` |
| 数据隔离 | 销售角色只能看本人/本大区/全公司数据，由 `SalesQueryService` 行级过滤强制 |
| 哨兵值 -1 | `getRestrictedRegionId/RepId` 返回 -1 表示拒绝访问，查询结果为空 |
| 软删除 | 用 `is_deleted=true` 标记删除，保留记录；知识库与文档均采用 |
| 版本号 | `kb_document.version`，每次替换/重建 +1；`kb_doc_chunk.doc_version` 用于删除旧版本 |
| MinIO | S3 兼容对象存储，保存上传的原始文档 |
| Sa-Token | 轻量 Java 权限框架；本项目用其登录态、Session 与拦截器 |
| BCrypt | 密码哈希算法；`PasswordEncoder` 封装，注册与演示账号均存哈希 |
| 限流 | 注册接口按客户端 IP 限制频率，返回 429 |
| 快捷问题 | 按角色预置的提问模板（专员/经理/总监三套），前端渲染为按钮/欢迎卡片 |
| ECharts JSON | 图表工具输出的 `CHART_JSON:{...}`，前端 `EChartsRenderer` 直接渲染 |
| 异常检测 | 销售侧的规则检测：大区订单骤降、产品零销售、退单率异常、业绩骤降 |
| 降级 | 依赖失败时的兜底策略：Reranker→RRF、HyDE→原问题、幻觉检测→默认通过 |
| TraceId | 请求链路标识，写入日志 MDC，便于串联一次请求的所有日志 |
