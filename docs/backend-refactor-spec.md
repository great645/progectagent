# 后端架构重构技术规格说明（Spec）v1.2

> 版本：v1.2（决策版）
> 状态：已决策，可施工
> 范围：`rag-kb`（Spring AI 1.1.x + PostgreSQL）与 `sales-agent`（LangChain4j + MySQL）合并为单一后端 `platform-server`，并同步合并前端两个对话入口。
> 决策记录：**采用方案 A —— Spring Boot 3.5.11 + Spring AI 1.1.8**。不升级 Spring Boot 4 / Spring AI 2.x，理由见 1.4。
> 变更依据：`docs/backend-refactor-spec-review.md`；v1.1 原文归档在 `docs/archive/backend-refactor-spec-v1.1.md`。

---

## 1. 背景与目标

### 1.1 现状

| 维度 | rag-kb | sales-agent |
| --- | --- | --- |
| 进程/端口 | 独立服务，8080 | 独立服务，8087 |
| 技术栈 | Java 21 + Spring Boot 3.5.11 + Spring AI 1.1.x | Java 21 + Spring Boot 3.5.11 + LangChain4j 1.12.1 |
| 数据库 | PostgreSQL 16 + pgvector（`ragkb`） | MySQL 8（`sales_agent`） |
| 缓存 | Redis db1 | Redis db0 |
| 鉴权 | Sa-Token，`Authorization: Bearer` | Sa-Token，`sa-token` 头 |
| 用户 | `sys_user`（ADMIN / MEMBER + departmentId） | `sa_sales_rep`（SALES_REP / SALES_MANAGER / SALES_DIRECTOR + regionId） |
| 会话 | 服务端表 `kb_chat_session` / `kb_chat_message` | 仅前端 localStorage，服务端只存记忆 JSON |
| 前端 | `/chat`、`/kb`、`/eval`、`/dashboard` | `/sales` |

前端目前是一个 `unified-front` 应用，但内部有两套 axios 实例、两套 Token、两套 401、两套 SSE 解析、两套路由守卫。

### 1.2 目标

1. **两个后端合并为一个**：单进程、单端口、单数据库、单 Redis、单鉴权。
2. **LangChain4j 全部替换为 Spring AI**：只保留一个 AI 框架、一套模型配置。
3. **MySQL 全部迁移到 PostgreSQL**：只保留一个数据库实例。
4. **两个 AI 对话窗口合并为一个**：一套登录、一套会话列表、一个对话页，用“文档问答 / 数据问数”两种模式区分。

### 1.3 非目标

- 不引入微服务、网关、服务注册发现。
- 不做多租户、不做计费。
- 不重写检索算法（混合检索、RRF、HyDE、精排逻辑保持不变）。
- 不更换模型供应商（仍为 DashScope OpenAI 兼容接口）。
- **不在本次升级 Spring Boot 4 / Spring AI 2.x**（见 1.4）。

### 1.4 版本决策（ADR-001）

| 选项 | 组合 | 结论 |
| --- | --- | --- |
| A（采用） | Boot 3.5.11 + Spring AI **1.1.8** | 与现有代码、Sa-Token 1.39、Hibernate 6.6、Jackson 2 完全兼容；`ChatMemoryRepository` / `ToolContext` / `entity()` 均已具备 |
| B | Boot 4 + Spring AI 2.0.x | Boot 4 全家桶（Framework 7 / Hibernate 7 / Jackson 3 / JUnit 6 / Tomcat 11）；2.0 的记忆 API 在 2.1 已弃用，属于过渡版本 |
| C | Boot 4 + Spring AI 2.1.x | Session Memory 更契合统一会话，但升级面最大；本次不采用 |

**决策**：采用 A。`rag-kb` 的 Spring AI 版本由 1.1.2 升到 1.1.8（1.1.x 最新补丁，官方支持 Boot 3.4.x / 3.5.x）。

**后果**：

- 不引入 Boot 4 / Jackson 3 / Hibernate 7 的适配工作；414 个现有测试的测试栈不变。
- 记忆继续使用 `ChatMemory` / `ChatMemoryRepository`，不引入 Session Memory。
- Spring AI 2.x 的新特性（流式 `ToolCallPart` 增量、Session Memory、`FinishReasonCategory`）不在本次范围内。
- 升级 2.x 作为 **P8 可选项**，在合并版稳定后单独立项；不允许与本次合仓交叉进行。

### 1.5 本次必须同时解决的评审 P0

| 编号 | 问题 | 本版处理 |
| --- | --- | --- |
| P0-1 | 版本基座矛盾 | 1.4 锁定 A |
| P0-2 | Spring AI 依赖坐标错误 | 4.2.8 重写 |
| P0-3 | 合仓 Bean / 路由冲突 | 3.2、3.3 合并规则 |
| P0-4 | 记忆 API 写错、多轮失效 | 4.2.5、4.4 重写 |
| P0-5 | ToolContext 与 ThreadLocal 权限链冲突 | 4.2.4、4.3.4 显式 Principal |
| P0-6 | 数据迁移 ID / 序列 / 方言细节 | 4.1、5 重写 |
| P0-7 | 用户模型与登录链路未统一 | 4.3 重写 |

---

## 2. 总体方案

### 2.1 方案对比

| 方案 | 说明 | 结论 |
| --- | --- | --- |
| A. 保持双后端，加 BFF 网关 | 对外一个域名，内部仍两套服务、两套库 | 不解决重复代码与双框架问题，否决 |
| B. 合并为模块化单体（采用） | 单 Spring Boot 应用，按业务域分包；单 PostgreSQL；单 Redis；单鉴权 | 收益最大，风险可控 |
| C. 直接拆微服务 | 拆分更细、独立部署 | 工作量翻倍，本科论文讲不清治理，否决 |

### 2.2 关键收益

- 消除重复：两套鉴权、两套异常处理、两套 Redis 配置、两套模型配置合并。
- 消除越权隐患：统一用户与权限模型，工具调用通过 `ToolContext` 显式传递 `SalesPrincipal`，不再依赖 ThreadLocal 跨线程传递。
- 部署与演示成本降低：一个进程、一个库，答辩现场只需启动一次。
- 论文一致性：题目是“一个平台”，系统也是“一个后端”。

