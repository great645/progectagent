# 03 · 销售数据分析智能体（sales-agent）

## 1. 角色与定位

面向销售团队的自然语言“问数”助手：用户用中文提问，LLM 通过 **LangChain4j 工具调用（Function Calling）** 选择查询工具，后端用 MySQL 聚合数据，返回文字结论或可直接渲染的 ECharts JSON。系统只读，不修改任何业务数据，也不做预测或通知。

## 2. Agent 装配

`SalesAgentConfig` 手动构建 `AiServices`（不使用 `@AiService` 自动装配）：

```java
AiServices.builder(SalesAgent.class)
    .chatModel(chatModel)                    // qwen3.7-max, temperature 0.1
    .streamingChatModel(streamingChatModel)  // 同上
    .tools(salesQueryTool, salesSummaryTool, salesTrendTool,
           chartGeneratorTool, anomalyDetectionTool)
    .beforeToolExecution(...)  // 日志：工具名 + 参数
    .afterToolExecution(...)   // 日志：结果长度
    .chatMemoryProvider(id -> MessageWindowChatMemory
        .builder().id(id).maxMessages(20).chatMemoryStore(mysqlStore).build())
    .build();
```

- `SalesAgent` 接口提供 `chat(...)`（同步）与 `chatStream(...)`（`TokenStream`），两者共用同一段 System Message。
- System Message 注入 `{{today}}`（`LocalDate.now()`），用于把“今天/本月/上季度/近 N 个月”解析成明确日期；并规定金额格式 `¥X,XXX`、中文回答、先结论后数据。
- **图表协议**：工具返回以 `CHART_JSON:` 开头的字符串时，模型必须先写一句描述，再原样输出完整 `CHART_JSON:{...}`，不得包代码块。前端 `EChartsRenderer` 解析该前缀并渲染。

## 3. 工具清单

所有工具方法位于 `tool/` 包，返回 `String`（直接作为工具结果喂给 LLM）。

### 3.1 `SalesQueryTool`
| 方法 | 用途 | 关键参数 |
| --- | --- | --- |
| `queryOrders` | 原始订单列表/订单数 | startDate、endDate、regionName、repId、limit（≤50） |

### 3.2 `SalesSummaryTool`
| 方法 | 用途 |
| --- | --- |
| `getTopReps` | 销售员业绩 TopN（≤20），可按大区 |
| `getRegionRanking` | 大区业绩排名 |
| `getTopProducts` | 产品畅销/滞销排名 |
| `getSalesSummary` | 时段总销售额、订单数等汇总 |

### 3.3 `SalesTrendTool`
| 方法 | 用途 |
| --- | --- |
| `calcMonthOverMonth` | 环比（未传对比期时按等长上一周期自动计算） |
| `calcYearOverYear` | 同比（去年同期） |
| `getMonthlyTrend` | 近 N 个月月度趋势 |

### 3.4 `ChartGeneratorTool`
| 方法 | 输出 |
| --- | --- |
| `generateLineChart` | 折线图（近 N 月趋势） |
| `generateBarChart` | 柱状图（按 region 或 rep 对比） |
| `generatePieChart` | 饼图（占比） |

统一返回 `CHART_JSON:{"title":...,"tooltip":...,"xAxis":...,"series":[...]}`。

### 3.5 `AnomalyDetectionTool`
| 方法 | 检测内容 |
| --- | --- |
| `detectAllAnomalies` | ① 大区订单量骤降；② 产品连续 N 天零销售（默认 5 天）；③ 销售员退单率异常；④ 销售员业绩骤降（默认跌幅 30%）= 结果按 HIGH/MEDIUM/LOW 排序，附对象、描述、建议 |

参数校验：`ToolInputValidator` 负责大区名白名单、TopN 范围等，防止模型传入非法参数。

## 4. 角色与数据隔离

`UserContext`（ThreadLocal）保存 `userId/username/role/regionId/repId`，由 `WebMvcConfig` 的拦截器从 Sa-Token Session 注入，请求结束清理。

