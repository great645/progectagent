# 《后端架构重构技术规格说明 v1.1》落地评审

> 评审对象：`docs/backend-refactor-spec.md`
> 评审日期：2026-11-20
> 评审方式：逐条对照仓库现有代码（`rag-kb` / `sales-agent` / `unified-front`）、实际依赖版本，以及 Spring AI / Spring Boot / Sa-Token 的官方版本矩阵；对文档中的数量类断言做了实际核对。

**一句话结论：方案 B（模块化单体）方向正确，但 v1.1 目前仍是“架构方向稿”，还不足以作为施工图。直接开工会在版本基座、合仓、会话记忆、权限身份链、数据迁移五处卡住。**

---

## 0. 结论摘要

### 0.1 可行性判断

- 架构方向（单进程、单库、单 Redis、单鉴权、模块化单体）可行，收益与风险判断基本成立。
- 真正的风险不在业务代码，而在三件事：
  1. **版本基座**：文档写 Spring Boot 3.5.11 + Spring AI 2.0，这两个版本官方不兼容。
  2. **合仓方式**：这不是“把两个包放进一个工程”，而是合并 Spring 容器、Bean、拦截器、Controller 映射，按文档的“包隔离”做法启动会直接失败。
  3. **身份链**：`UserContext` ThreadLocal 已经渗透到销售域的 service、工具、缓存 key 和 199 处测试引用，换成 `ToolContext` 是全局改造，不是注解替换。
- 文档低估了 P3 的工作量：它实际同时包含 Boot 4、AI 2.0、身份链、缓存、测试栈五项联动改造。

### 0.2 问题分级

| 级别 | 数量 | 说明 |
| --- | --- | --- |
| P0 阻塞 | 7 | 不改就无法编译、无法启动、数据错或权限错，必须先决策 |
| P1 设计缺口 | 12 | 会导致返工、行为回归或验收不成立 |
| P2 文档问题 | 14 | 不影响方向，但会误导实现和评审 |

### 0.3 开工前必须先定的三个决定

1. **版本基座走 A 还是 B**（见 5.2）：A 保持 Boot 3.5 + Spring AI 1.1.x；B 升 Boot 4 + Spring AI 2.0.x。
2. **合仓采用“空壳先行”**：先建单 `Application`、只保留 health，再逐域迁移，而不是一次性把两个应用的配置全量扫描进来。
3. **身份链采用显式 `Principal`**：HTTP 层可以保留 ThreadLocal，但工具执行域必须用显式参数传递身份；否则 fail-closed 的销售权限链会被改坏。

---

## 1. 文档中已核对正确的部分

以下数字和判断经仓库核对属实，实现时应保留：

| 断言 | 核对结果 | 证据 |
| --- | --- | --- |
| 销售测试 249 个 | 实际 `@Test` 249 个（23 个测试类） | `salesAgent/sales-agent/src/test` |
| 订单种子 69 条 | `data.sql` 中 69 条订单元组 | `salesAgent/sales-agent/src/main/resources/db/data.sql` |
| 5 个工具类、12 个工具方法 | `@Tool` 共 12 个：Query 1、Summary 4、Trend 3、Chart 3、Anomaly 1 | `salesAgent/.../tool/*.java` |
| 两套 SSE 解析 | `Chat.tsx` 与 `useSalesChatStore.ts` 各一套解析 | `unified-front/src/pages/Chat.tsx:150-219`、`unified-front/src/store/useSalesChatStore.ts:275-333` |
| 两套 Token / 两套 401 | `token` + `Authorization`、`sa-token` + 独立 401 拦截 | `unified-front/src/api/request.ts:11-43`、`unified-front/src/api/salesApi.ts:11-52` |
| 两套路由守卫 | `RagRoute` / `SalesRoute` | `unified-front/src/App.tsx:33-84` |
| `CHART_JSON:` 字符串协议 | 图表工具返回该前缀，模型被要求在回答中原样输出 | `salesAgent/.../tool/ChartGeneratorTool.java:65,119,181`、`SalesAgent.java:46-50` |
| 销售侧历史只在 localStorage | 是，`sales-chat-sessions:{username}` | `unified-front/src/store/useSalesChatStore.ts` |
| 两套鉴权头、两套用户模型 | 是 | 两侧 `application.yml` 与 `AuthController` |

另外，文档的“风险表 + 阶段门禁 + 回滚策略”结构是好的，问题主要在**阶段性结论与代码事实不一致**。

---

## 2. P0 阻塞项

### P0-1 版本基座自相矛盾：Spring AI 2.0 只能跑在 Spring Boot 4 上

**文档写法**：4.2.8 用 `spring-boot-starter-parent:3.5.11` + `spring-ai-bom:2.0.0`；1.1 又写 rag-kb 是“Spring AI 2.0”。

**实际代码**：

- `rag-KnowldegeDatabase/rag-kb/pom.xml:11`：Boot 3.5.11
- `rag-KnowldegeDatabase/rag-kb/pom.xml:21`：`spring-ai.version = 1.1.2`
- `salesAgent/sales-agent/pom.xml:26`：LangChain4j 1.12.1
- `llm-wiki/README.md:20` 也明确写着 rag-kb 用 Spring AI 1.1.2

**官方版本矩阵**：Spring AI 2.0.x 只支持 Spring Boot 4.0.x / 4.1.x（Spring AI 官方 Getting Started）。Boot 3.5 不在支持范围内。

Boot 4 不是“换个版本号”：

| Boot 4.0.0 实际依赖 | 版本 | 对现有代码的影响 |
| --- | --- | --- |
| Spring Framework | 7.0.1 | 基线变化，需整体回归 |
| Hibernate | 7.1.8.Final | `hibernate-vector`、`@JdbcTypeCode(SqlTypes.VECTOR)`、方言需复核 |
| Jackson | 3.0.2（`tools.jackson`） | 现有 `com.fasterxml.jackson.databind.ObjectMapper` 注入、Redis 序列化、`JsonTypeInfo` 全部要适配 |
| JUnit Jupiter | 6.0.1 | 414 个测试的测试栈需升级 |
| Tomcat | 11.0.14 | Servlet 容器升级 |
| Sa-Token | 1.39.0 没有 Boot 4 starter | 需升到 1.46.0，并改用 `sa-token-spring-boot4-starter` |