### 2.3 主要风险与应对

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| 合仓 Bean / 路由冲突 | 容器启动失败 | P1 空壳合仓先行（3.2、3.3、6） |
| Spring AI 1.1.8 流式 + DashScope 工具调用行为差异 | 销售对话可能无法边调工具边流式输出 | P0 spike 必须用真实 DashScope 验证；不成则降级为“先工具后流式” |
| 记忆语义差异 | 工具中间消息不进入记忆，多轮追问退化 | 4.2.5 明确限制；验收覆盖连续追问 |
| MySQL → PG 方言差异 | 聚合结果偏差、原生 SQL 报错 | 4.1 逐条改写 + 迁移前后结果比对（7.3） |
| ID / 序列 / 用户拆分 | 主键冲突、订单归属错位 | 4.1.5、4.3.2、5 |
| 会话模型合并 | RAG 历史会话丢失 | 4.4.3 编写迁移脚本；旧表保留只读一个版本 |
| 权限回归 | 刚修复的销售越权再次出现 | 4.3.4 显式 scope + 权限矩阵门禁（7.2） |
| 一次性大改 | 中途不可运行 | 严格分阶段（6），每阶段结束必须可启动、测试通过 |

**结论：可行，按 A 方案和第 6 章分阶段实施。**

---

## 3. 目标架构

### 3.1 部署形态

```
                    ┌──────────────────────────────────────┐
                    │  unified-front  (单页应用)            │
                    │  单登录 / 单会话列表 / 双模式对话       │
                    └───────────────┬──────────────────────┘
                                    │ /api/v1/**  Bearer
                                    ▼
                    ┌──────────────────────────────────────┐
                    │  platform-server  :8080（单进程）      │
                    │  common / auth / knowledge / analysis │
                    │  / conversation                       │
                    └───┬───────────┬──────────┬───────────┘
                        │           │          │
              PostgreSQL(单实例)   Redis(db0)  MinIO
              public: 知识库表    前缀分区     rag-documents
              sales:  销售表
              conversation: 会话/消息/记忆
```

### 3.2 模块与包结构

```
com.jiangwei.platform
├─ PlatformApplication.java
├─ common/            # ApiResponse、全局异常、TraceFilter、Redis、Jackson、分页
├─ auth/              # SysUser、登录/注册、Sa-Token 配置、权限拦截、LoginUser/UserContext
├─ knowledge/         # 解析、分块、索引、检索、生成、引用、评估
│   ├─ controller/ service/ repository/ entity/ dto/
├─ analysis/          # 销售指标、工具、Agent 编排、图表、预警
│   ├─ controller/ service/ repository/ entity/ dto/ tool/
└─ conversation/      # 统一会话与消息（两种模式共用）
```

**合仓规则（P0-3）**：

1. 下列类**只能有一份**，迁入 `common` 或合并：
   - `AuthController`（合并两侧登录/注册/me/logout）
   - `RegisterRateLimiter`
   - `GlobalExceptionHandler`
   - `WebMvcConfig`（合并拦截器）
   - `RedisConfig`
2. 被保留在两端的同名 DTO（`ChatRequest`、`ChatResponse` 等）必须重命名或移到各自域包，**禁止**再出现两个 Spring 组件同名。
3. 禁止用 `spring.main.allow-bean-definition-overriding=true` 掩盖冲突。
4. 两个 `@Bean redisTemplate` 只保留一个；缓存管理器统一到一个 `RedisConfig`。
5. 两套鉴权只保留一套：删除 `SaServletFilter`，统一用 `SaInterceptor` + `LoginUser` 拦截器。
6. 合并后的 `@ComponentScan` 只扫描 `com.jiangwei.platform.**`；旧包不进入扫描路径。

### 3.3 统一接口前缀与端点

| 原路径 | 新路径 |
| --- | --- |
| `/api/v1/kb/**` | `/api/v1/kb/**`（不变） |
| `/api/v1/chat/**` | `/api/v1/chat/**`（统一入口，带 `mode`） |
| `/api/v1/eval/**`、`/api/v1/stats/**`、`/api/v1/feedback/**` | 不变 |
| `/auth/**` | `/api/v1/auth/**` |
| `/agent/**` | 聊天类接口删除，改由 `/api/v1/chat/**` 承载；指标/图表/预警/快捷问题 → `/api/v1/analysis/**` |
| `/test/tool/**` | `/api/v1/dev/tools/**`（`@Profile("dev")`） |

