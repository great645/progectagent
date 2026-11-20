# 05 · 数据模型

两个后端使用**不同数据库**，互不访问。

## 1. PostgreSQL（rag-kb，库名 `ragkb`）

初始化：`src/main/resources/schema.sql`（需先 `CREATE DATABASE ragkb;` 并启用 `vector` 扩展）。JPA `ddl-auto=update` 会补齐 `sys_user` 等缺失表。

### 1.1 实体关系

```
kb_knowledge_base 1 ── N kb_document 1 ── N kb_doc_chunk
        │ 1                                     ▲
        └── N kb_permission                     │ doc_version 关联版本
kb_index_task (doc_id → kb_document)
kb_chat_session 1 ── N kb_chat_message 1 ── N kb_answer_feedback
kb_eval_dataset 1 ── N kb_eval_result
sys_user（独立，注册用户）
```

### 1.2 表说明

| 表 | 关键字段 | 说明 |
| --- | --- | --- |
| `kb_knowledge_base` | id, name, description, department_id, is_public, created_by, is_deleted | 一个部门可有多个知识库；`is_public` 对全员 READ |
| `kb_permission` | kb_id, subject_type(DEPARTMENT/USER), subject_id, permission(READ/WRITE/ADMIN), granted_by | 唯一键 `(kb_id, subject_type, subject_id)` |
| `kb_document` | kb_id, file_name, file_type, file_size, minio_path, status, error_msg, chunk_count, token_count, version, uploaded_by, is_deleted | status：PENDING/PROCESSING/DONE/FAILED；version 每次重建 +1 |
| `kb_doc_chunk` | doc_id, kb_id, chunk_index, content, content_tsv, embedding VECTOR(1024), page_num, section_title, token_count, doc_version | HNSW 索引 `vector_cosine_ops`(m=16, ef=128)；GIN 索引 content_tsv；触发器自动更新 tsv |
| `kb_index_task` | doc_id, task_type(INDEX/REINDEX), status, retry_count, max_retry=3, error_msg, started_at, finished_at | 异步索引状态 |
| `kb_chat_session` | id(UUID), user_id, kb_ids(JSON 文本), title, message_count, last_active_at, is_deleted | 按 user + last_active 建索引 |
| `kb_chat_message` | session_id, role(USER/ASSISTANT), content, sources JSONB, token_count, latency_ms, feedback | sources 结构：`[{docId,docName,chunkId,pageNum,excerpt,score}]` |
| `kb_answer_feedback` | message_id, user_id, feedback(1/-1), comment | 唯一 `(message_id,user_id)` |
| `kb_eval_dataset` | kb_id, question, expected_answer, expected_chunk_ids BIGINT[], created_by | 评估问题集 |
| `kb_eval_result` | dataset_id, eval_version, hit, rank, actual_answer, faithfulness, answer_relevancy, eval_at | `answer_relevancy` 预留未用 |
| `sys_user` | id, username(unique), password_hash, department_id, role(MEMBER/ADMIN), created_at, updated_at | 自助注册用户；demo 用户硬编码在 `AuthController` |

### 1.3 检索相关索引

- `idx_chunk_embedding`：HNSW + cosine，适合高并发近邻检索。
- `idx_chunk_content_tsv`：GIN，用于全文检索（`simple` 分词，中文精度有限）。
- `idx_chunk_kb_id`、`idx_chunk_doc_id`：多租户过滤与按文档删除。
- `idx_doc_kb_id`、`idx_doc_status`、`idx_session_user`、`idx_message_session`。

### 1.4 初始化数据（`data.sql`）

4 个知识库（HR / 技术 / 产品 / 公共）、部门权限、5 条评估问题。`DataInitializer` 首次启动时把 `test-docs/` 下 3 个 txt 提交索引（docId 1~3）。

## 2. MySQL（sales-agent，库名 `sales_agent`）

初始化：`db/schema.sql` + `db/data.sql`，`spring.sql.init.mode=always`，全部 `CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`，可重复执行。

| 表 | 关键字段 | 说明 |
| --- | --- | --- |
| `sa_sales_region` | id, name(unique), parent_region_id | 大区：华东/华南/华北/西南 |
| `sa_sales_rep` | id, name, region_id, role(SALES_REP/SALES_MANAGER/SALES_DIRECTOR), email, username(unique), password_hash, pending_promotion | 兼作登录用户表 |
| `sa_product` | id, sku_code(unique), name, category, unit_price, cost, status | 产品 |
| `sa_sales_order` | id, order_no(unique), rep_id, product_id, region_id, customer_name, quantity, unit_price, amount, cost, profit, status, order_date | status：COMPLETED/REFUNDED/CANCELLED；按 rep/product/region/order_date/status 建索引 |
| `sa_chat_memory` | id, session_id(unique), messages LONGTEXT, updated_at | LangChain4j 会话记忆（JSON） |

数据生成特点（`data.sql`）：

- 订单日期基于 `CURDATE()` 动态偏移，保证任何时间运行都有 7 个月历史与“最近”异常窗口。
- 预埋 4 类异常：华北区近 14 天无订单、SKU-8821 近 30 天零销售、张磊近 60 天仅 1 单、王芳退单率偏高。
- 12 名销售员（每区 1 名经理 + 2 名专员）+ 1 名全国总监；`DemoAccountInitializer` 启动时用邮箱前缀补 `username`，密码统一 `demo123`（BCrypt）。

## 3. Redis

| 库 | Key / 用途 |
| --- | --- |
| db 1（rag） | Sa-Token 会话、`hyde-cache`（10 分钟）、`rag:token-stats:{userId}` Hash、查询缓存 |
| db 0（sales） | Sa-Token 会话、`total_amount:{region}:{start}:{end}`（300 秒） |

## 4. MinIO

- bucket：`rag-documents`（`minio.bucket`）。
- 对象路径由 `MinioStorageService.upload(kbId, file)` 生成；`kb_document.minio_path` 保存路径。
- 删除文档为软删除（`is_deleted=true`），原文件由 `deleteDocument` 同步删除。