Boot 4 的 `spring-boot-jackson` 直接依赖 `tools.jackson.core:jackson-databind:3.0.2`；而 Spring AI 2.0.0 的 starter 已经依赖 `spring-boot-starter-webclient` / `spring-boot-starter-restclient` 这类 Boot 4 新拆分 starter。官方组合是明确的。

**影响**：按 4.2.8 写 pom，依赖解析会失败或运行期不兼容；按 Boot 4 写，则 P3 的工作量至少翻倍，且会与 P1/P2 的“每阶段可运行”假设冲突。

**建议**：先做版本决策（见 5.2），不要在文档里同时写 3.5.11 和 2.0。

### P0-2 依赖坐标写错，照抄会解析不到

4.2.8 写的是旧坐标：

- `spring-ai-openai-spring-boot-starter`：Maven Central 最后一版是 `1.0.0-M6`，1.0.0 GA 起已改名
- `spring-ai-pgvector-store-spring-boot-starter`：同样最后停在 `1.0.0-M6`

Spring AI 2.0.0 BOM 中的正确坐标是：

```xml
<artifactId>spring-ai-starter-model-openai</artifactId>
<artifactId>spring-ai-starter-vector-store-pgvector</artifactId>
```

另外两点：

1. **rag-kb 根本不用 Spring AI 的 `VectorStore`**。它用 Hibernate 原生 `vector(1024)` + `@JdbcTypeCode(SqlTypes.VECTOR)` + 自定义混合检索（`HybridRetrieverService`），并没有 `PgVectorStore` 依赖。合并后加 `spring-ai-starter-vector-store-pgvector` 是多余依赖，还可能引入额外的自动配置 Bean；建议不加。
2. 2.0.0 不是 2.0.x 的最新版，建议锁 `2.0.3`（2.0 线最后的补丁版本），或按 A 路线锁 1.1.2。

**建议**：把 4.2.8 的依赖块整体重写，并在 P0 用 `mvn dependency:tree` 验证。

### P0-3 合仓后 Spring 容器起不来：同名 Bean + 同路径映射

文档 3.2 的处理是“按包隔离，保留各自语义，禁止强行合并”。**包隔离不能解决 Spring 的 Bean 名冲突**。Spring 的默认 Bean 名是“类简单名首字母小写”，与包名无关。

实际会冲突的组件：

| 类 | 两侧位置 | 注解 | 冲突后果 |
| --- | --- | --- | --- |
| `AuthController` | rag-kb `controller` / sales `controller` | `@RestController` | Bean 名 `authController` 冲突；且两个类都映射登录接口 |
| `RegisterRateLimiter` | 两侧 `security` | `@Component` | Bean 名 `registerRateLimiter` 冲突 |
| `GlobalExceptionHandler` | 两侧 `config` | `@RestControllerAdvice` | Bean 名 `globalExceptionHandler` 冲突；异常响应契约还不同 |
| `WebMvcConfig` | 两侧 `config` | `@Configuration` | Bean 名 `webMvcConfig` 冲突；拦截器逻辑也不同 |
| `RedisConfig` | 两侧 `config` | `@Configuration` | Bean 名 `redisConfig` 冲突 |

即使把类改名，还有第二层冲突：

- 两个 `@Bean public RedisTemplate<String,Object> redisTemplate(...)`，Bean 名都是 `redisTemplate`；
- sales 的 `RedisConfig` 还定义了 `cacheManager`，rag-kb 走 Boot 自动配置，合并后缓存管理器语义需要统一；
- rag-kb 的 `SecurityConfig` 注册了 `SaServletFilter`，sales 的 `WebMvcConfig` 注册了 `SaInterceptor`，两套登录校验会同时生效；
- 两个 `WebMvcConfig` 都会往各自的 `UserContext` 写值，合并成一个 `UserContext` 后，后执行的拦截器会覆盖前者字段（一个只有 `departmentId`，一个有 `repId`/`regionId`）。

还有第三层：**两个 `AuthController` 都映射同一组路径**。按 3.3 统一到 `/api/v1/auth/**` 后：

- rag-kb：`@RequestMapping("/api/v1/auth")` + `POST /login`、`/register`、`GET /me`、`POST /logout`
- sales：`@RequestMapping("/auth")` + `POST /login`、`/login-by-username`、`/register`、`GET /me`、`POST /logout`

改前缀后 `POST /api/v1/auth/login` 会出现两个处理方法，Spring 启动时报 `Ambiguous mapping`。这和 4.3“登录接口唯一”是矛盾的。

**建议**：

- 不要用 `spring.main.allow-bean-definition-overriding=true` 掩盖冲突；
- 启动时一次性合并：一个 `RedisConfig`、一个 `WebMvcConfig`（内含统一鉴权拦截器）、一个 `GlobalExceptionHandler`、一个 `RegisterRateLimiter`、一个 `AuthController`；
- 保留在各自包里的类，用显式 Bean 名（如 `@Component("ragRegisterRateLimiter")`）或干脆改类名；
- P2 先做“空壳合仓”（只保留 `/actuator/health`），确认容器能起，再逐域迁 Controller。

### P0-4 会话记忆按文档写无法编译，多轮会失效

4.2.1 和 4.2.5 写：

```java
public class PgChatMemoryStore implements ChatMemoryStore {
    // findByConversationId / saveAll / deleteByConversationId
}
```

**Spring AI 2.0 没有 `ChatMemoryStore` 这个接口**。`ChatMemoryStore` 是 LangChain4j 的接口（sales 现在用的就是它）。Spring AI 的存储抽象是 `ChatMemoryRepository`（2.0 官方文档明确：`ChatMemory` 负责窗口策略，`ChatMemoryRepository` 负责存储）。4.2.2 的映射表把两侧都写成 `ChatMemoryStore`，会直接把实现带偏。