**统一聊天端点（消除 v1.1 的 3.3 / 4.5.3 二义性）**：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/chat/stream` | SSE 统一入口，body `{mode, conversationId?, question, kbIds?}` |
| POST | `/api/v1/chat` | 同步问答（测试/降级） |
| GET | `/api/v1/chat/conversations` | 当前用户会话列表 |
| GET | `/api/v1/chat/conversations/{id}/messages` | 当前用户会话消息（强制归属校验） |
| POST | `/api/v1/chat/messages/{id}/feedback` | 消息反馈 |

销售分析类接口：`/api/v1/analysis/metrics`、`/ranking`、`/trend`、`/anomalies`、`/quick-questions`。**不再保留 `/agent/chat` / `/agent/chat/stream`。**

---

## 4. 详细设计

### 4.1 数据库：MySQL + ragkb → PostgreSQL `platform`

#### 4.1.1 实例与 schema

单实例 `platform` 库，三个 schema：

- `public`：知识库表（`kb_*`）+ 统一用户 `sys_user`。
- `sales`：销售表（`sales_*` / `product`）。
- `conversation`：统一会话、消息、记忆。

迁移前必须确认 `CREATE EXTENSION vector;` 已执行（需要超级用户）。

#### 4.1.2 库迁移范围（P0-6）

| 源 | 目标 | 处理 |
| --- | --- | --- |
| PostgreSQL `ragkb` | `platform` 的 `public` | **新建空 `platform`，由 Flyway 建表，再用 `pg_dump --data-only ragkb` 导入数据**。不建议 `ALTER DATABASE ... RENAME`：旧库表结构是 Hibernate 生成的，直接改名会与 Flyway 的 `CREATE TABLE` 冲突。`ragkb` 原库保留，作为回滚源。 |
| MySQL `sales_agent` | `platform` 的 `sales` | CSV / pgloader 导入 staging 表，再按 4.1.4 转换 |
| `sa_chat_memory` | 废弃 | 销售历史本就没有服务端会话，不迁移 |

数据导入顺序：先 `public.kb_*`，再 `public.sys_user`（导入后按 4.3.1 补列/回填），最后 `conversation.*`（由 4.4.3 转换脚本生成）。导入时可临时 `SET session_replication_role = replica` 关闭外键检查，导入完成后恢复。

#### 4.1.3 表映射

| MySQL | PostgreSQL | 说明 |
| --- | --- | --- |
| `sa_sales_region` | `sales.sales_region` | 保留 id 1..4 |
| `sa_sales_rep` | `public.sys_user` + `sales.sales_rep` | 见 4.3.2；`sales_rep.user_id` 主键 |
| `sa_product` | `sales.product` | 保留 id |
| `sa_sales_order` | `sales.sales_order` | `rep_id` 保留为旧 rep id，并与 `sys_user.id` 对齐 |
| `sa_chat_memory` | 废弃 | 不迁移 |

订单表索引：`(region_id, order_date)`、`(rep_id, order_date)`、`(product_id, order_date)`；**索引名必须带表前缀**（PG 索引名是 schema 级）：

```sql
CREATE INDEX idx_order_region_date ON sales.sales_order (region_id, order_date);
CREATE INDEX idx_order_rep_date    ON sales.sales_order (rep_id, order_date);
CREATE INDEX idx_order_product_date ON sales.sales_order (product_id, order_date);
```

#### 4.1.4 类型与语法映射

| MySQL | PostgreSQL |
| --- | --- |
| `BIGINT AUTO_INCREMENT` | `BIGSERIAL` |
| `DATETIME DEFAULT CURRENT_TIMESTAMP` | `TIMESTAMP DEFAULT now()` |
| `DATETIME ... ON UPDATE CURRENT_TIMESTAMP` | 应用层更新时间（不建触发器，减少复杂度） |
| `DECIMAL(10,2)` | `NUMERIC(10,2)` |
| `LONGTEXT` | `TEXT` |
| `TINYINT(1)` | `BOOLEAN`（种子里的 `0/1` 必须改成 `FALSE/TRUE`） |
| `UNIQUE KEY uk_x (col)` | `CONSTRAINT uk_x UNIQUE (col)` |
| `KEY idx_x (col)` | `CREATE INDEX idx_<表>_<列> ...` |
| `ENGINE=InnoDB DEFAULT CHARSET` | 删除 |
| `COMMENT '...'` | `COMMENT ON COLUMN ... IS '...'` |
| `INSERT IGNORE` | 主键冲突表 `ON CONFLICT (id) DO NOTHING`；订单表 `ON CONFLICT (order_no) DO NOTHING` |
| `DATE_SUB(CURDATE(), INTERVAL 7 DAY)` | `CURRENT_DATE - INTERVAL '7 days'` |
| `DATE_FORMAT(d,'%Y-%m')` | `to_char(d,'YYYY-MM')` |
| `NOW()` | `now()` |

#### 4.1.5 ID 与序列（P0-6）

- 种子数据保留显式 id（region 1..4、rep 1..13、product 1..20）。
- 插入后必须推进序列，否则首次注册/新增会主键冲突：

```sql
SELECT setval(pg_get_serial_sequence('sales.sales_region','id'),
              COALESCE((SELECT MAX(id) FROM sales.sales_region), 1));
SELECT setval(pg_get_serial_sequence('sales.product','id'),
              COALESCE((SELECT MAX(id) FROM sales.product), 1));
SELECT setval(pg_get_serial_sequence('public.sys_user','id'),
              COALESCE((SELECT MAX(id) FROM public.sys_user), 1));
```

- `sales.sales_rep` 的主键是 `user_id`（来自 `sys_user`），没有独立序列，不需要 `setval`。

- `sys_user.id` 与旧 `rep_id` 的对齐策略见 4.3.2；订单表不重写 `rep_id` 的前提是“销售用户的 `sys_user.id` = 旧 rep id”。

#### 4.1.6 原生 SQL 改写（两条，不是一条）

`SalesOrderRepository` 有两处原生 SQL：

```sql
-- 1) findMonthlyTrend（全员/大区）
SELECT to_char(order_date, 'YYYY-MM') AS month,
       SUM(amount) AS total,
       COUNT(*) AS order_count
FROM sales.sales_order
WHERE status = 'COMPLETED'
  AND (CAST(:regionId AS BIGINT) IS NULL OR region_id = :regionId)
  AND order_date BETWEEN :start AND :end
GROUP BY month
ORDER BY month;

-- 2) findMonthlyTrendByRep（本人）
SELECT to_char(order_date, 'YYYY-MM') AS month,
       SUM(amount) AS total,
       COUNT(*) AS order_count
FROM sales.sales_order
WHERE status = 'COMPLETED'
  AND rep_id = :repId
  AND order_date BETWEEN :start AND :end
