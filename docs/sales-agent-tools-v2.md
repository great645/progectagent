# 销售分析 Agent Tools v2

> 参考：`docs/只读，不可修改/开题报告.docx`、`docs/只读，不可修改/毕业论文任务书模板（软件开发、软件测试、游戏类方向）.docx`
> 目标：从“订单/排名/趋势/图表”四类老工具，升级为“六项指标 + 归因诊断 + 文档证据 + 图表”的销售分析 Agent。

## 1. 六项指标口径

| 指标 | 计算口径 |
| --- | --- |
| 销售额 | `SUM(amount)`，只统计 `COMPLETED` |
| 订单量 | `COUNT(*)`，只统计 `COMPLETED` |
| 客单价 | 销售额 / 订单量 |
| 毛利率 | `SUM(profit) / SUM(amount) * 100%`，只统计 `COMPLETED` |
| 退货率 | `REFUNDED / (COMPLETED + REFUNDED) * 100%` |
| 目标达成率 | 销售额 / 大区月度目标销售额 * 100%；目标见 `sales.sales_target` |

## 2. 工具清单

### `queryMetrics`

查询指定区间的六项指标，并自动对比上一个等长周期；整月区间按上一个自然月对比。

参数：`startDate`、`endDate`、`regionName?`、`productName?`、`repId?`。

### `rankSales`

按 `REGION / REP / PRODUCT` 排名，指标可选 `SALES / ORDERS / GROSS_MARGIN / REFUND_RATE`。

### `analyzeTrend`

按月输出销售额、订单量、客单价、毛利率、退货率。

### `diagnoseAnomaly`

异常诊断 + 贡献度分解 + 事件知识库匹配。

- 阈值：销售额环比下降 ≥ 10%、退货率 > 10%、毛利率下降 ≥ 3 个百分点、目标达成率 < 90%
- 贡献度：按大区或产品拆解销售额变化，取拖累最大的前 3 项
- 事件匹配：促销、节假日、调价、断供、政策；命中后标记为“外部扰动候选”，未命中则按经营异常下钻
- 数据来源：`sales.sales_target`、`sales.sales_event`

### `generateSalesChart`

生成 `LINE / BAR / PIE` 的 ECharts option，经 `SalesToolCallback` 转为结构化 `chart` SSE 事件；正文不输出 JSON。

### `searchKnowledge`

把 RAG 作为 Agent 工具，检索销售手册、退货/售后政策、产品文档、渠道政策，返回带文档名/章节/页码的片段。

- 可访问知识库由 `KnowledgeBaseService.listAccessible()` 计算后通过 `ToolContext.kbIds` 传入
- 多知识库检索已修复 RRF 排序：按“每库第1名、每库第2名……”交错，避免第一个库霸榜

## 3. 自动路由

`POST /api/v1/chat/stream` 不传 `mode` 时：

```text
销售关键词 + 有销售权限 → DATA Agent（同时带知识库工具，可做混合问答）
纯文档意图 → DOC
ADMIN → 数据 + 文档
SALES_* → 销售数据 + 公开知识库
MEMBER → 文档；问销售数据返回 403
```

显式 `mode=DOC|DATA` 仍兼容。

## 4. 预设问题（聊天页展示）

- 经营总览：2026年5月六项指标、目标达成率低于90%的大区
- 区域/产品/排名：各大区销售额排名 + 柱状图、Top5 产品、客单价/退货率对比
- 趋势与对比：2025年12月—2026年5月趋势折线图、5月 vs 4月
- 异常诊断：2026年3—5月异常、华北区3月下滑归因、华南区断供影响
- 文档与制度：销售手册退货/售后条款、退货率>10%的处理依据
- 数据+文档：结合销售手册和5月数据判断华东区退货率、按目标给经营建议

预设问题定义在 [UnifiedChatPage.tsx](../unified-front/src/pages/UnifiedChatPage.tsx) 的 `PRESET_GROUPS`，点击直接发送。

## 5. 数据与事件演示

V6 迁移新增：

- `sales.sales_target`：按大区、月份维护目标（演示值 = 当月实际销售额 × 110%）
- `sales.sales_event`：双11、春节、华东渠道政策、华北竞品降价、华南家电断供

演示文档：[docs/demo/sales-handbook.md](demo/sales-handbook.md)，可上传到“销售制度库”知识库后验证文档/混合问答。

## 6. 旧工具说明

`SalesQueryTool`、`SalesSummaryTool`、`SalesTrendTool`、`ChartGeneratorTool`、`AnomalyDetectionTool` 保留为旧版兼容/开发调试入口，不再注册到默认 `dataChatClient`。新版只注册 `SalesInsightTool` + `KnowledgeSearchTool`。