更关键的是，4.2.4 的调用示例没有挂记忆 Advisor：

```java
chatClient.prompt()
    .system(...)
    .user(question)
    .toolContext(...)
    .stream().content();
```

Spring AI 2.0 的规则是：

- 记忆由 `MessageChatMemoryAdvisor` 提供；
- `ChatMemory.CONVERSATION_ID` 参数是**必填**的，缺失会抛 `IllegalArgumentException`，没有默认会话 ID；
- 正确写法是 `.advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))`。

按 4.2.5 只写一个 Store、不挂 Advisor，销售多轮记忆不会生效；而如果把这个 Advisor 挂到 rag-kb 现有的单例 `ChatClient` 上（`SpringAiConfig.java:11-15`），RAG 的每次调用又都没有传 `CONVERSATION_ID`，会直接抛异常。必须拆成两个 `ChatClient`（`docChatClient` / `dataChatClient`），或全部改成 per-call advisor。

还有一个**行为回归**文档没提：Spring AI 2.0 的 chat memory 不保存工具调用中间消息（官方原文：tool call 的中间消息目前不进入 memory，属于当前实现限制）。sales 现在用 LangChain4j 的 `ChatMemoryStore` 序列化完整消息，工具上下文是保留的。替换后“上个月呢？”这类依赖工具历史的多轮追问会退化，需要作为验收项明确接受或补偿。

另有一个 **DOC 侧的功能缺口**：7.1 要求“同一账号两种模式切换后可继续多轮”，但当前 DOC 根本没有把历史传给模型——`StreamingRagService` 只拼系统提示 + 当前问题（`StreamingRagService.java:65-81`），`ChatSessionService.getHistory()` 只在测试里被调用。合并后如果 DOC 也要多轮，这是**新增功能**，不是“保持检索算法不变”就能得到的，需要单独排期和验收。

**建议**：

- 用 Spring AI 内置 `JdbcChatMemoryRepository`（有 PostgreSQL 方言）或自行实现 `ChatMemoryRepository`，不要自造 `ChatMemoryStore`；
- UI 历史与会话记忆分表：`conversation.chat_message` 只做展示，`SPRING_AI_CHAT_MEMORY`（或专门的 memory 表）做窗口记忆；
- 为 DOC / DATA 分别建 `ChatClient`，DOC 侧如果不需要记忆就不挂 Advisor；
- 验收增加“两模式各连续追问 3 轮”的用例。

### P0-5 `ToolContext` 与现有 fail-closed 权限链冲突，且“方法体不动”不成立

4.2.3 说“仅改注解与参数注解，方法体不动”；4.2.4 说“彻底移除 ThreadLocal 依赖”。这两句话不能同时成立。

实际代码里，`UserContext` 不只在工具类里用：

- `SalesQueryService` 有 5 处 `UserContext.get()`，所有查询都靠它做 fail-closed 过滤（`SalesQueryService.java:50-107`、`361-453`）；
- `@Cacheable` 的 SpEL 直接调用 `userCacheKey()`，该方法在无上下文时**主动抛 `SecurityException`**（`SalesQueryService.java:486-496`）；
- `SalesQueryTool` 的 `appendPermissionHint`、`SalesSummaryTool`、`AnomalyDetectionTool` 也直接读 `UserContext`；
- `PermissionContextService` 的 `execute()` 用 `u{userId}:sessionId` 恢复上下文，是现有工具线程身份的来源（`PermissionContextService.java:37-49`）；
- 销售测试目录中 `UserContext` 共出现 **199 次**（23 个测试类），移除 ThreadLocal 会连带改测试。

如果按 4.2.4 删掉 `SalesAgent`/`PermissionAwareToolProvider`/`PermissionContextService`，再把身份改成 `ToolContext`，但 `SalesQueryService` 仍读 `UserContext`，结果只有两种：

1. 工具线程没有上下文 → `getRestrictedRegionId()` 返回 `-1`，所有销售问数返回空/0（fail-closed 生效，但功能全废）；
2. 为了“能跑”临时放宽判定 → 越权回归。

另外，4.2.4 的示例把 `role` 直接放进 `ToolContext` 由 HTTP 层写入。当前 `PermissionContextService.resolve()` 是**从数据库重新加载 SalesRep 并校验角色**的，这个“不信任客户端、按库校验”的防线不能在合并中丢掉；`ToolContext` 只是搬运身份，不替代校验。

**建议**（二选一，推荐第一种）：

- **显式 `Principal` 方案**：定义 `SalesPrincipal(userId, repId, regionId, role)`；Controller 从 Sa-Token 会话构造 → `toolContext` 传入 → 工具方法签名加 `ToolContext` 并解析 → 工具调用 `SalesQueryService` 时把 `SalesPrincipal` 作为显式参数传入；`SalesQueryService` 内部不再读静态上下文；`@Cacheable` key 改成 `#principal.cacheKey()`。
- **桥接方案**：工具入口收到 `ToolContext` 后，在执行体前后 set/clear 一个 `SalesPrincipal` ThreadLocal，`SalesQueryService` 暂时不动。这是最小改动，但与文档“彻底移除 ThreadLocal”的表述不符，需要改文档措辞，并补线程池/嵌套调用的泄漏测试。

无论哪种，249 个测试中约 199 处 `UserContext` 引用需要调整，这是 P3 的真实成本。

### P0-6 数据迁移的 ID、序列、约束、方言细节会直接出错

4.1 的规则方向对，但落到脚本会踩以下坑（按严重度排序）：

**（1）只迁移了 MySQL，没迁移 rag-kb 现有库**

5.1 只写“建库 platform、迁移 MySQL”。rag-kb 现在连的是 `jdbc:postgresql://localhost:5432/ragkb`（`application.yml:7`），里面有知识库、文档、分块、向量、评估数据、用户、会话。新建空 `platform` 后，这些数据不会自动过去。必须明确：`ALTER DATABASE ragkb RENAME TO platform`，或 `pg_dump ragkb | psql platform`，并在迁移前停写、校验行数。

**（2）`sa_sales_rep` 拆分与 `sales_order.rep_id` 的映射没定义**