GROUP BY month
ORDER BY month;
```

注意：PG 对 `:regionId IS NULL` 无法推断类型，必须显式 `CAST(:regionId AS BIGINT)`；两条都必须改，漏一条会让 SALES_REP 的趋势查询 500。

#### 4.1.7 种子数据（幂等）

- 69 条订单的日期表达式全部改为 `CURRENT_DATE - INTERVAL 'n days'`。
- region / rep / product 用 `ON CONFLICT (id) DO NOTHING`；订单用 `ON CONFLICT (order_no) DO NOTHING`。
- `pending_promotion` 的 `0/1` 改为 `FALSE/TRUE`。
- 保留 4 类预埋异常（华北区骤降、SKU-8821 零销售、张磊断崖、王芳退单）。
- 连续启动两次，行数不增加；`setval` 在种子后执行。

#### 4.1.8 初始化策略：Flyway

- 使用 Flyway，`spring.jpa.hibernate.ddl-auto=validate`，不再使用 `ddl-auto=update` + `spring.sql.init`。
- `src/main/resources/db/migration/`：
  - `V1__baseline.sql`：三个 schema、`vector` 扩展、`kb_*`、`sys_user`、`sales_*`、`conversation.*`、HNSW/GIN 索引、`content_tsv` 触发器。
  - `V2__sales_seed.sql`：销售种子 + `setval`。
  - `V3__rag_seed.sql`：知识库/权限/评估种子（改为幂等）。
  - `V4__conversation_migrate.sql`：旧 `kb_chat_session` / `kb_chat_message` → 新表。
- 旧 `rag-kb/schema.sql`、`data.sql` 仅作参考，不再被应用执行；内容迁入 Flyway 脚本并保证幂等。
- `CREATE EXTENSION vector` 若权限不足，作为运维前置步骤，脚本中用 `IF NOT EXISTS` 兜底。

#### 4.1.9 迁移校验

1. 行数：region 4、rep 13、product 20、order 69（或真实数据按源库 count）。
2. 金额：`SUM(amount)`、`SUM(profit)` 与 MySQL 一致（容差 0）。
3. 聚合：同一组参数下 Top10 销售员、大区排名、近 6 个月趋势完全一致。
4. 序列：插入一条临时用户/订单后不冲突，回滚。
5. 应用层：249 个销售测试（改造后）通过；新增 `@DataJpaTest` 连 PG；种子脚本执行两次幂等。

### 4.2 AI 框架：LangChain4j → Spring AI 1.1.8

#### 4.2.1 版本与 API 基线

- `spring-ai-bom:1.1.8`，starter：`spring-ai-starter-model-openai`。
- 使用 `ChatClient`、`ChatModel`、`EmbeddingModel`、`@Tool`、`@ToolParam`、`ToolContext`、`ChatMemoryRepository`、`MessageChatMemoryAdvisor`、`entity()`。
- **不引入** `spring-ai-starter-vector-store-pgvector`：rag-kb 使用 Hibernate 原生 `vector(1024)` + 自定义检索，不使用 `VectorStore`。

#### 4.2.2 API 映射（LangChain4j → Spring AI 1.1.8）

| LangChain4j | Spring AI 1.1.8 |
| --- | --- |
| `@Tool`（`dev.langchain4j.agent.tool`） | `@Tool`（`org.springframework.ai.tool.annotation`） |
| `@P` | `@ToolParam` |
| `AiServices.builder(X.class).tools(...)` | `ChatClient.builder(model).defaultTools(...)` |
| `@SystemMessage` 接口方法 | `.system(s -> s.text(TEMPLATE).param("today", ...))` |
| `TokenStream.onPartialResponse` | `chatClient.prompt().stream().content()` → `Flux<String>` |
| `MessageWindowChatMemory` + `ChatMemoryStore` | `MessageWindowChatMemory` + **`ChatMemoryRepository`** |
| `@MemoryId` | 每次请求传 `ChatMemory.CONVERSATION_ID` |
| `ToolProvider` 包装执行 | `ToolCallback` 装饰器 / `ChatClient.tools(...)` |

> **注意**：Spring AI 没有 `ChatMemoryStore` 接口，该名称属于 LangChain4j。自定义存储应实现 `ChatMemoryRepository`。

#### 4.2.3 工具迁移（5 个类 / 12 个方法）

| 类 | 方法数 | 需要用户身份 |
| --- | --- | --- |
| `SalesQueryTool` | 1 | 是 |
| `SalesSummaryTool` | 4 | 是 |
| `SalesTrendTool` | 3 | 是 |
| `ChartGeneratorTool` | 3 | 是 |
| `AnomalyDetectionTool` | 1 | 是 |

- 注解改为 `@Tool(description = ...)`，参数改为 `@ToolParam(description = ...)`。
- 所有工具方法**增加 `ToolContext context` 参数**（由 Spring AI 注入，不进入 JSON Schema）。
- 参数类型保持 `String` / `Long` / `int`；若 1.1.8 对原始类型 schema 生成有问题，统一改包装类型 `Integer`。
- **方法体不能“不动”**：工具入口解析 `SalesPrincipal`，并把 principal 显式传给 `SalesQueryService`（见 4.2.4）。

#### 4.2.4 权限传递：显式 `SalesPrincipal`

```java
public record SalesPrincipal(Long userId, Long repId, Long regionId, String role) {
    public String cacheKey() { return role + ":" + userId + ":" + repId + ":" + regionId; }
}
```

- HTTP 层：`LoginUser` 从 Sa-Token 会话构造 `SalesPrincipal`，放入 `ToolContext`（`Map.of("principal", principal, "eventSink", sink)`）。
- 工具层：

```java
@Tool(description = "计算销售员业绩排名……")
public String getTopReps(
    @ToolParam(description = "开始日期") String startDate,
    @ToolParam(description = "结束日期") String endDate,
    @ToolParam(description = "大区名称") String regionName,
    @ToolParam(description = "返回数量") int topN,
    ToolContext context) {
    SalesPrincipal principal = (SalesPrincipal) context.getContext().get("principal");
    return queryService.getTopReps(principal, startDate, endDate, regionName, topN);
}
```

- `SalesQueryService` 的查询方法全部改为接收 `SalesPrincipal`（或 `SalesScope`），**不再读 `UserContext`**。
- fail-closed 规则保留：
  - `principal == null` → 拒绝；
  - 未知角色 → 拒绝；
  - SALES_REP 的 `repId == null` → 拒绝；
  - SALES_MANAGER 的 `regionId == null` → 拒绝；
  - SALES_DIRECTOR 不限定；ADMIN 映射为全量（见 4.3.4）。
- `@Cacheable` 的 key 改为 `#principal.cacheKey() + ...`，不再调用 `userCacheKey()`。
- 删除：`SalesAgent` 接口、`SalesAgentConfig`、`PermissionAwareToolProvider`、`MysqlChatMemoryStore`、`PermissionContextService` 的 `u{userId}:sessionId` 解析逻辑。
- HTTP 层 `UserContext` 可保留（ThreadLocal），但**只服务于 Controller 层**，不进入工具/service。

#### 4.2.5 会话记忆

采用 Spring AI 内置 JDBC 记忆仓库 + `MessageChatMemoryAdvisor`：

```java
@Bean
ChatMemory chatMemory(ChatMemoryRepository repository) {
    return MessageWindowChatMemory.builder()
            .chatMemoryRepository(repository)
            .maxMessages(20)
            .build();
}

@Bean
ChatClient docChatClient(ChatModel model, ChatMemory memory) {
    return ChatClient.builder(model)
            .defaultAdvisors(MessageChatMemoryAdvisor.builder(memory).build())
            .build();
}

@Bean
ChatClient dataChatClient(ChatModel model, ChatMemory memory) {
    return ChatClient.builder(model)
            .defaultTools(...12 个工具对象...)
            .defaultAdvisors(MessageChatMemoryAdvisor.builder(memory).build())
            .build();
}
```

调用侧必须传会话 ID：

```java
chatClient.prompt()
    .system(sp -> sp.text(systemPrompt).param("today", LocalDate.now().toString()))
    .user(question)
    .toolContext(Map.of("principal", principal, "eventSink", sink))
    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
    .stream().content();
```

