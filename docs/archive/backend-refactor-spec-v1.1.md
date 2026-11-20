# 后端架构重构技术规格说明（Spec）

> 版本：v1.1  
> 范围：`rag-kb`（Spring AI 2.0 + PostgreSQL）与 `sales-agent`（LangChain4j + MySQL）合并为单一后端，并同步合并前端两个对话入口。  
> 状态：待评审

---

## 1. 背景与目标

### 1.1 现状

| 维度 | rag-kb | sales-agent |
| --- | --- | --- |
| 进程/端口 | 独立服务，8080 | 独立服务，8087 |
| 技术栈 | Java 21 + Spring Boot 3.5 + Spring AI 2.0 | Java 21 + Spring Boot 3.5 + LangChain4j 1.12.1 |
| 数据库 | PostgreSQL 16 + pgvector（`ragkb`） | MySQL 8（`sales_agent`） |
| 缓存 | Redis db1 | Redis db0 |
| 鉴权 | Sa-Token，`Authorization: Bearer` | Sa-Token，`sa-token` 头 |
| 用户 | `sys_user`（ADMIN / MEMBER + departmentId） | `sa_sales_rep`（SALES_REP / MANAGER / DIRECTOR + regionId） |
| 会话 | 服务端表 `kb_chat_session` / `kb_chat_message` | 仅前端 localStorage，服务端只存记忆 JSON |
| 前端 | `/chat`、`/kb`、`/eval`、`/dashboard` | `/sales` |

前端通过 Vite 代理按路径分流：`/api/** → 8080`，`/auth/**`、`/agent/** → 8087`；两套 Token、两套 401 处理、两套 SSE 解析、两套路由守卫。

### 1.2 本次重构目标

1. **两个后端合并为一个**：单进程、单端口、单数据库、单 Redis、单鉴权。
2. **LangChain4j 全部替换为 Spring AI**：只保留一个 AI 框架、一套模型配置。
3. **MySQL 全部迁移到 PostgreSQL**：只保留一个数据库实例。
4. **两个 AI 对话窗口合并为一个**：一套登录、一套会话列表、一个对话页，用“文档问答 / 数据问数”两种模式区分。

### 1.3 非目标

- 不引入微服务、网关、服务注册发现。
- 不做多租户、不做计费。
- 不重写检索算法（混合检索、RRF、HyDE、精排逻辑保持不变）。
- 不更换模型供应商（仍为 DashScope OpenAI 兼容接口）。

---

## 2. 总体方案评估

### 2.1 方案对比

| 方案 | 说明 | 结论 |
| --- | --- | --- |
| A. 保持双后端，加 BFF 网关 | 对外一个域名，内部仍两套服务、两套库 | 不解决重复代码与双框架问题，论文仍是“两个系统”，否决 |
| B. 合并为模块化单体（推荐） | 单 Spring Boot 应用，按业务域分包；单 PostgreSQL；单 Redis；单鉴权 | 收益最大，风险可控，论文叙事最清晰 |
| C. 直接拆微服务 | 拆分更细、独立部署 | 工作量翻倍，本科论文讲不清治理，否决 |

### 2.2 关键收益

- 消除重复：两套鉴权、两套异常处理、两套 Redis 配置、两套模型配置合并。
- 消除越权隐患：统一用户与权限模型，工具调用通过 `ToolContext` 显式传递身份，不再依赖 ThreadLocal 跨线程传递。
- 部署与演示成本降低：一个进程、一个库，答辩现场只需启动一次。
- 论文一致性：题目是“一个平台”，系统也是“一个后端”，避免“两个项目拼装”的质疑。