4.1.2 把 `sa_sales_rep` 拆成 `public.sys_user` + `sales.sales_rep(user_id)`，但 `sa_sales_order.rep_id` 仍指向旧的 rep id。合并后 `SalesQueryService` 用 `repId` 查订单，`sys_user.id` 与旧 `rep_id` 不相等就会权限错位。

必须明确一种：

- 保持旧 `rep_id` 与新 `sys_user.id` 一致（seed 场景可行，但会与已有 KB 用户 id 冲突）；
- 建 `legacy_rep_map(old_rep_id, new_user_id)`，迁移时批量改 `sales_order.rep_id`；
- 或 `sales.sales_rep` 保留 `legacy_rep_id` 冗余列，查询时先解析。

文档当前没有这条，属于会直接导致“销售看错自己数据”的缺陷。

**（3）显式 id + `BIGSERIAL` 序列不推进**

`db/data.sql` 对 region/rep/product 都显式插入 id（1..4、1..13、1..20）。PostgreSQL 的 `BIGSERIAL` 不会因为显式插入而推进序列。迁移后第一次注册/新增销售员，序列仍从 1 开始，必然主键冲突。

需要：

```sql
SELECT setval(pg_get_serial_sequence('sales.sales_rep','id'),
              COALESCE((SELECT MAX(id) FROM sales.sales_rep), 1));
```

`sys_user` 同理。

**（4）`INSERT IGNORE` 不能只按 `order_no` 改写**

4.1.5 只给了订单表的 `ON CONFLICT (order_no) DO NOTHING`。但 region/product/rep 三个种子表冲突的是主键 `id`，必须：

```sql
INSERT INTO sales.sales_region (id, name) VALUES (...)
ON CONFLICT (id) DO NOTHING;
```

订单表没有显式 id，`ON CONFLICT (order_no)` 是对的；但三张主数据表要按 `id` 处理。

**（5）`TINYINT(1)` 的 0/1 不能直接插进 `BOOLEAN`**

`data.sql` 的 `sa_sales_rep` 用 `0` 表示 `pending_promotion`。PostgreSQL 不会把整数隐式转 `boolean`，种子脚本会报错。要改成 `FALSE`/`TRUE`。

**（6）PostgreSQL 索引名是 schema 级，不是表级**

MySQL 的 `KEY idx_region` 在不同表可以重名；PostgreSQL 里同一 schema 下索引名唯一。`sales.schema.sql` 中 `sa_sales_rep` 和 `sa_sales_order` 都有 `idx_region`，按 4.1.3 的 `CREATE INDEX idx_region ON ...` 第二条会失败。

需要重命名，例如：

```sql
CREATE INDEX idx_rep_region   ON sales.sales_rep (region_id);
CREATE INDEX idx_order_region ON sales.sales_order (region_id);
```

**（7）原生 SQL 不是“唯一一条”，是两条**

4.1.4 说 `findMonthlyTrend` 是唯一原生 SQL。实际 `SalesOrderRepository` 里有两条：

- `findMonthlyTrend`（`SalesOrderRepository.java:92-101`）
- `findMonthlyTrendByRep`（`SalesOrderRepository.java:169-178`）

两条都用了 `DATE_FORMAT` 和 `sa_sales_order`。只改第一条，SALES_REP 的趋势查询会在 PostgreSQL 上报错。两条都必须改成 `to_char` + `sales.sales_order`，并补 `CAST(:regionId AS BIGINT)`（如果保留 region 参数）。

**（8）`sys_user` 不是“保持不动”，现有实体与文档 DDL 不一致**

文档 4.1.1 说 `public` 下现有知识库表“保持不动”，4.3 却给出新的 `sys_user` DDL。实际 `SysUser` 实体（`SysUser.java:16-42`）是：

- `department_id` **NOT NULL**、长度 20；
- 没有 `display_name`；
- 没有 `region_id`；
- 有 `updated_at`。

文档 DDL 则是 `display_name NOT NULL`、`department_id` 可空、有 `region_id`、没有 `updated_at`。直接 `CREATE TABLE public.sys_user` 会与现有表冲突；`CREATE TABLE IF NOT EXISTS` 又不会补列。必须：

```sql
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS display_name VARCHAR(50);
ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS region_id BIGINT;
ALTER TABLE public.sys_user ALTER COLUMN department_id DROP NOT NULL;
UPDATE public.sys_user SET display_name = username WHERE display_name IS NULL;
ALTER TABLE public.sys_user ALTER COLUMN display_name SET NOT NULL;
```

并同步改 `SysUser` 实体与注册逻辑。

**（9）初始化策略没有落在配置里**

4.6 的 yml 没有 `spring.sql.init` 段；而 PostgreSQL 不是嵌入式库，`spring.sql.init.mode` 默认是 `embedded`，脚本**不会执行**。sales 现在显式配了 `mode: always` + `defer-datasource-initialization: true`（`sales-agent/src/main/resources/application.yml:27-42`）。合并后如果照 4.6 写，种子数据不会灌，和 5.3“由 spring.sql.init 建表并灌入种子数据”矛盾。

**建议**：不要继续依赖 `ddl-auto: update` + `sql.init` 的组合。用 Flyway（或 Liquibase）：

- `V1__baseline.sql`：schema、扩展、HNSW 索引、触发器、`sales`/`conversation` 建 schema；
- `V2__sales_data.sql`：幂等种子 + `setval`；
- `V3__rag_migrate.sql`：`ragkb` 数据迁移/会话迁移；
- 应用侧 `ddl-auto: validate`，启动前必须通过迁移。

### P0-7 统一用户模型与登录链路没有定义清楚，会同时踩 id 冲突和 demo 登录失效

这一项和 P0-3 相关但独立，核心是“一个登录 id 空间”没设计：

