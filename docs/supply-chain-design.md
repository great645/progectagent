# 供应链模块设计：上游资源、生产与质量追溯

> 企业：中华人康医药（化名）
> 范围：本公司上游原材料、供应商、入库验收、生产报工、出库、质量追溯与库存预警

## 1. 业务定位

本系统里的“供应链”不是只看出库，而是覆盖：

```text
供应商
→ 原料采购
→ 入库验收
→ 生产工单 / 生产报工
→ 成品批次 / 质量放行
→ 库存与效期
→ 销售出库
→ 终端追溯
```

目标是解决：

- 原料批次与成品批次脱节，发生质量问题时无法正反向追溯；
- 入库只看数量、不看证照/质量状态，过期或隔离物料可能流入生产；
- 生产报工与库存、销售出库不一致；
- 近效期、低库存、质量 HOLD 没有统一预警；
- 供应商首营资质过期后仍可采购/收货。

## 2. 核心数据模型

```text
sc.material               原料主数据（原料药/辅料/包材）
sc.inbound_receipt        入库验收单
sc.inbound_receipt_line   入库原料批次
sc.production_order       生产工单
sc.production_report      生产报工记录（成品批号）
sc.quality_inspection     质量检验/放行
sc.quality_trace          批次追溯链路
sc.inventory_alert        库存/效期/质量预警
public.sc_inventory       成品库存批次
sc.outbound_delivery      销售出库单
sc.outbound_delivery_batch 出库批次明细
```

## 3. 质量追溯

### 正向追溯

```text
原料供应商
→ 原料批次
→ 生产工单
→ 成品批号
→ 质量放行
→ 销售出库
→ 终端客户
```

### 反向追溯

```text
终端/成品批号
→ 销售出库单
→ 成品批次
→ 生产报工
→ 原料批次
→ 供应商/入库验收
```

页面 `/supply-chain` 的“质量追溯”页签支持按成品批号查询，展示：

- 生产工单
- 原料批次
- 质量检验结果
- 成品去向（销售订单/出库单）

当前演示批次：`B20260101`、`B20260115`。

## 4. 库存预警

预警类型：

```text
NEAR_EXPIRY          近效期
QUALITY_HOLD         质量隔离/HOLD
LOW_STOCK            低库存
EXPIRED_QUALIFICATION 供应商资质过期
```

严重度：

```text
HIGH / MEDIUM / LOW
```

处理方式：

```text
打开 → 业务确认 → 关闭
```

当前 `/supply-chain` 页面可查看预警并关闭；真实上线应把预警与采购、收货、出库流程做硬阻断。

## 5. 生产报工

生产报工记录：

```text
生产工单
成品批号
报工数量
原料批次
操作人
报工日期
质量状态
```

系统用生产报工把原料批次与成品批次关联起来；后续可继续扩展：

- 物料消耗/BOM 倒冲；
- 工序报工；
- 生产偏差；
- 成品入库自动生成。

## 6. 页面

```text
/supply-chain
  库存批次
  原料与入库
  生产报工
  质量追溯
  库存预警
  首营资质
  采购订单
  补货建议
  召回任务
  供应商绩效
```

## 7. 接口

```text
GET  /api/v1/sc/overview
GET  /api/v1/sc/materials
GET  /api/v1/sc/inbound-receipts
GET  /api/v1/sc/production-orders
GET  /api/v1/sc/production-reports
GET  /api/v1/sc/quality-inspections
GET  /api/v1/sc/inventory-alerts
GET  /api/v1/sc/trace/{batchNo}
POST /api/v1/sc/inventory-alerts/{id}/ack
```

## 8. 当前边界 / P1

- 生产报工目前是演示数据，未接车间 MES/EBS；
- 原料 BOM 倒冲和成品入库自动生成未实现；
- 质量追溯只覆盖已建立的批次链路，历史批次需补录；
- 供应商资质过期目前有预警，但采购/收货硬阻断仍需继续接入；
- 省市级监管追溯接口未接入。