### 2.3 主要成本与风险

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| Spring AI 2.0 流式 + 工具调用行为差异 | 销售对话可能无法边调工具边流式输出 | 先做最小样例验证；2.0 的 `ToolCallback` 与流式已解耦，风险低于 1.x |
| MySQL → PG 方言差异 | 聚合结果偏差、原生 SQL 报错 | 逐条改写 + 迁移前后结果比对 |
| 会话模型合并 | RAG 历史会话、销售本地会话丢失 | 编写迁移脚本；旧表保留只读一个版本 |
| 权限回归 | 刚修复的销售越权再次出现 | 权限矩阵测试作为阶段门禁 |
| Spring AI 2.0 迁移成本 | `org.springframework.ai.chat.client.ChatClient` 等 API 与 1.x 不兼容 | P0 预研先完成 1.1.2 → 2.0 的 API 映射与最小样例 |
| 一次性大改 | 中途不可运行 | 严格分阶段，每阶段结束必须可启动、测试通过 |

**结论：可行，推荐采用方案 B，按第 6 章分阶段实施。**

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
                    └───┬───────────┬──────────┬───────────┘
                        │           │          │
              PostgreSQL(单实例)   Redis(db0)  MinIO
              public: 知识库表    前缀分区     rag-documents
              sales:  销售表