- rag-kb 的 `AuthController` 有 3 个**硬编码 demo 用户**（`hr001`/`tech001`/`admin`，userId 1/2/3，密码 `demo123`），并不在 `sys_user` 表里（`AuthController.java:42-46`）。
- sales 的 demo 账号由 `DemoAccountInitializer` 在启动时补 `username/password_hash`，写在 `sa_sales_rep` 里（`DemoAccountInitializer.java:37-69`）。
- sales 的 `StpUtil.login(rep.getId())`，`WebMvcConfig` 和 `/auth/me` 都把登录 id 当 `repId` 用（`sales WebMvcConfig.java:72-79`、`AuthController.java:162-173`）。
- rag-kb 的 `StpUtil.login(userId)`，登录 id 是 `sys_user.id`。
- sales seed 的 rep id 是 1..13；KB demo 用户也是 1..3；两边合并到 `public.sys_user` 后，**id 1..3 会撞车**。

还有角色双份：

- `sys_user.role`（文档新增）
- `sales_rep.role`（现有，`SalesRep.java:27-28`）

到底以哪个为准？注册降级写 `sales_rep.role` 还是 `sys_user.role`？`pending_promotion` 挂在哪？文档没有回答。

**建议**：

- `public.sys_user` 作为唯一身份表；`sales.sales_rep` 只做 1:1 业务档案（`user_id` 主键、region、name、pending_promotion），删除重复的 `role`/`username`/`password_hash`；
- 明确 id 分配：seed 阶段 `sys_user.id = 旧 rep_id`，或建映射表；无论哪种，最后都要 `setval`；
- demo 用户改为“启动时 seed 进 `sys_user`”，不要保留硬编码 Map；否则统一登录只查库会登录失败；
- 一个 `LoginUser` record + 一个 session 写入点，字段包含 `userId/username/displayName/role/departmentId/regionId/repId/pendingPromotion`；
- 4 类角色的登录、注册、降级、`/me` 用同一份契约。

---

## 3. P1 设计缺口

### 3.1 统一 SSE 协议没有实现路径，`status` / `chart` 事件按现有 API 发不出来

文档 4.5.3 定义了 `meta/status/token/sources/chart/done/error`，但没有说后端怎么产生这些事件。现状：

- RAG：`SseEmitter` + GET + 查询参数 + 专用线程池（`ChatController.java:50-87`）；
- sales：`Flux<ServerSentEvent<String>>` + POST + `TokenStream.onPartialResponse`（`SalesAgentStreamController.java:25-62`）；
- 前端 RAG 侧按 `event:` + `data:` 解析，sales 侧只按 `data:` 行解析，协议并不一致。

具体缺口：

1. **`status` 事件**：Spring AI 的 `chatClient.prompt().stream().content()` 只产出最终文本，工具调用信息不会出现在 `Flux<String>` 里；要发 `ANALYZING`，必须用 `.stream().chatResponse()` 观察 tool-call chunk，或者包装 `ToolCallback`，在工具执行前后往一个 `Sinks.Many` 写事件。文档没有这个设计。
2. **`chart` 事件**：图表当前是工具返回 `CHART_JSON:` 字符串，再让模型复述。要做成结构化 `chart` 事件，必须在工具执行时截获返回的 ECharts option（`ToolCallback` 装饰器），而不是解析最终文本；4.2.7 的 `entity()` 是同步调用路径，和流式图表链路不是一回事。
3. **线程模型**：工具执行是阻塞 JDBC。若采用 WebFlux，不能直接在事件循环线程里跑；若采用 MVC `SseEmitter`，需要明确的线程池与断连清理。文档只说“已解耦，无需降级方案”，过于乐观。
4. **前端**：统一协议如果是 POST + `Authorization`，`EventSource` 用不了（不能设 header、不能 POST），必须继续用 `fetch` + `ReadableStream`。现有 `Chat.tsx` 已经是 fetch，这一点可行，但文档应写明，避免实现时回退到 EventSource。

**建议**：P0 预研里加一个“真实 DashScope + Spring AI 2.0 + 一个 `@Tool`”的流式样例，专门验证：token 增量、tool_calls 增量、工具执行前后能否插入自定义事件、断开连接后的清理。样例不过，不进入 P3。

### 3.2 会话表与记忆表职责重叠，`chat_message` 装不下 Spring AI 的 Message

4.4 的 `conversation.chat_message` 只有 `role USER/ASSISTANT`、`content TEXT`、`sources/chart JSONB`。但 Spring AI 的会话记忆会包含：

- `SystemMessage`
- `AssistantMessage`（含 tool_calls）
- `ToolResponseMessage`

如果 `ChatMemoryRepository` 直接落到这张表：

- tool 消息没有列可存（role 也不允许）；
- `MessageChatMemoryAdvisor` 会自动写 assistant 消息，业务层 `saveMessage` 又写一遍 → 重复消息、`message_count` 翻倍；
- 前端历史里可能出现空 assistant 消息或 tool 内容。

**建议**：明确“记忆”和“历史”两张表/两个写入方：

- `conversation.chat_message`：业务历史，只存 USER/ASSISTANT 展示内容 + sources/chart/latency；
- `SPRING_AI_CHAT_MEMORY`（或 `conversation.chat_memory`）：Spring AI 记忆，存完整 Message 序列化；
- 或者不用 Advisor 自动写，改成业务层显式 `chatMemory.add()`，避免双写。

### 3.3 `conversation` 是第三个 schema，与“两个 schema”的表述矛盾

4.1.1 说“两个 schema：public + sales”，4.4 又 `CREATE SCHEMA conversation`。3.1 的部署图也只画了 public/sales。

另外，Hibernate 的 `ddl-auto: update` 默认不会创建 schema；`sales`/`conversation` 必须由迁移脚本先建。4.6 的配置里没有建 schema 的步骤。

**建议**：统一成三个 schema 并在 4.1.1 说明；迁移脚本里显式 `CREATE SCHEMA IF NOT EXISTS`；不要依赖 `hibernate.hbm2ddl.create_namespaces`。

### 3.4 权限矩阵与代码/产品不一致

7.2 的矩阵写：

- ADMIN：知识库全部 + 指标全量
- MEMBER：知识库 ACL
- SALES_REP/MANAGER/DIRECTOR：知识库“无”，指标按范围

但代码事实是：

