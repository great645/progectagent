# 02 · RAG 知识库子系统（rag-kb）

## 1. 模块职责

`com.jiangwei.ragkb` 按职责划分：

| 包 | 关键类 | 职责 |
| --- | --- | --- |
| `controller` | `AuthController`、`KnowledgeBaseController`、`ChatController`、`RagQueryController`、`EvalController`、`FeedbackController`、`StatsController`、`DocumentUpdateController` | HTTP 入口，入口处做权限校验 |
| `service` | `KnowledgeBaseService`、`IndexService`、`DocumentLoaderService`、`ChunkService`、`EmbeddingService`、`HybridRetrieverService`、`EnhancedRetrieverService`、`RerankerService`、`ConfidenceFilter`、`ContextTrimmerService`、`RagPromptTemplate`、`SourceBuilder`、`StreamingRagService`、`FullRagPipeline`、`EvalService`、`HallucinationChecker`、`PermissionService`、`MinioStorageService`、`TokenMetrics`、`QueryCacheService`、`DocumentUpdateService` | 索引、检索、生成、评估、权限、存储、指标 |
| `service.loader` | `PdfParser`、`DocxParser`、`MarkdownParser`、`TxtParser`、`DocumentParser` | 解析为 `ParseResult`（按页/章节） |
| `service.splitter` | `SlidingWindowChunkSplitter`、`StructureAwareChunkSplitter`、`ChunkConfig`、`ChunkResult` | 分块策略 |
| `security` | `SecurityConfig`、`KbAuthInterceptor`、`UserContext`、`PasswordEncoder`、`RegisterRateLimiter` | 登录拦截、用户上下文、密码与限流 |
| `config` | `SpringAiConfig`、`MinioConfig`、`RedisConfig`、`AsyncConfig`、`WebMvcConfig` | 基础设施装配 |
| `entity/repository/dto` | `KnowledgeBase`、`KbPermission`、`KbDocument`、`DocChunk`、`IndexTask`、`ChatSession`、`ChatMessage`、`AnswerFeedback`、`EvalDataset`、`EvalResult`、`SysUser` | 持久化模型 |

## 2. 文档入库管道（写路径）

```
上传文件 ─► KnowledgeBaseController.upload (requireWrite)
          ─► MinioStorageService.upload  → 对象路径写入 kb_document(minio_path, status=PENDING)
          ─► IndexService.submitIndexTask → kb_index_task(PENDING)
          ─► IndexTaskLauncher（@Async，独立线程池 index-task-*，捕获并传递 UserContext）
          ─► IndexService.executeFromMinio
                ├─ MinIO 下载原始字节
                ├─ DocumentLoaderService 按扩展名选解析器：PDF / DOCX / MD / TXT
                ├─ ChunkService 分块
                │    ├─ 有 sectionTitle → StructureAwareChunkSplitter
                │    └─ 否则 → SlidingWindowChunkSplitter（默认 512 字符 / 64 重叠）
                │    └─ 过滤长度 < 20 的碎片
                ├─ EmbeddingService.embedBatch → text-embedding-v4（1024 维）
                ├─ 删除旧版本 chunk（doc_version < 当前版本）
                └─ 批量写入 kb_doc_chunk（含 embedding、content_tsv、page_num、section_title）
          ─► 更新 kb_document(status=DONE/FAILED, chunk_count, token_count, indexed_at)
```

设计要点：

- **先算后删再写**：Embedding 全部成功后才删除旧版本，索引失败时旧数据仍可检索，避免问答中断。
- **版本化替换**：`DocumentUpdateService.replaceDocument` 将 `version+1`，复用同一 docId；`reindex` 只重建索引不换文件。
- **异步状态可查**：前端轮询 `GET /kb/{kbId}/documents/{docId}/status`，返回最新任务的 `retryCount`。
- **解析器注册**：`DocumentLoaderService` 注入所有 `DocumentParser` 实现，按 `supportedType()` 建映射，新增格式只需实现接口并注册为 Bean。

## 3. 检索与生成管道（读路径）

`StreamingRagService`（流式）与 `FullRagPipeline`（同步）共享同样的步骤：

1. **权限过滤**：`PermissionService.requireRead` + `HybridRetrieverService.filterAllowedKbIds`（公开库 / USER / DEPARTMENT 权限）。
2. **增强检索 `EnhancedRetrieverService.retrieveWithHyde`**：
   - 路线 A：原始问题做混合检索（向量 Top20 + 全文 Top20，RRF `k=60` 融合）。
   - 路线 B：`QueryRewriterService` 生成 HyDE 假设答案 → 向量化 → 向量检索 Top20。
   - 两路结果再次 RRF 融合，取 TopN（默认 20）。
