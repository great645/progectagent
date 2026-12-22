from pathlib import Path

plan = Path(r"D:\AAAA-ProjectAgent\docs\pharma-platform-development-plan.md")
t = plan.read_text(encoding="utf-8")
start = t.index("## 5. 数据库迁移计划")
end = t.index("**RawTableService**", start)
table = """## 5. 数据库迁移计划（V13~V24）

| 版本 | 已落地/计划内容 | 关键表或动作 | 风险控制 |
| --- | --- | --- | --- |
| V13（已落地） | 组织/主数据/权限/两票制基础 + 品牌统一 | 扩展 11 张 V7 表；新增 `org.*`、`md_terminal_alias`、`tw.two_invoice_policy`、`tw.invoice_chain`、`biz_approval_step`、`audit.operation_log`；历史 `华康` 数据更新 | 全部新列可空/有默认；不移动 schema；先备份 |
| V14（已落地） | 终端两票制核验与复核 | 预警记录增加复核字段；`tw.disposal_ticket`；补齐终端档案、发票链演示数据 | 只读历史表不改；供应链/财务尚未开始 |
| V15–V17（已落地） | 品牌清理与发票链修正 | 清理“中华人康医药药房/医院”双词；重建 2 层发票链、三票样例、3PL 样例 | 保证演示结论可解释 |
| V18（已落地） | 供应链核心 | `sc.supplier_qualification`、`sc.outbound_delivery`、`sc.outbound_delivery_batch`、`sc.return_order`、`sc.recall_task`、`sc.replenishment_plan`、`sc.supplier_eval`；扩展 `sc_inventory` / `sc_purchase_order` | 批次表引用 `sc_inventory.id`；出库批次引用 inventory id |
| V19（已落地） | 补货建议演示与低库存阈值 | `sc.replenishment_plan` 种子；低库存阈值 6000 | 不改变真实阈值时需参数化 |
| V20（已落地） | 财务/绩效核心 | `fin_invoice` 扩展；`fin.ap_payable`、`fin.payroll_adjustment`、`fin.payment_plan`、`perf.*`、`sales.customer_assignment` | `fin_invoice` 就地扩展；奖金入账幂等键/乐观锁 |
| V21（已落地） | 11 月财务/绩效演示数据 | 新增 8 张发票、费用、预算、工资调整、支付计划、目标计划 | 演示数据，不覆盖真实发票 |
| V22（已落地） | 绩效目标差异化 | 不同代表目标系数不同，避免达成率全部 90.91% | 真实目标由企业导入 |
| V23（已落地） | 工资调整示例与奖金对齐 | 张磊奖金 462 元对齐工资调整/支付计划 | 审批后写入，不伪造已支付 |
| V24（下一步） | AI 跨域工具与全局验收 | 财务/销售/供应链/组织工具、越权矩阵、金额一致性验收 | 工具内角色校验；AI 不直接算数 |

"""
plan.write_text(t[:start] + table + t[end:], encoding="utf-8")

spec = Path(r"D:\AAAA-ProjectAgent\docs\pharma-platform-evolution-spec.md")
lines = spec.read_text(encoding="utf-8").splitlines()
for i, line in enumerate(lines):
    if line.startswith("5. V18："):
        lines[i] = "5. V18：供应链核心（批次/出库/GRN/召回/供应商绩效）；V19 补货建议与低库存阈值演示。"
    elif line.startswith("6. V19："):
        lines[i] = "6. V20：财务/绩效表；V21 财务/绩效演示数据；V22 绩效目标差异化；V23 工资调整与奖金对齐。`fin_invoice.sales_order_id` 和 `outbound_delivery_id` 通过外键或显式校验建立关联；奖金追回台账引用 `fin.payroll_adjustment.id`。"
    elif line.startswith("7. V20："):
        lines[i] = "7. V24：仅当所有代码已切换到新查询后，才评估把表 `SET SCHEMA`；若执行，必须先建 `public` 兼容视图并跑全量回归。毕业设计阶段**默认不做 schema 迁移**。"
spec.write_text("\n".join(lines) + "\n", encoding="utf-8")
print("patched")