- `SalesQueryService.VALID_ROLES` 只有 `SALES_REP/SALES_MANAGER/SALES_DIRECTOR`（`SalesQueryService.java:35`），**ADMIN 不在其中**。ADMIN 调销售接口会走“未知角色 → 默认拒绝”，拿不到全量数据。
- `PermissionService` 只认 `ADMIN`/部门 ACL；`SALES_*` 没有 `departmentId`，访问知识库会被拒绝。
- 4.5.2 又要求统一对话页有两种模式。对 SALES_REP，文档模式按矩阵是“拒绝”，那页面上为什么还显示“文档问答”切换？对 MEMBER，数据问数拒绝，为什么还显示“数据问数”？

**建议**：

- 明确 `ADMIN` 在销售域的 scope（映射为 director 全量，或单独分支）；
- 统一对话页按 `role` 隐藏无权限模式，而不是先展示再 403；
- `PermissionScopeResolver` 返回类型化 scope（`KnowledgeScope` / `SalesScope`），`SalesQueryService` 接收 scope，不读静态上下文；
- 矩阵里的 `MANAGER/DIRECTOR` 与代码的 `SALES_MANAGER/SALES_DIRECTOR` 统一命名。

### 3.5 错误响应契约没定，前端无法只实现一套解析（开放问题 3 其实是 P5 前置）

现状三种错误形态：

- rag-kb：`ApiResponse{code,message,data}`（`ApiResponse.java`），401 还可能来自 `SaServletFilter` 的裸 JSON `{"code":401,"message":"请先登录"}`（`SecurityConfig.java:25-28`）；
- sales：`Map{error,code}`、`ResponseEntity<String>`，401 是 `{"error":...}`（`GlobalExceptionHandler.java:19-30`）；
- 前端：KB 拦截器读 `data.message`，sales 拦截器读 `data.message` 或字符串（`request.ts:26`、`salesApi.ts:42-46`）。

统一客户端的前提是先统一错误结构。建议先定：

```json
{ "code": 401, "message": "未登录", "data": null }
```

HTTP 状态码与 body code 同源；SSE 的 `error` 事件复用同一结构。这个决定应在 P5 前关闭，不能留到“开放问题”。

### 3.6 前端路由与信息架构冲突：`/dashboard` 已经被 RAG 统计占用

- 当前 `Dashboard.tsx` 是 **RAG Token 统计**（`TokenStats`、`statsApi.getTokenStats()`），挂在 `/dashboard`。
- 文档 4.5.2 把 `/dashboard` 定义成销售指标看板（销售额、订单量、客单价……）。
- 文档的 `/analysis` 是“排名、趋势、预警列表”，而当前 `/sales` 是**销售对话页**，不是图表页。文档说“原 `/sales` 的图表能力”，与实际不符。

**建议**：明确新的 IA：

- `/chat` 统一对话；
- `/dashboard` 销售指标（新做）；
- `/analysis` 销售明细（新做）；
- RAG 统计迁到 `/kb/:id/stats` 或 `/stats`，或并入 `/kb` 详情；
- `/sales` 旧路由做重定向，避免书签失效；
- 更新 `MainLayout` 菜单和 `RagRoute/SalesRoute` 的职责（改为按角色守卫，而不是按 token 来源）。

### 3.7 Redis / 缓存合并没有落到设计

- 两个 `RedisConfig` 都定义 `RedisTemplate<String,Object>`；序列化器不同（rag 用 `BasicPolymorphicTypeValidator`，sales 用 `LaissezFaireSubTypeValidator` + `WRAPPER_ARRAY`）；
- sales 有 `@EnableCaching` + `RedisCacheManager` + 5 个 cache 的 TTL（`RedisConfig.java:59-83`）；rag 用 `spring.cache.redis.time-to-live`；
- 销售缓存 key 依赖 `userCacheKey()`（`SalesQueryService.java:193-194`、`240-241` 等），身份链一改就全断；
- Sa-Token 会话：rag 用 `sa-token-redis-jackson`，sales 没有接 Redis；合并后选哪种、是否共享 Redis db0，都没写；
- db1 → db0 后旧缓存失效，可以接受，但要在发布说明里写。

**建议**：一个 `RedisConfig`；缓存 key 显式化（`#principal.cacheKey()`）；统一 Sa-Token 会话存储；明确 `spring.cache.type=redis` 与 per-cache TTL。

### 3.8 数据库初始化策略不可执行

- `spring.sql.init` 在 PostgreSQL 下默认不执行（`mode` 默认 `embedded`）；
- 若 `schema.sql` 在 Hibernate 之后执行，需要 `defer-datasource-initialization: true`；若在之前，则 Hibernate 的 `update` 可能再改表；
- rag-kb 的 `schema.sql` 不是幂等的：`CREATE TABLE kb_knowledge_base (...)` 没有 `IF NOT EXISTS`，还有 `CREATE TRIGGER`、`CREATE OR REPLACE FUNCTION`、HNSW 索引（`schema.sql:13-127`）；
- rag-kb 的 `data.sql` 也不是幂等的：普通 `INSERT`，`kb_knowledge_base` 没有唯一约束，重复启动会插入重复知识库/评估题（`data.sql:8-50`）；
- `spring.sql.init.mode=always` 直接跑这两个脚本，第二次启动就会失败或产生重复数据。

**建议**：改用 Flyway，一次性把 `schema.sql`/`data.sql` 改写成幂等迁移；`ddl-auto` 改 `validate`；`CREATE EXTENSION vector` 单独作为有权限的运维步骤。

### 3.9 若走 B 路线（Boot 4），还有一组框架适配要提前算