```

### 3.2 模块与包结构

```
com.jiangwei.platform
├─ PlatformApplication.java
├─ common/            # ApiResponse、全局异常、TraceFilter、Redis、Jackson、分页
├─ auth/              # SysUser、登录/注册、Sa-Token 配置、权限拦截、UserContext
├─ knowledge/         # 解析、分块、索引、检索、生成、引用、评估
│   ├─ controller/ service/ repository/ entity/ dto/
├─ analysis/          # 销售指标、工具、Agent 编排、图表、预警
│   ├─ controller/ service/ repository/ entity/ dto/ tool/
└─ conversation/      # 统一会话与消息（两种模式共用）
```

命名冲突处理：两侧共有 8 组同名类（`AuthController`、`ChatRequest`、`ChatResponse`、`UserContext`、`PasswordEncoder`、`RegisterRateLimiter`、`GlobalExceptionHandler`、`WebMvcConfig`、`RedisConfig`），按上述包隔离，保留各自语义，禁止强行合并。

### 3.3 统一接口前缀

| 原路径 | 新路径 |
| --- | --- |
| `/api/v1/kb/**` | `/api/v1/kb/**`（不变） |
| `/api/v1/chat/**` | `/api/v1/chat/**`（增加 `mode` 参数） |
| `/api/v1/eval/**`、`/api/v1/stats/**`、`/api/v1/feedback/**` | 不变 |
| `/auth/**` | `/api/v1/auth/**` |
| `/agent/**` | `/api/v1/analysis/agent/**` |
| `/test/tool/**` | `/api/v1/dev/tools/**`（`@Profile("dev")` 保留） |

---

## 4. 详细设计

### 4.1 数据库：MySQL → PostgreSQL

#### 4.1.1 Schema 划分

单实例 `platform` 库，两个 schema：

- `public`：现有知识库表（`kb_*`、`sys_user`），保持不动，避免改动大量 RAG 实体。
- `sales`：迁移后的销售表（`sales_*`），实体统一加 `@Table(schema = "sales")`。

理由：避免表名冲突、权限边界清晰、备份可按 schema 粒度执行。

#### 4.1.2 表映射

| MySQL | PostgreSQL | 说明 |
| --- | --- | --- |
| `sa_sales_region` | `sales.sales_region` | 去前缀，统一命名 |
| `sa_sales_rep` | 拆分为 `public.sys_user` + `sales.sales_rep` | 见 4.3 |
| `sa_product` | `sales.product` | |
| `sa_sales_order` | `sales.sales_order` | 订单量最大，需建组合索引 |
| `sa_chat_memory` | 废弃，改用 `conversation.chat_message` | 见 4.4 |

订单表索引建议：`(region_id, order_date)`、`(rep_id, order_date)`、`(product_id, order_date)`，覆盖主要聚合查询。

#### 4.1.3 类型与语法映射

| MySQL | PostgreSQL |
| --- | --- |
| `BIGINT AUTO_INCREMENT` | `BIGSERIAL` |
| `DATETIME DEFAULT CURRENT_TIMESTAMP` | `TIMESTAMP DEFAULT now()` |
| `DATETIME ... ON UPDATE CURRENT_TIMESTAMP` | 触发器或应用层更新时间 |
| `DECIMAL(10,2)` | `NUMERIC(10,2)` |
| `LONGTEXT` | `TEXT` |
| `TINYINT(1)` | `BOOLEAN` |
| `UNIQUE KEY uk_x (col)` | `CONSTRAINT uk_x UNIQUE (col)` |
| `KEY idx_x (col)` | `CREATE INDEX idx_x ON ...` |
| `ENGINE=InnoDB DEFAULT CHARSET` | 删除 |
| `COMMENT '...'` | `COMMENT ON COLUMN ... IS '...'` |
| `INSERT IGNORE` | `INSERT ... ON CONFLICT DO NOTHING` |
| `DATE_SUB(CURDATE(), INTERVAL 7 DAY)` | `CURRENT_DATE - INTERVAL '7 days'` |
| `DATE_FORMAT(d,'%Y-%m')` | `to_char(d,'YYYY-MM')` |
| `NOW()` | `now()` |

#### 4.1.4 原生 SQL 改写

`SalesOrderRepository.findMonthlyTrend` 是唯一原生 SQL，需两处改动：

```sql
-- 改前（MySQL）
SELECT DATE_FORMAT(order_date, '%Y-%m') AS month, SUM(amount) AS total, COUNT(*) AS order_count
FROM sa_sales_order
WHERE status = 'COMPLETED'
  AND (:regionId IS NULL OR region_id = :regionId)
  AND order_date BETWEEN :start AND :end
GROUP BY month ORDER BY month

-- 改后（PostgreSQL）
SELECT to_char(order_date, 'YYYY-MM') AS month, SUM(amount) AS total, COUNT(*) AS order_count
FROM sales.sales_order
WHERE status = 'COMPLETED'
  AND (CAST(:regionId AS BIGINT) IS NULL OR region_id = :regionId)
  AND order_date BETWEEN :start AND :end
GROUP BY month ORDER BY month
```

注意：PG 对 `:regionId IS NULL` 无法推断类型，必须显式 `CAST`。

#### 4.1.5 种子数据

`db/data.sql` 中 69 条订单的日期函数全部改为 `CURRENT_DATE - INTERVAL 'n days'`；`INSERT IGNORE` 改为 `ON CONFLICT (order_no) DO NOTHING`；保留 4 类预埋异常（华北区骤降、SKU-8821 零销售、张磊断崖、王芳退单）。

#### 4.1.6 迁移校验

1. 行数一致：5 张表逐表 `count(*)` 比对。
2. 金额一致：`SUM(amount)`、`SUM(profit)` 比对。
3. 聚合一致：同一组参数下，Top10 销售员、大区排名、近 6 个月趋势结果与 MySQL 版完全一致。
4. 应用层：249 个销售测试全部通过（测试使用 mock，不依赖数据库；另补一组 `@DataJpaTest` 连 PG 的集成测试）。

### 4.2 AI 框架：LangChain4j → Spring AI 2.0

#### 4.2.1 Spring AI 2.0 关键变化（相对 1.x）

- **包结构稳定**：`org.springframework.ai.chat.client.ChatClient`、`org.springframework.ai.chat.model.ChatModel`、`org.springframework.ai.embedding.EmbeddingModel` 成为正式 API。
- **工具调用简化**：`@Tool` 注解保留，`ToolCallback` 与 `ToolCallingManager` 解耦，流式期间可安全执行工具。
- **会话记忆重构**：`ChatMemory` 接口不变，但 `MessageWindowChatMemory` 默认实现更轻量；`ChatMemoryRepository` 改为 `ChatMemoryStore`（注意命名差异）。
- **结构化输出**：`entity()` 方法支持直接映射到 Java Record，适合图表配置与诊断报告。
- **配置统一**：`spring.ai.openai.*` 配置前缀不变，但 `chat.options` 与 `embedding.options` 的默认值更合理。

#### 4.2.2 API 映射（LangChain4j → Spring AI 2.0）

| LangChain4j | Spring AI 2.0 |
| --- | --- |
| `@Tool`（`dev.langchain4j.agent.tool`） | `@Tool`（`org.springframework.ai.tool.annotation`） |
| `@P` | `@ToolParam` |
| `AiServices.builder(X.class).tools(...)` | `ChatClient.builder(model).defaultTools(...)` |
| `@SystemMessage` 接口方法 | `.system(s -> s.text(TEMPLATE).param("today", ...))` |
| `TokenStream.onPartialResponse` | `chatClient.prompt().stream().content()` → `Flux<String>` |
| `MessageWindowChatMemory` + `ChatMemoryStore` | `MessageWindowChatMemory` + `ChatMemoryStore`（2.0 命名统一） |
| `@MemoryId` | `ChatClient` 每次请求传入 `conversationId`（`ChatMemory.CONVERSATION_ID`） |
| `ToolProvider` 包装执行 | 原生 `ToolCallback` / `ChatClient.tools(...)` |

#### 4.2.3 工具迁移

5 个工具类、12 个方法，仅改注解与参数注解，方法体不动：

```java
// 改前（LangChain4j）
@Tool("计算销售员业绩排名……")
public String getTopReps(
    @P("开始日期") String startDate,
    @P("结束日期") String endDate,
    @P("大区名称") String regionName,
    @P("返回数量") int topN) { ... }

// 改后（Spring AI 2.0）
@Tool(description = "计算销售员业绩排名……")
public String getTopReps(
    @ToolParam(description = "开始日期") String startDate,
    @ToolParam(description = "结束日期") String endDate,
    @ToolParam(description = "大区名称") String regionName,
    @ToolParam(description = "返回数量") int topN,
    ToolContext context) { ... }   // 仅在需要用户身份的工具上加
```

#### 4.2.4 权限传递

改为 `ToolContext` 显式传参，彻底移除 ThreadLocal 依赖：

```java
String userId = String.valueOf(context.getContext().get("userId"));
String role   = String.valueOf(context.getContext().get("role"));
```

调用侧：

```java
chatClient.prompt()
    .system(sp -> sp.text(systemPrompt).param("today", LocalDate.now().toString()))
    .user(question)
    .toolContext(Map.of("userId", user.userId(), "role", user.role()))
    .stream().content();
```

随之删除：`SalesAgent` 接口、`SalesAgentConfig`、`PermissionAwareToolProvider`、`MysqlChatMemoryStore`，以及 `PermissionContextService` 中基于会话 ID 前缀的解析逻辑（保留 `UserContext` 供 HTTP 层使用）。

> 注意：`SalesQueryService` 的 fail-closed 判定必须保留，`ToolContext` 只是把身份送到工具线程，不替代权限校验。

#### 4.2.5 会话记忆

统一由 `conversation` 模块提供 `ChatMemoryStore` 的 PG 实现（Spring AI 2.0 接口）：

```java
public class PgChatMemoryStore implements ChatMemoryStore {
    // findByConversationId / saveAll / deleteByConversationId
}
```

窗口大小保持 20 条；`conversationId` 使用服务端生成的 UUID，前端不再拼 `u{userId}:sessionId`。

#### 4.2.6 流式与图表

- RAG：`Flux<String>` 逐 token 推送，事件名 `token`。
- 数据问数：工具执行期间推送 `status`（`ANALYZING`），工具完成后继续推 `token`；Spring AI 2.0 的流式与工具调用已解耦，无需降级方案。
- 图表：不再依赖 `CHART_JSON:` 字符串前缀，改为结构化事件 `chart`，payload 为 ECharts option。前端解析更稳定，也避免模型改写 JSON。

#### 4.2.7 结构化输出（新增）

利用 Spring AI 2.0 的 `entity()` 方法，将诊断报告、图表配置直接映射为 Java Record，避免 JSON 字符串解析：

```java
public record DiagnosisReport(String conclusion, List<Evidence> evidences, List<Recommendation> recommendations) {}
public record ChartOption(String title, List<Series> series) {}

DiagnosisReport report = chatClient.prompt()
    .user("分析华北区销售额下降原因")
    .call()
    .entity(DiagnosisReport.class);
```

#### 4.2.8 依赖与配置

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.11</version>
</parent>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>2.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-openai-spring-boot-starter</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-pgvector-store-spring-boot-starter</artifactId>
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
```

### 4.3 鉴权与用户统一

统一表：

```sql
CREATE TABLE public.sys_user (
  id            BIGSERIAL PRIMARY KEY,
  username      VARCHAR(50)  NOT NULL UNIQUE,
  password_hash VARCHAR(100) NOT NULL,
  display_name  VARCHAR(50)  NOT NULL,
  role          VARCHAR(20)  NOT NULL,   -- ADMIN/MEMBER/SALES_REP/SALES_MANAGER/SALES_DIRECTOR
  department_id VARCHAR(50),
  region_id     BIGINT,
  created_at    TIMESTAMP NOT NULL DEFAULT now()
);

CREATE TABLE sales.sales_rep (
  user_id BIGINT PRIMARY KEY REFERENCES public.sys_user(id),
  name    VARCHAR(50) NOT NULL,
  region_id BIGINT NOT NULL,
  role    VARCHAR(20) NOT NULL,
  email   VARCHAR(100),
  pending_promotion BOOLEAN NOT NULL DEFAULT FALSE
);
```

- Sa-Token 统一 `token-name: Authorization`、`token-prefix: Bearer`。
- 登录接口唯一：`POST /api/v1/auth/login`，返回 `{token, user:{userId, username, displayName, role, departmentId, regionId}}`。
- 角色到数据范围的映射写在一处（`PermissionScopeResolver`）：
  - `ADMIN`：知识库全量 + 销售全量（演示用）
  - `MEMBER`：知识库按 ACL
  - `SALES_REP`：仅本人订单
  - `SALES_MANAGER`：本大区
  - `SALES_DIRECTOR`：全公司
- 注册接口保留降级策略：申请 MANAGER/DIRECTOR 自动降为 SALES_REP 并标记 `pending_promotion`。

### 4.4 会话与消息统一

```sql
CREATE SCHEMA IF NOT EXISTS conversation;

CREATE TABLE conversation.chat_conversation (
  id             UUID PRIMARY KEY,
  user_id        BIGINT NOT NULL,
  mode           VARCHAR(10) NOT NULL,      -- DOC / DATA
  title          VARCHAR(200),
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
  sources         JSONB,                    -- 文档问答引用
  chart           JSONB,                    -- 数据问数图表
  latency_ms      INT,
  token_count     INT,
  feedback        SMALLINT,
  created_at      TIMESTAMP NOT NULL DEFAULT now()
);

CREATE INDEX idx_conv_user ON conversation.chat_conversation (user_id, last_active_at DESC);
CREATE INDEX idx_msg_conv  ON conversation.chat_message (conversation_id, created_at);
```

- 历史数据：`kb_chat_session` / `kb_chat_message` 一次性写入新表（`mode='DOC'`），旧表保留只读。
- 销售侧历史只存在于浏览器 localStorage，**不迁移**，升级后从零开始（在发布说明中注明）。

### 4.5 前端合并

#### 4.5.1 客户端

```
src/api/client.ts        # 单 axios 实例：baseURL /api/v1，Bearer，401 统一跳登录
src/api/auth.ts          # 单登录/注册/me/logout
src/api/conversation.ts  # 会话列表、消息、反馈
src/api/knowledge.ts     # 知识库、文档、评估
src/api/analysis.ts      # 指标、图表、预警、快捷问题
src/api/stream.ts        # 统一 SSE：{mode, conversationId, question, kbIds}
src/store/useAuthStore.ts
src/store/useConversationStore.ts   # 替代 useChatStore + useSalesChatStore
```

#### 4.5.2 页面

| 路由 | 页面 | 说明 |
| --- | --- | --- |
| `/login` | 登录 | 单表单，去掉双 Tab |
| `/chat` | 统一对话 | 顶部模式切换（文档问答 / 数据问数），左侧统一会话列表 |
| `/kb`、`/kb/:id/documents` | 知识库 | 仅 ADMIN / 有 WRITE 权限可见 |
| `/eval` | 检索评估 | 同上 |
| `/dashboard` | 指标看板 | 销售额、订单量、客单价、毛利率、退货率、目标达成率 |
| `/analysis` | 分析明细 | 排名、趋势、预警列表（原 `/sales` 的图表能力） |

#### 4.5.3 统一 SSE 协议

```
event: meta    data: {"conversationId":"...","mode":"DOC"}
event: status  data: {"type":"RETRIEVING|ANALYZING|GENERATING"}
event: token   data: "文本片段"
event: sources data: [{"docId":1,"docName":"员工手册","pageNum":3,"score":0.82}]
event: chart   data: {"title":{...},"series":[...]}
event: done    data: {"latencyMs":1234}
event: error   data: {"message":"..."}
```

前端只实现一套解析器，按事件名分发，不再有 `CHART_JSON:` 字符串协议。

### 4.6 配置合并

```yaml
server:
  port: 8080

spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/platform
    username: postgres
    password: ${DB_PASSWORD}
  jpa:
    hibernate.ddl-auto: update
    properties.hibernate.default_schema: public
  data.redis:
    database: 0
  ai:
    openai:
      base-url: https://dashscope.aliyuncs.com/compatible-mode
      api-key: ${QIANWEN_API_KEY}
      chat.options: { model: qwen3.7-max, temperature: 0.1, max-tokens: 2048 }
      embedding.options: { model: text-embedding-v4 }

sa-token:
  token-name: Authorization
  token-prefix: Bearer
  timeout: 86400
```

Redis key 规范：`rag:*`（hyde 缓存、token 统计）、`sales:*`（汇总缓存）、`conv:*`（会话热点）。

---

## 5. 数据迁移步骤（MySQL → PostgreSQL）

1. 建库建 schema：`CREATE DATABASE platform; CREATE SCHEMA sales; CREATE EXTENSION vector;`
2. 生成 PG 版 `sales/schema.sql`、`sales/data.sql`（按 4.1 规则改写）。
3. 启动新应用，由 `spring.sql.init` 建表并灌入种子数据。
4. 如存在真实数据：用 `pgloader` 或导出 CSV 后 `COPY`，按 4.1.3 做类型转换。
5. 执行 4.1.6 的四项校验，全部通过后进入下一阶段。

---

## 6. 实施阶段与门禁

| 阶段 | 内容 | 完成标准（门禁） |
| --- | --- | --- |
| P0 预研 | Spring AI 2.0 流式 + 工具调用最小样例；1.1.2 → 2.0 API 映射验证；PG 原生 SQL 改写验证 | 样例可流式输出并完成一次工具调用；原生查询返回正确；API 映射表确认无遗漏 |
| P1 数据迁移 | MySQL → PG，改写 DDL/种子/原生 SQL | 4 项数据校验通过；应用可连接 PG 启动 |
| P2 合仓 | 两个 Maven 模块合并为 `platform-server`，包按域划分 | 单进程启动；知识库与销售接口冒烟通过 |
| P3 框架替换 | LangChain4j → Spring AI 2.0（工具、记忆、流式、ToolContext、结构化输出） | 12 个工具回归通过；`mvn dependency:tree` 无 `langchain4j`；`entity()` 结构化输出验证通过 |
| P4 鉴权与会话 | 统一 `sys_user`、单 Token、统一会话表 | 4 类角色登录正常；权限矩阵测试全绿 |
| P5 前端合并 | 单客户端、单 store、单对话页、双模式 | `vitest` 通过；两种模式端到端手测通过 |
| P6 清理 | 删旧依赖/旧配置/旧表引用，更新文档 | 全量测试通过；启动无警告；文档同步 |

每阶段可独立提交、独立回滚；未通过门禁不得进入下一阶段。

---

## 7. 测试与验收

### 7.1 功能验收

- 知识库：上传 PDF/DOCX/MD/TXT → 索引完成 → 提问 → 返回带引用回答。
- 数据问数：四类角色分别提问“本月销售额”“本大区 Top5”“全公司趋势”，结果与权限一致。
- 预警：四类预埋异常均能被检出。
- 会话：同一账号两种模式的会话都出现在同一列表，切换后可继续多轮。

### 7.2 权限矩阵（门禁）

| 接口 | ADMIN | MEMBER | SALES_REP | MANAGER | DIRECTOR |
| --- | --- | --- | --- | --- | --- |
| 知识库列表 | 全部 | 按 ACL | 无 | 无 | 无 |
| 上传文档 | 允许 | 需 WRITE | 拒绝 | 拒绝 | 拒绝 |
| 文档问答 | 允许 | 允许 | 拒绝 | 拒绝 | 拒绝 |
| 指标查询 | 允许 | 拒绝 | 仅本人 | 本大区 | 全公司 |
| 越权 repId 查询 | — | — | 忽略入参 | 拒绝跨区 | 允许 |

### 7.3 非功能验收

- 启动时间、内存占用不高于合并前两服务之和。
- 单次文档问答首 token 延迟不高于迁移前基线。
- RAG 评估：HitRate / MRR 不低于迁移前基线（用同一评估集跑两遍）。

### 7.4 静态检查

- `mvn dependency:tree` 中不存在 `dev.langchain4j:*` 与 `mysql:*`。
- 配置文件只有一个 `application.yml`，无 `sales-agent` / `rag-kb` 双份配置。

---

## 8. 回滚策略

- 保留原仓库两个分支 tag（`pre-merge`），任一阶段失败可回到旧服务。
- 数据迁移只新增 schema，不删除 MySQL 库；确认稳定一周后再下线。
- 前端保留旧构建产物一个版本，线上可快速回切。

---

## 9. 开放问题

1. `kb_chat_session` 历史是否全量迁移，还是只迁移最近 30 天？
2. 销售侧历史会话仅存 localStorage，是否需要提供“导入本地记录”的一次性工具？
3. 合并后是否统一 `ApiResponse` 包装（销售接口目前直接返回对象，统一会影响现有前端契约）？
4. `/dashboard` 与 `/analysis` 是否合并为一个页面（指标卡 + 图表 + 预警）？
5. 知识库评估页是否保留为独立菜单，还是收进知识库详情页？

---

## 10. 与论文的对应关系

| 论文章节 | 可写内容 |
| --- | --- |
| 需求分析 | 四类角色、两类问答场景、六项指标 |
| 系统设计 | 单后端模块化架构、两库合一、统一会话模型 |
| 详细设计 | Spring AI 2.0 工具调用与 RAG 链路、`ToolContext` 权限传递、结构化输出 |
| 系统实现 | 数据迁移与方言适配、统一 SSE 协议 |
| 系统测试 | 数据一致性校验、权限矩阵、检索指标对比 |
| 总结 | 从双服务原型到模块化单体的重构过程与取舍 |