3. **精排 `RerankerService`**：调用 `gte-rerank-v2`，超时 800ms；候选数 ≤ TopN 时跳过；失败降级为 RRF 顺序。
4. **置信度过滤 `ConfidenceFilter`**：阈值 `rag.retrieval.min-score`（yml 配置为 0.5）；若全部低于阈值，保留最高分 1 条。
5. **上下文裁剪 `ContextTrimmerService`**：按 `rag.context.max-tokens: 3000` 控制预算，并统计 Token。
6. **Prompt 构建 `RagPromptTemplate`**：上下文编号 `[参考1]…[参考N]`；强制只基于参考内容、逐条标注来源、找不到则明确说“未找到”、禁止推测。
7. **生成**：`ChatClient`（qwen3.7-max，temperature 0.1，max-tokens 2048）；流式时逐 token 推送。
8. **引用解析 `SourceBuilder`**：从回答中提取 `[参考N]`，映射为 `docId/docName/pageNum/chunkId/excerpt/score`，存入消息 `sources` JSONB。
9. **持久化**：`ChatSessionService.saveMessage` 写 `kb_chat_message`（含 latency、sources），更新会话标题与活跃时间。
10. **幻觉抽检**：`HallucinationChecker` 让 LLM 自评忠实性，`FullRagPipeline` 以 `currentTimeMillis() % 5 == 0` 抽样（成本考虑，非严格 1/5）。

## 4. 会话与反馈

- `kb_chat_session`：UUID 主键、userId、kbIds(JSON 文本)、title（取首条问题）、message_count、last_active_at。
- `kb_chat_message`：role=USER/ASSISTANT、content、sources(JSONB)、token_count、latency_ms、feedback(1/-1/null)。
- `kb_answer_feedback`：用户对消息点赞/点踩，唯一约束 `(message_id, user_id)`；`FeedbackService` 负责落库与更新消息 feedback 字段。
- 会话列表按 `last_active_at DESC`，消息按 `created_at ASC`。

## 5. 效果评估

`EvalService.runEvaluation(kbId, evalVersion)`：

1. 读取 `kb_eval_dataset`（问题 + 期望答案 + `expected_chunk_ids`）。
2. 每题执行与线上相同的检索+精排（Top10 用于计算排名）。
3. 指标：
   - **Hit Rate** = 命中问题数 / 总问题数（期望 chunk 是否出现在结果中）；
   - **MRR** = 平均 `1/rank`（命中 chunk 的排名）；
   - **Faithfulness** = `HallucinationChecker` 打分（0~1）的平均值。
4. 结果写 `kb_eval_result`，按 `eval_version` 支持多版本对比（`EvalService.compareVersions`）。
5. 前端“效果评估”页可维护数据集、选择期望 chunk、查看历史报告。

> 说明：`answer_relevancy` 字段在表结构中预留，但当前 `EvalService` 未计算。

## 6. 缓存与指标

- `QueryRewriterService.generateHypotheticalAnswer` 使用 Spring Cache（Redis，TTL 10 分钟），key 为问题 hashCode。
- `QueryCacheService` 提供 Redis 查询缓存能力（当前主流程未强制使用）。
- `TokenMetrics` 双写：
  - Micrometer Counter：`rag.tokens.embedding/context/generation` → Prometheus；
  - Redis Hash `rag:token-stats:{userId}`：字段 `embeddingTokens/contextTokens/generationTokens`，供 `/api/v1/stats/tokens` 与前端监控面板读取（重启不丢）。
- `TraceFilter` 为每个请求生成 `traceId` 写入日志 MDC。

## 7. 降级与异常

| 场景 | 行为 |
| --- | --- |
| HyDE 生成失败 | 捕获异常，回退原始问题继续检索 |
| Reranker 超时/报错 | 回退 RRF 排序，取 TopN |
| 过滤后无 chunk | 返回 `RagResponse.notFound()`（前端显示未找到） |
| 幻觉检测失败 | 记录 `faithful=true, score=0.5`，不阻断回答 |
| 索引解析/Embedding 失败 | 任务与文档标记 FAILED，记录 error_msg，旧版本 chunk 保留 |
| SSE 客户端断开 | 捕获 IOException，停止推送并结束 |

## 8. 遗留 / 需注意的代码

- `RagQueryService`、`RagQueryServiceV2`、`RagQueryServiceV3` 仍作为 Bean 注入 `RagQueryController`，但对应 `@PostMapping` 已注释，只有 `FullRagPipeline` 生效；修改时不要误以为 V3 是线上路径。
- `FullRagPipeline` 与 `StreamingRagService` 的管道步骤重复，新增步骤需**两处同步修改**（否则同步/流式行为不一致）。
- `ConfidenceFilter` 的阈值作用于精排后的相关性分数；若 Reranker 降级为 RRF 分数（约 0.016 量级），会触发“全部低于阈值、只保留 1 条”的分支，这是预期但容易被误判为 bug。
- 表 `kb_eval_result.answer_relevancy` 预留未用；`kb_chunk` 全文检索使用 `simple` 分词，中文效果有限，主要依赖向量召回。
- `application.yml` 中数据库口令为本地开发值，生产必须外置。