- **Jackson 3**：Boot 4 默认 `tools.jackson`。现有代码里 `com.fasterxml.jackson.databind.ObjectMapper` 的使用点至少包括 `StreamingRagService`、`ChatSessionService`、`SourceBuilder`、`ChartGeneratorTool`、两个 `RedisConfig` 的 `GenericJackson2JsonRedisSerializer`；`JsonTypeInfo`/`activateDefaultTyping` 的包名和 API 也不同。需要显式保留 Jackson 2 或整体迁移。
- **Hibernate 7.1**：`hibernate-vector` 的 `@JdbcTypeCode(SqlTypes.VECTOR)` + `@Array(length = 1024)`（`DocChunk.java:39-42`）需要在 Hibernate 7 上重新验证；`PostgreSQLDialect` 配置仍是 `org.hibernate.dialect.PostgreSQLDialect`，但版本行为要回归。
- **JUnit 6**：414 个测试的 runner、Mockito、`@SpringBootTest` 需要升级验证。
- **Sa-Token**：1.39 → 1.46 + `sa-token-spring-boot4-starter`；`sa-token-redis-jackson` 与 Jackson 3 的兼容性要验证。
- **starter 变化**：Spring AI 2.0 starter 依赖 `spring-boot-starter-webclient` / `restclient`，现有 `spring-boot-starter-web`/`webflux` 的组合要重新梳理（尤其 `spring.main.web-application-type`）。

### 3.10 测试门禁强度不足

- 249 个销售测试里只有 1 个 `@SpringBootTest`，绝大多数是 mock 单元测试；它们不能证明“迁移到 PostgreSQL 后行为一致”。P1 的“249 个测试全部通过”不是有效门禁。
- rag-kb 有 165 个 `@Test`，其中 3 个 `@SpringBootTest`；P3 换框架后这些测试是否会挂，文档没有纳入门禁。
- P3 只写“12 个工具回归通过”，没有覆盖 RAG 的 165 个测试、评估基线、多轮对话、图表事件。
- 前端 `vitest` 只有 `useSalesChatStore.test.ts` 一个测试文件（约 10KB），P5 的“vitest 通过”几乎不构成门禁。

**建议**：

- P1 门禁改为：迁移 SQL 校验（行数/金额/聚合）+ 应用连 PG 启动 + 种子脚本连续执行两次幂等 + 新增 `@DataJpaTest`（PostgreSQL）；
- P3 门禁加：rag 165 测试 + RAG 评估 HitRate/MRR 基线 + 两模式多轮 + 12 工具；
- P5 门禁加：SSE 协议契约测试（事件名/顺序/断连）+ 4 角色路由矩阵 + Playwright/手测脚本。

### 3.11 会话归属校验缺失（安全问题）

`ChatController.getMessages(sessionId)` 直接按 sessionId 查消息，没有 `user_id` 校验；`ChatSessionService.getOrCreateSession(sessionId, kbIds)` 也接受客户端传入的任意 sessionId，只更新时间，不校验归属（`ChatController.java:108-112`、`ChatSessionService.java:34-41`）。

合并后如果继续这样，任何登录用户只要猜到/拿到别人的 UUID，就能读、能续写别人的会话。文档 2.2 说“消除越权隐患”，但 4.4 没有写会话归属规则。

**建议**：所有会话/消息查询强制 `WHERE user_id = currentUser`；创建时服务端生成 UUID；`getOrCreateSession` 改为 `getOwnedSession`；补跨用户访问测试（403/404）。

### 3.12 阶段依赖顺序倒置

文档阶段：P1 数据 → P2 合仓 → P3 框架（ToolContext）→ P4 鉴权/会话 → P5 前端。

但依赖关系是：

- P3 的 `ToolContext` 需要 P4 的统一身份（`userId/role/regionId/repId`）才能传；
- 4.1.2 的 `sa_sales_rep` 拆分属于 P1，却和 P4 的用户统一是同一件事；
- P4 的会话/记忆依赖 P3 的 `ChatMemoryRepository` 接口；
- P5 的统一 SSE 依赖 P3 的流式/图表事件。

按文档顺序做，会出现“P3 改一遍工具，P4 再改一遍身份，P4 再改一遍记忆”的返工。

**建议顺序**：版本决策 → 空壳合仓 → 数据迁移（含用户拆表）→ 统一鉴权/Principal → 会话/记忆 → 工具/流式/图表 → 前端 → 清理。

---

## 4. 文档级问题（P2，建议顺手改）

| 章节 | 原文 | 问题 | 建议 |
| --- | --- | --- | --- |
| 1.1 | rag-kb “Spring AI 2.0” | 实际 1.1.2（pom 与 wiki 一致） | 改为 1.1.2，或在目标里写明“升级到 2.0” |
| 3.2 | “两侧共有 8 组同名类” | 实际列了 9 个；`ChatResponse` 在 rag-kb 不存在 | 改成“5 个会冲突的组件 + 若干同名 DTO”，并列出真实清单 |
| 4.2.1/4.2.2 | “`ChatMemoryRepository` 改为 `ChatMemoryStore`” | 方向说反了；Spring AI 2.0 仍是 `ChatMemoryRepository` | 按 P0-4 改写 |
| 4.2.3 | “仅改注解与参数注解，方法体不动” | 与 4.2.4 删除 ThreadLocal 矛盾；service/缓存/测试都要改 | 改为“工具签名小改，权限/缓存/测试链大改” |
| 4.1.4 | “唯一原生 SQL” | 实际两条（`findMonthlyTrend`、`findMonthlyTrendByRep`） | 补第二条 |
| 4.1.1 | “两个 schema” | 4.4 又建 `conversation`，共三个 | 统一为三个 |
| 4.1.6 | “5 张表逐表 count” | 拆分后是 4 张销售表 + `sys_user`，`sa_chat_memory` 废弃 | 列出具体校验 SQL |
| 4.1.2 | `sa_sales_rep` 拆分 | 没定义 `sales_order.rep_id` 的映射 | 补 P0-6(2) |
| 4.2.7 | `entity()` 结构化输出 | 与流式图表链路脱节；`entity()` 只适用于同步 `call()` | 说明它是诊断报告等同步场景，不是图表事件方案 |
| 4.6 | 配置片段 | 缺 `spring.sql.init`、`defer-datasource-initialization`、`web-application-type`、`sa-token` 的 `is-concurrent/is-share` | 补全或改为 Flyway 配置 |
| 5.3 | “由 spring.sql.init 建表并灌种子” | PG 下默认不执行；rag 脚本非幂等 | 改 Flyway |
| 7.2 | 角色写 `MANAGER/DIRECTOR` | 代码是 `SALES_MANAGER/SALES_DIRECTOR` | 统一 |
| 3.3 vs 4.5.3 | 保留 `/api/v1/chat/**` 与 `/api/v1/analysis/agent/**` | 又暗示单一 `/api/v1/chat/stream` + `mode` | 明确：一个端点按 mode 分发，还是两个端点共用解析器 |
| 2.3 风险表 | “Spring AI 2.0 流式 + 工具调用风险低于 1.x” | 结论先行，缺 DashScope 兼容性验证 | 把“真实模型 + 真实 tool_calls”列入 P0 |