`SalesQueryService` 的过滤规则：

| 角色 | 可见范围 | 强制行为 |
| --- | --- | --- |
| `SALES_REP` | 仅本人 | `repId=本人`，忽略 regionId；本人 repId 为空 → 拒绝 |
| `SALES_MANAGER` | 本大区 | `regionId=本人区域`；区域为空 → 拒绝 |
| `SALES_DIRECTOR` | 全公司 | 使用入参，可跨区 |
| 未知角色 | 无 | 返回空结果 |

实现上用 `-1L` 作为“拒绝”哨兵值（查询结果必然为空），并在结果后附加 `getPermissionScopeHint()` 文案，让模型向用户解释权限范围。

注册时申请 `SALES_MANAGER` / `SALES_DIRECTOR` 会被降级为 `SALES_REP`，并写 `pending_promotion=1`；服务端不信任客户端角色。

## 5. 记忆机制

`MysqlChatMemoryStore implements ChatMemoryStore`：按 `sessionId` 读写 `sa_chat_memory.messages`（JSON 序列化的消息列表），每条会话保留最近 20 条消息。服务重启后仍可继续多轮对话。删除会话时 `DELETE /agent/session/{sessionId}` 清理记忆。

## 6. 接口与流式

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/agent/chat` | 同步问答，返回 `{sessionId, reply, durationMs}` |
| POST | `/agent/chat/stream` | SSE：`token` / `done` / `error` |
| DELETE | `/agent/session/{sessionId}` | 清空会话记忆 |
| GET | `/agent/quick-questions` | 按角色返回侧边栏/欢迎快捷问题 |
| POST | `/auth/login`、`/auth/login-by-username`、`/auth/register`、`/auth/me`、`/auth/logout` | 账号体系 |
| POST | `/test/tool/*` | 各工具直连调试接口（ToolTestController） |

`SalesAgentStreamController` 用 `Flux.create` 包装 `TokenStream`，把 `onPartialResponse` 映射为 SSE token，`onCompleteResponse` 发 `[DONE]`，`onError` 发统一错误文案。

## 7. 快捷问题

`QuickQuestionController` 按角色返回不同的 `sidebar` 与 `welcome` 问法（专员“我的…”、经理“本大区…”、总监“全公司…”）。前端 `SalesChat.tsx` 登录后拉取，失败时回退到本地默认问题。角色由 `StpUtil.getSession()` 中的 `role` 解析。

## 8. 缓存

`SalesQueryCacheService.queryTotalAmountCached` 用 Redis 缓存“区域+日期区间”的总额，TTL 300 秒（`sales-agent.cache.query-ttl-seconds`）。当前主要供汇总类查询复用，工具是否走缓存由调用方决定。

## 9. 配置要点

```yaml
server.port: 8087
spring.datasource.url: jdbc:mysql://localhost:3306/sales_agent
spring.sql.init.mode: always          # 每次启动执行 schema.sql / data.sql
spring.jpa.hibernate.ddl-auto: update
langchain4j.open-ai.chat-model.model-name: qwen3.7-max
sa-token.token-name: sa-token         # 必须与前端 salesApi.ts 一致
app.auth.enabled: true                # false 时仅跳过登录校验，仍读取登录态
sales-agent.tool.anomaly-threshold-days: 5
sales-agent.tool.trend-drop-threshold: 0.3
```

## 10. 已知限制

- 无写操作、无预测、无消息推送（System Message 明确禁止）。
- 图表能力仅覆盖折线/柱状/饼图三类，复杂可视化需扩工具。
- 同步接口 `ToolTestController` 仅用于开发调试，生产应关闭或加权限。
- 记忆按会话 ID 存在 MySQL，不做向量记忆或摘要压缩；超长会话只保留窗口内消息。
- `data.sql` 为演示数据，金额/日期分布有限，评估智能体效果时需补充更真实的数据集。