- `ChatMemory.CONVERSATION_ID` **必填**；缺失会抛 `IllegalArgumentException`。
- **不能**把带记忆 Advisor 的 `ChatClient` 用在不传会话 ID 的 RAG 调用上；因此拆 `docChatClient` / `dataChatClient`。
- 记忆仓库：`spring-ai-starter-model-chat-memory-repository-jdbc`，PostgreSQL 方言自动识别；`spring.ai.chat.memory.repository.jdbc.initialize-schema=always`（或 Flyway 建表后设 `never`）。
- 记忆上限 20 条；`conversationId` 使用服务端生成的 UUID。
- **限制（必须写进验收）**：Spring AI 1.1.x 的 Advisor 不保存工具调用中间消息（`ToolResponseMessage`），销售多轮依赖工具原始结果时可能退化；验收用“连续追问”覆盖，必要时在提示词中要求模型重新调工具。
- DOC 模式也挂记忆 Advisor，实现多轮；RAG 的检索上下文仍按当前问题构建。

#### 4.2.6 流式、状态与图表事件

统一采用 **MVC `SseEmitter` + 专用线程池**（与 rag-kb 现状一致），不引入 WebFlux 作为控制器栈。

事件序列：

```
event: meta    data: {"conversationId":"...","mode":"DOC"}
event: status  data: {"type":"RETRIEVING|ANALYZING|GENERATING"}
event: token   data: "文本片段"
event: sources data: [{"docId":1,"docName":"员工手册","pageNum":3,"score":0.82}]
event: chart   data: {"title":{...},"series":[...]}
event: done    data: {"latencyMs":1234,"messageId":42}
event: error   data: {"code":500,"message":"..."}
```

实现要点：

1. **状态事件**：
   - DOC：检索前 `RETRIEVING`，开始生成 `GENERATING`。
   - DATA：开始 `ANALYZING`，首个 token `GENERATING`。
2. **工具状态**：用 `ToolCallback` 装饰器（`EmittingToolCallback`）在调用每个工具前向 `eventSink` 写 `ANALYZING`，这样不依赖 `.content()` 是否暴露工具事件。
3. **图表事件**：`ChartGeneratorTool` 不再返回 `CHART_JSON:` 字符串；`ChartCapturingToolCallback` 在工具执行时：
   - 取得 ECharts option；
   - 通过 `eventSink` 发 `chart` 事件；
   - 返回一句简短文本给模型（例如“已生成图表，请用一句话说明”），避免模型改写 JSON。
4. **断连**：`SseEmitter` 超时 120s；`onCompletion/onTimeout/onError` 取消订阅并清理线程池任务。
5. **线程**：工具是阻塞 JDBC，必须跑在专用 `ExecutorService`（不要占用 Tomcat 请求线程，也不要在 Reactor 事件循环里阻塞）。
6. `.stream().content()` 只出文本；状态/图表事件全部由装饰器与编排器产生，**不依赖**模型输出格式。

#### 4.2.7 结构化输出（可选）

- `entity()` 仅用于同步场景（如诊断报告 `DiagnosisReport`、图表配置校验），**不是**流式图表事件方案。
- 本项目不强制使用；如启用，放在 P5 可选项，不阻塞主链路。

#### 4.2.8 依赖与配置

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.11</version>
</parent>

<properties>
    <java.version>21</java.version>
    <spring-ai.version>1.1.8</spring-ai.version>