---

## 5. 建议的修订版路线

### 5.1 推荐阶段与门禁

| 阶段 | 内容 | 门禁 |
| --- | --- | --- |
| P0 版本决策 + 骨架 spike | A/B 决策；最小工程：Boot 版本 + AI 版本 + Sa-Token + Hibernate vector + DashScope 一次流式 + 一次工具调用 | 能启动、能流式、能调工具、`mvn dependency:tree` 干净；DashScope 的 streaming tool_calls 实测通过 |
| P1 空壳合仓 | 单 `Application`、单 `application.yml`、只保留 health；先解决 Bean/Config 冲突，不迁业务 | 单进程启动；`/actuator/health` 200；无 Bean 冲突 |
| P2 数据迁移 | `ragkb` → `platform`；MySQL → `sales` schema；Flyway；ID/序列/索引/布尔/两条原生 SQL；种子幂等 | 行数/金额/Top10/趋势一致；连续启动两次数据不重复；应用连 PG 启动 |
| P3 鉴权/用户 | 单 `AuthController`、`sys_user` 统一、`Principal`、会话 claims、4 角色矩阵 | 4 类角色登录/注册/降级/`/me`；权限矩阵测试全绿；跨用户会话 403 |
| P4 会话/记忆 | `conversation` schema、历史与记忆分表、归属校验、`ChatMemoryRepository`、迁移旧 KB 会话 | 两模式各 3 轮多轮；历史/记忆不重复；旧会话可读 |
| P5 工具/流式/图表 | `@Tool` 迁移、`ToolContext`/Principal、`status`/`chart` 事件、两个 `ChatClient` | 12 工具回归；SSE 事件顺序；图表事件；RAG 165 测试 + 评估基线 |
| P6 前端 | 单 client/单 store/单登录/单 SSE 解析、路由 IA、错误契约 | vitest + 4 角色路由 + 两模式 e2e |
| P7 清理 | 删 LangChain4j/MySQL/旧表/旧配置；文档同步 | `dependency:tree` 无 langchain4j/mysql；全量测试；启动无警告 |

### 5.2 版本方案 A/B

| 维度 | A：保守（推荐默认） | B：目标 |
| --- | --- | --- |
| Spring Boot | 3.5.11（现状） | 4.0.x / 4.1.x |
| Spring AI | 1.1.2（现状） | 2.0.3 |
| Sa-Token | 1.39.0（现状） | 1.46.0 + boot4 starter |
| Jackson | 2.x（现状） | 3.x（需适配） |
| Hibernate | 6.6.x（现状） | 7.1.8 |
| 测试栈 | JUnit 5（现状） | JUnit 6 |
| 工期 | 低 | +1~2 周（含适配/回归） |
| 论文表述 | “基于 Spring AI” | “基于 Spring AI 2.0” |
| 核心目标（单后端/单库/单鉴权/单 AI 框架） | 全部达成 | 全部达成 |

**建议**：如果论文/答辩没有硬性要求“Spring AI 2.0”，选 A。把 LangChain4j 换成 Spring AI 1.1.2 已经能满足“只保留一个 AI 框架”，且 `ChatClient`、`ToolContext`、`ChatMemoryRepository`、`entity()` 在 1.1.x 都有。选 B 的唯一理由是版本叙事，代价是 Boot 4 全家桶。

如果必须选 B：把 P0 spike 做实，并把 P3 拆成 3a（Boot 4 + Jackson 3 适配）和 3b（AI 2.0 + 工具/记忆），每步单独可运行。

### 5.3 施工前 checklist

- [ ] 决定 A/B，写进文档 1.1 与 4.2.8，删除矛盾版本
- [ ] 重写 4.2.8 依赖坐标（`spring-ai-starter-model-openai`，不加 pgvector starter）
- [ ] 列出 Bean/Config 合并清单（5 个同名组件 + `redisTemplate` + 两个 AuthController）
- [ ] 定 `Principal` 方案，列出 `SalesQueryService`/缓存/测试的改造面
- [ ] 定 `sys_user` 迁移与 id 映射（rep_id ↔ user_id）
- [ ] 定 Flyway + 幂等种子 + `setval`
- [ ] 定记忆方案（`ChatMemoryRepository` + 两套 `ChatClient` + 历史/记忆分表）
- [ ] 定 SSE 实现（MVC/WebFlux、status/chart 的产生方式）
- [ ] 定错误契约与路由 IA
- [ ] 修订阶段顺序与门禁（身份先于工具、数据先于会话）

---

## 6. 总体评价

文档的**架构判断是对的**：合并为模块化单体、单库单鉴权、按域分包，符合本科论文的叙事，也确实能消除两套鉴权/两套框架的重复。文档的结构（目标—方案对比—详细设计—迁移—阶段—测试—回滚）也完整。

但它目前更像“方案说明”，还不是“施工图”。真正落地前，至少要把本文的 7 个 P0 转成明确决策，并把 P3 从“改 12 个工具的注解”重新估算为“版本基座 + 身份链 + 记忆 + 流式 + 测试栈”的联动改造。否则最可能出现的结局是：P2 合仓后容器起不来，P3 改到一半发现权限链断了，P4 再回头改会话表。

**建议先做两件事**：一是版本决策（A/B），二是空壳合仓 + 冲突清单。这两件事做完，再决定后续排期，风险会可控得多。