</properties>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>${spring-ai.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-model-openai</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-model-chat-memory-repository-jdbc</artifactId>
    </dependency>
</dependencies>
```

```yaml
spring:
  ai:
    openai:
      base-url: https://dashscope.aliyuncs.com/compatible-mode
      api-key: ${QIANWEN_API_KEY}
      chat:
        options:
          model: qwen3.7-max
          temperature: 0.1
          max-tokens: 2048
      embedding:
        options:
          model: text-embedding-v4
    chat:
      memory:
        repository:
          jdbc:
            initialize-schema: always
```

### 4.3 鉴权与用户统一

#### 4.3.1 统一用户表（ALTER，不是 CREATE）

`sys_user` 已由 `SysUser` 实体创建，v1.1 的 `CREATE TABLE` 会冲突。迁移脚本：

```sql
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS display_name VARCHAR(50);
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS region_id BIGINT;
ALTER TABLE public.sys_user ALTER COLUMN department_id DROP NOT NULL;
UPDATE public.sys_user SET display_name = username WHERE display_name IS NULL;
ALTER TABLE public.sys_user ALTER COLUMN display_name SET NOT NULL;
```

最终结构：

```sql
CREATE TABLE public.sys_user (
  id            BIGSERIAL PRIMARY KEY,
  username      VARCHAR(50)  NOT NULL UNIQUE,
  password_hash VARCHAR(100) NOT NULL,
  display_name  VARCHAR(50)  NOT NULL,
  role          VARCHAR(20)  NOT NULL,   -- ADMIN/MEMBER/SALES_REP/SALES_MANAGER/SALES_DIRECTOR
  department_id VARCHAR(50),
  region_id     BIGINT,
  created_at    TIMESTAMP NOT NULL DEFAULT now(),
  updated_at    TIMESTAMP NOT NULL DEFAULT now()
);
```

#### 4.3.2 销售档案与 ID 对齐

```sql
CREATE TABLE sales.sales_rep (
  user_id BIGINT PRIMARY KEY REFERENCES public.sys_user(id),
  name    VARCHAR(50) NOT NULL,
  region_id BIGINT NOT NULL,
  email   VARCHAR(100),
  pending_promotion BOOLEAN NOT NULL DEFAULT FALSE
);
```

- **demo / 种子数据**：销售用户 `sys_user.id` 直接使用旧 `rep_id`（1..13），订单表 `rep_id` 不改写。
- **KB demo 用户**：`hr001/tech001/admin` 写入 `sys_user`，使用 1001/1002/1003（避开 1..13），并把 `kb_knowledge_base.created_by`、`kb_permission.granted_by` 等引用从 1/2/3 改为 1001/1002/1003。
- **已有注册用户**：若 `sys_user` 中已有 id 落在 1..13，必须先迁移到 >= 2000 并修复引用，或中止迁移。
- 迁移完成后统一 `setval`（见 4.1.5）。
- 删除 `sales_rep.role` / `sales_rep.username` / `sales_rep.password_hash`，角色以 `sys_user.role` 为唯一来源。

#### 4.3.3 统一登录/注册

- 唯一登录：`POST /api/v1/auth/login`，body `{username, password}`；删除 `repId` 登录与 `/auth/login-by-username`。
- 注册：`POST /api/v1/auth/register`，body `{username, password, confirmPassword, displayName, role, departmentId?, regionId?}`。
  - `MEMBER` 必须带 `departmentId`（HR/TECH/ALL）；
  - `SALES_REP` 必须带 `regionId`；
  - 申请 `SALES_MANAGER` / `SALES_DIRECTOR` → 自动降为 `SALES_REP` 并置 `pending_promotion=true`；
  - KB 侧注册只允许 `MEMBER`，不允许自助申请 `ADMIN`。
- 登录响应：

```json
{
  "token": "...",
  "user": {
    "userId": 1,
    "username": "liming",
    "displayName": "李明",
    "role": "SALES_MANAGER",
    "departmentId": null,
    "regionId": 1,
    "repId": 1
  }
}
```

- `/api/v1/auth/me` 返回同一结构；`/logout` 调 `StpUtil.logout()`。
- **demo 账号必须入库**：`hr001/tech001/admin`（demo123）和销售演示账号（demo123）在 Flyway/V5 seed 中写入 `sys_user`，删除 `AuthController` 里的硬编码 Map 和 `DemoAccountInitializer` 的逐条补写逻辑。

#### 4.3.4 角色到数据范围（`PermissionScopeResolver`）

| 角色 | 知识库 | 销售数据 |
| --- | --- | --- |
| ADMIN | 全部 | 全公司（映射为 director scope） |
| MEMBER | 按 ACL / 公开库 | 拒绝 |
| SALES_REP | 拒绝 | 仅本人 |
| SALES_MANAGER | 拒绝 | 本大区 |
| SALES_DIRECTOR | 拒绝 | 全公司 |

- 返回类型化 scope：`KnowledgeScope` / `SalesScope`，避免 service 读静态上下文。
- `ADMIN` 必须在 `SalesScope` 分支中显式映射为“全公司”，不能走 `SalesQueryService` 的未知角色拒绝分支。
- 统一对话页按角色隐藏模式：MEMBER 只显示“文档问答”，SALES_* 只显示“数据问数”，ADMIN 两者都显示。

### 4.4 会话与消息统一

#### 4.4.1 Schema

```sql
CREATE SCHEMA IF NOT EXISTS conversation;

CREATE TABLE conversation.chat_conversation (
  id             UUID PRIMARY KEY,
  user_id        BIGINT NOT NULL REFERENCES public.sys_user(id),
  mode           VARCHAR(10) NOT NULL,      -- DOC / DATA
  title          VARCHAR(200),
  kb_ids         JSONB,                     -- DOC 模式的知识库列表
  message_count  INT NOT NULL DEFAULT 0,
  created_at     TIMESTAMP NOT NULL DEFAULT now(),
  last_active_at TIMESTAMP NOT NULL DEFAULT now(),
  is_deleted     BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE conversation.chat_message (
  id              BIGSERIAL PRIMARY KEY,
  conversation_id UUID NOT NULL REFERENCES conversation.chat_conversation(id),
  role            VARCHAR(20) NOT NULL,     -- USER / ASSISTANT
  content         TEXT NOT NULL,
  sources         JSONB,
  chart           JSONB,
  latency_ms      INT,
  token_count     INT,
  feedback        SMALLINT,
  created_at      TIMESTAMP NOT NULL DEFAULT now()
);

CREATE INDEX idx_conv_user ON conversation.chat_conversation (user_id, last_active_at DESC);
CREATE INDEX idx_msg_conv  ON conversation.chat_message (conversation_id, created_at);
```

- 记忆表由 Spring AI 的 `JdbcChatMemoryRepository` 创建（`SPRING_AI_CHAT_MEMORY`），**不要**把 system/tool 消息塞进 `chat_message`。
- `chat_message` 只做 UI 历史，由 `ConversationService` 单方写入；记忆由 Advisor 单方写入，避免双写。
- 会话归属：所有查询/续写强制 `user_id = 当前用户`；`getOrCreateSession` 改为 `getOwnedConversation`。

#### 4.4.2 模式

- `DOC`：知识库问答，`kbIds` 必填；检索 + 引用；可多轮（记忆 Advisor）。
- `DATA`：销售问数，工具调用；可多轮；图表事件。
- 同一会话不允许中途改 `mode`；切换模式创建新会话（或前端显式确认后新建）。

#### 4.4.3 历史迁移

- `kb_chat_session` → `conversation.chat_conversation`：`id::uuid`、`user_id`、`mode='DOC'`、`kb_ids`、`title`、`message_count`、`created_at`、`last_active_at`、`is_deleted`。
- `user_id` 映射：旧 KB demo 用户 1/2/3 → 新 1001/1002/1003；其余用户 id 保持不变（迁移前先按 4.3.2 完成 `sys_user` 映射）。
- `kb_chat_message` → `conversation.chat_message`：`session_id::uuid`、`role`、`content`、`sources`、`latency_ms`、`feedback`、`created_at`。
- 校验 UUID 合法性；非法 id 记录到异常表，人工处理。
- 销售侧历史只在 localStorage，**不迁移**；发布说明注明。
- 旧表保留只读一个版本，确认后再 drop。

### 4.5 前端合并

#### 4.5.1 API 客户端

```
src/api/client.ts        # 单 axios 实例：baseURL /api/v1，Bearer，401 统一跳登录
src/api/auth.ts          # 单登录/注册/me/logout
src/api/conversation.ts  # 会话列表、消息、反馈
src/api/knowledge.ts     # 知识库、文档、评估
src/api/analysis.ts      # 指标、图表、预警、快捷问题
src/api/stream.ts        # 统一 SSE：POST {mode, conversationId, question, kbIds}
```

- 只保留 `token` 一个 key；删除 `sa-token`、`sales-user`、`sales-chat-sessions:*`（首次启动清理）。
- 401 统一跳 `/login`；403 提示无权限；错误结构统一（见 4.5.4）。
- SSE 用 `fetch` + `ReadableStream`（POST + Bearer，`EventSource` 不可用）。

#### 4.5.2 页面与路由

| 路由 | 页面 | 说明 |
| --- | --- | --- |
| `/login` | 登录 | 单表单，去掉双 Tab；demo 账号提示 |
| `/chat` | 统一对话 | 顶部模式切换；左侧统一会话列表 |
| `/kb`、`/kb/:id/documents` | 知识库 | ADMIN / 有 WRITE 权限可见 |
| `/eval` | 检索评估 | ADMIN / 有权限可见 |
| `/stats` | RAG 统计 | 原 `/dashboard` 的 Token 统计迁到这里 |
| `/dashboard` | 销售指标 | 销售额、订单量、客单价、毛利率、退货率、目标达成率 |
| `/analysis` | 分析明细 | 排名、趋势、预警列表 |

- `/sales` 旧路由重定向到 `/chat?mode=DATA` 或 `/analysis`
- 守卫按 `user.role`，不再按 token 来源。
- 菜单按角色渲染。

#### 4.5.3 统一 SSE 协议

与 4.2.6 一致：`meta / status / token / sources / chart / done / error`。
前端只实现一套解析器，按事件名分发；不再解析 `CHART_JSON:`。

#### 4.5.4 错误契约

统一为：

```json
{ "code": 401, "message": "未登录", "data": null }
```

- HTTP 状态码与 body `code` 同源；SSE `error` 事件复用该结构。
- 后端只保留一个 `GlobalExceptionHandler`；Sa-Token 的 401 也走它，不再返回裸 JSON。

### 4.6 配置合并

```yaml
server:
  port: 8080

spring:
  application:
    name: platform
  main:
    web-application-type: servlet
  datasource:
    url: jdbc:postgresql://localhost:5432/platform
    username: postgres
    password: ${DB_PASSWORD}
  jpa:
    hibernate.ddl-auto: validate
    properties:
      hibernate.default_schema: public
  flyway:
    enabled: true
    locations: classpath:db/migration
  data:
    redis:
      host: localhost
      port: 6379
      database: 0
  ai:
    openai:
      base-url: https://dashscope.aliyuncs.com/compatible-mode
      api-key: ${QIANWEN_API_KEY}
      chat.options: { model: qwen3.7-max, temperature: 0.1, max-tokens: 2048 }
      embedding.options: { model: text-embedding-v4 }
    chat:
      memory.repository.jdbc.initialize-schema: always

sa-token:
  token-name: Authorization
  token-prefix: Bearer
  timeout: 86400
  is-concurrent: true
  is-share: false

minio:
  endpoint: http://localhost:9000
  access-key: minioadmin
  secret-key: minioadmin123
  bucket: rag-documents

reranker:
  endpoint: https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank
  api-key: ${QIANWEN_API_KEY}
  model: gte-rerank-v2
  timeout-ms: 800
  top-n: 5

rag:
  chunk: { size: 512, overlap: 64 }
  retrieval:
    vector-top-k: 20
    fulltext-top-k: 20
    return-top-n: 5
    min-score: 0.5
  context.max-tokens: 3000
```

- 不再有 `spring.sql.init` / `ddl-auto: update`。
- 一个 `RedisConfig`，一个缓存管理器；缓存 key 显式带 `principal.cacheKey()`。
- Redis key 规范：`rag:*`、`sales:*`、`conv:*`。

---

## 5. 数据迁移步骤

1. **冻结与备份**：停止两个旧服务写流量；备份 `ragkb` 与 MySQL。
2. **建新库**：`CREATE DATABASE platform;`，执行 `CREATE EXTENSION vector;`。`ragkb` 原库保持只读，作为回滚源（不 rename）。
3. **Flyway V1**：建三个 schema 和全部表/索引/触发器。
4. **导入 rag-kb 数据**：`pg_dump --data-only ragkb` → `psql platform`；导入 `kb_*` 与 `sys_user`；按 4.3.1 补 `display_name`/`region_id`。
5. **迁移 MySQL**：pgloader/CSV → `sales` staging；按 4.1.4 转换类型；按 4.3.2 建立 `sys_user` 与 `sales_rep`；保留订单 `rep_id`。
6. **Flyway V2~V4**：销售/知识库种子、`setval`、会话迁移（4.4.3）。
7. **校验**：4.1.9 五项 + 7.3 聚合比对；种子连续执行两次幂等。
8. **切换**：启动 `platform-server`，前端指向 8080；旧服务只读保留一周。

---

## 6. 实施阶段与门禁

| 阶段 | 内容 | 完成标准（门禁） |
| --- | --- | --- |
| P0 版本基线与 spike | 锁定 Boot 3.5.11 + AI 1.1.8；最小样例：一次流式 + 一次工具调用 + 一次记忆多轮 + SseEmitter 事件 | 样例可流式输出并完成工具调用；DashScope 的 streaming tool_calls 实测通过；记忆连续两轮生效；`mvn dependency:tree` 无 LangChain4j |
| P1 空壳合仓 | 单 `PlatformApplication`、单 `application.yml`、只保留 health；合并 Bean/Config/拦截器；不迁业务 | 单进程启动；`/actuator/health` 200；无 Bean 冲突/Ambiguous mapping；旧服务仍可运行 |
| P2 数据迁移 | Flyway、PG、`ragkb`/MySQL 迁移、ID/序列/索引/布尔/两条原生 SQL、种子幂等 | 4.1.9 五项通过；连续启动两次数据不重复；应用连 PG 启动 |
| P3 鉴权与用户 | 单 `AuthController`、`sys_user`、`LoginUser`、`PermissionScopeResolver`、4 角色矩阵 | 4 类角色登录/注册/降级/`/me`；权限矩阵测试全绿；跨用户访问 403 |
| P4 会话与记忆 | `conversation` schema、历史/记忆分表、归属校验、`ChatMemoryRepository` + Advisor、旧 KB 会话迁移 | 两模式各连续追问 3 轮；历史/记忆不重复；旧会话可读；跨用户会话 403 |
| P5 工具/流式/图表 | 12 个工具迁移、`SalesPrincipal`/`ToolContext`、`status`/`chart` 事件、两个 `ChatClient` | 12 工具回归；SSE 事件顺序正确；图表事件正确；RAG 165 测试 + 评估基线不下降 |
| P6 前端合并 | 单 client/store/login/SSE 解析、路由 IA、错误契约、角色守卫 | `vitest` 通过；4 角色路由矩阵；两模式 e2e 手测通过 |
| P7 清理 | 删除 LangChain4j/MySQL/旧表/旧配置/旧 Token；更新文档 | `dependency:tree` 无 `dev.langchain4j:*` 与 `mysql:*`；全量测试；启动无警告；文档同步 |
| P8（可选） | Boot 4 + Spring AI 2.x / Session Memory | 单独立项；不在本次门禁内 |

每阶段可独立提交、独立回滚；未通过门禁不得进入下一阶段。

---

## 7. 测试与验收

### 7.1 功能验收

- 知识库：上传 PDF/DOCX/MD/TXT → 索引完成 → 提问 → 返回带引用回答；连续追问 3 轮。
- 数据问数：四类角色分别提问“本月销售额”“本大区 Top5”“全公司趋势”，结果与权限一致；连续追问 3 轮。
- 图表：趋势/柱状/饼图通过 `chart` 事件返回，前端 ECharts 正确渲染。
- 预警：四类预埋异常均能被检出。
- 会话：同一账号两种模式的会话都出现在同一列表；切换后可继续多轮；跨用户不可见。

### 7.2 权限矩阵（门禁）

| 接口 | ADMIN | MEMBER | SALES_REP | SALES_MANAGER | SALES_DIRECTOR |
| --- | --- | --- | --- | --- | --- |
| 知识库列表 | 全部 | 按 ACL | 拒绝 | 拒绝 | 拒绝 |
| 上传文档 | 允许 | 需 WRITE | 拒绝 | 拒绝 | 拒绝 |
| 文档问答 | 允许 | 允许 | 拒绝 | 拒绝 | 拒绝 |
| 指标查询 | 全公司 | 拒绝 | 仅本人 | 本大区 | 全公司 |
| 越权 repId 查询 | — | — | 忽略入参 | 拒绝跨区 | 允许 |
| 会话列表/消息 | 本人 | 本人 | 本人 | 本人 | 本人 |

### 7.3 数据一致性

- 行数、金额、Top10、大区排名、近 6 个月趋势与 MySQL 版完全一致。
- 订单归属：每个 rep 的订单数与迁移前一致。
- 序列：插入临时用户/订单不冲突。
- 种子幂等：连续执行两次，行数不增加。

### 7.4 非功能验收

- 启动时间、内存占用不高于合并前两服务之和。
- 单次文档问答首 token 延迟不高于迁移前基线。
- RAG 评估：HitRate / MRR 不低于迁移前基线（同一评估集跑两遍）。
- SSE：断连 5s 内释放线程；120s 超时返回 `error`。

### 7.5 静态检查

- `mvn dependency:tree` 中不存在 `dev.langchain4j:*` 与 `mysql:*`。
- 配置文件只有一个 `application.yml`，无 `sales-agent` / `rag-kb` 双份配置。
- 不存在两个同名 Spring 组件；`spring.main.allow-bean-definition-overriding` 未开启。

### 7.6 测试基线

| 项 | 当前 | 目标 |
| --- | --- | --- |
| 销售 `@Test` | 249 | 改造后全绿；新增 Principal/权限测试 |
| rag-kb `@Test` | 165 | 全绿；AI 1.1.8 回归 |
| 前端 vitest | 1 个文件 | 保留并补 SSE/store 测试 |
| 新增 | — | `@DataJpaTest`（PG）、迁移校验 SQL、SSE 契约测试 |

---

## 8. 回滚策略

- 保留原仓库两个分支 tag（`pre-merge`），任一阶段失败可回到旧服务。
- 数据迁移只新增 `platform`，不删除 MySQL；`ragkb` 保留备份，确认稳定一周后再下线。
- 前端保留旧构建产物一个版本，线上可快速回切。
- P8（Boot 4 / AI 2.x）独立分支，不阻塞 v1.2。

---

## 9. 决策与开放问题（已关闭）

| 问题 | 决策 |
| --- | --- |
| 是否升级 Spring AI 2.0 / 2.1 | 否；锁定 1.1.8，P8 可选 |
| `kb_chat_session` 历史迁移范围 | demo 全量迁移；真实数据 > 10 万条时迁最近 90 天 |
| 销售 localStorage 历史 | 不迁移；发布说明注明 |
| 是否统一 `ApiResponse` | 是；`{code,message,data}`，4.5.4 |
| `/dashboard` 与 `/analysis` | 分开；RAG 统计迁 `/stats` |
| 评估页 | 保留独立菜单 |
| DOC 模式是否多轮 | 是；挂记忆 Advisor |
| ADMIN 能否看销售全量 | 是；映射为 director scope |
| 旧 `repId` 登录 | 删除；统一用户名登录 |
| demo 账号 | 入库 seed，删除硬编码 |

---

## 10. 与论文的对应关系

| 论文章节 | 可写内容 |
| --- | --- |
| 需求分析 | 四类角色、两类问答场景、六项指标 |
| 系统设计 | 单后端模块化架构、两库合一、统一会话模型 |
| 详细设计 | Spring AI 1.1.8 工具调用与 RAG 链路、`ToolContext` + `SalesPrincipal` 权限传递、统一 SSE 事件 |
| 系统实现 | 数据迁移与方言适配、ID/序列/用户合并、Flyway |
| 系统测试 | 数据一致性校验、权限矩阵、检索指标对比、SSE 契约 |
| 总结 | 从双服务原型到模块化单体的重构过程与取舍；**不盲目追新版本，优先控制迁移风险** |

---

## 附录 A：v1.1 → v1.2 变更对照

| 评审问题 | v1.2 位置 |
| --- | --- |
| 版本基座矛盾（P0-1） | 1.4、4.2.8 |
| 依赖坐标错误（P0-2） | 4.2.8 |
| Bean / 路由冲突（P0-3） | 3.2、3.3 |
| 记忆 API 错误（P0-4） | 4.2.5、4.4 |
| ToolContext / ThreadLocal（P0-5） | 4.2.4、4.3.4 |
| 数据迁移细节（P0-6） | 4.1、5 |
| 用户/登录统一（P0-7） | 4.3 |
| SSE 实现路径（P1） | 4.2.6、4.5.3 |
| 会话表职责（P1） | 4.4.1 |
| schema 数量（P1） | 4.1.1、4.4.1 |
| 权限矩阵（P1） | 4.3.4、7.2 |
| 错误契约（P1） | 4.5.4 |
| 路由 IA（P1） | 4.5.2 |
| Redis 缓存（P1） | 4.6 |
| 初始化策略（P1） | 4.1.8 |
| 阶段顺序（P1） | 6 |

## 附录 B：合仓冲突清单（施工时逐项打勾）

- [ ] `AuthController`：合并为一个，路径 `/api/v1/auth/**`
- [ ] `RegisterRateLimiter`：只保留一个 Bean
- [ ] `GlobalExceptionHandler`：只保留一个，统一 `ApiResponse`
- [ ] `WebMvcConfig`：只保留一个，合并 `SaInterceptor` + `LoginUser` 拦截器
- [ ] `RedisConfig`：只保留一个 `redisTemplate` + 一个 `cacheManager`
- [ ] `SaServletFilter`：删除，避免与 `SaInterceptor` 双检
- [ ] `ChatRequest` / `ChatResponse` / `UserContext` / `PasswordEncoder`：重命名或移入域包
- [ ] `spring.main.allow-bean-definition-overriding=false`
- [ ] 单 `PlatformApplication`，扫描 `com.jiangwei.platform.**`
- [ ] 单 `application.yml`
- [ ] 单 `ChatClient` 工厂：`docChatClient` / `dataChatClient`
- [ ] 单 `AuthController` 的 demo 账号来自数据库
