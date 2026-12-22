from pathlib import Path

p = Path(r"D:\AAAA-ProjectAgent\docs\pharma-platform-evolution-spec.md")
lines = p.read_text(encoding="utf-8").splitlines()

# 3.2 two-invoice block
start = next(i for i, line in enumerate(lines) if "**新增两票制与多轨渠道规则**" in line)
end = next(i for i in range(start + 1, len(lines)) if "3. **规则事实" in lines[i])
new_block = """    - **新增两票制与多轨渠道规则（政策驱动，不硬编码“二级商=三票”）**：
      - 新增 `tw.two_invoice_policy`：按 `province_code`、`terminal_type`、`drug_category`、`effective_from/to` 配置最大开票层级（通常公立医院为 2 票；院外/零售可配置为“不限制”或按地方细则），以及 `allow_3pl_no_invoice`、`allow_group_internal_transfer`、`allow_manufacturer_affiliate`、`allow_import_agent`、`max_internal_invoices`、`legal_basis`。
      - 新增 `tw.invoice_chain`：记录每个终端/产品的实际链路上游、开票主体、受票主体、发票号、发票日期、金额、票据类型（SALES_INVOICE / LOGISTICS_ONLY / INTERNAL_TRANSFER）和证据来源。
      - 规则先按终端类型与省份读取政策；对 `PUBLIC_HOSPITAL` 且政策上限为 2 时，按“实际开票层级”而非上游角色判断：若发票链存在 >2 次购销发票且无集团内部调拨/视同生产/委托配送等有效豁免证据，触发`两票制层级超限（高风险）`；若豁免证据齐全，输出`豁免通过`并保留依据。
      - 视同生产企业/集团内部调拨不自动放行：必须匹配 `is_manufacturer_affiliate`/`is_import_agent`/`parent_partner_id`/授权文件，并记录审批快照；缺证据时输出 `DATA_GAP`（转人工核验），不直接判高风险。
      - 院外零售、DTP、民营医院等按省级政策判断，不得套用公立医院两票制硬规则；跨区窜货按实际授权大区判断，商业压货按库存/纯销比判断。
      - **跨区窜货识别**：实际流向终端所属大区 ≠ 供货一级商/二级商授权大区 → 触发`疑似跨区窜货（高风险）`。
      - **商业压货识别**：联动供应链商业流转台账，当一级商/二级商期末库存与近 3 月终端纯销月均比值 `> 2.5`，且终端扫码环比未同步放大时 → 触发`渠道压货预警`。""".splitlines()
lines[start:end] = new_block

# 3.3 canonical AR table
for i, line in enumerate(lines):
    if "对接销售开票（`fin.ar_invoice`）" in line:
        lines[i] = line.replace("对接销售开票（`fin.ar_invoice`）", "对接销售开票（`public.fin_invoice`，含红冲/贷记单）")

# 3.3 add explicit bridge after revenue bullet
idx = next(i for i, line in enumerate(lines) if "对接销售开票（`public.fin_invoice`" in line)
lines.insert(idx + 1, "    - **单据桥接**：`sales_order.id` → `sc.outbound_delivery.sales_order_id` → `sc.outbound_delivery_batch.inventory_batch_id` → `sc.inventory_batch.batch_no/expiry_date`；`public.fin_invoice.outbound_delivery_id` 回写同一出库单，财务按批次加权成本计算毛利，避免“无批次号只能估成本”。")

# 3.6 permission migration concrete
start = next(i for i, line in enumerate(lines) if "扩展 `UserContext.UserInfo` 或并行引入 `OrgDataScope`" in line)
new_permission = """   - **现状审计**：代码库存在两个 `UserContext`：`com.jiangwei.ragkb.security.UserContext`（ThreadLocal 的 userId/departmentId/role）与 `com.jiangwei.salesAgent.security.UserContext.UserInfo`（含 regionId/repId，供销售工具使用）。不能直接替换，需做兼容适配。
   - **目标模型**：新增 `OrgDataScope`（`userId, role, companyId, regionIds, deptId, positionId, titleId, partnerIds, maskedFields, scopeVersion`），作为新模块唯一权限入参。
   - **兼容策略**：`SalesToolCallback` 在构造 `ToolContext` 时，同时写入原 `UserInfo`（保留 `regionId`/`repId` 供旧工具和单测）与 `OrgDataScope`；旧 `UserInfo.regionId` 仅作为 `regionIds` 的单元素兼容视图，禁止新代码读取。
   - **原生 SQL 强制**：新增 `ScopedJdbcTemplate.query(sql, params, scope, scopeColumns)`；`scopeColumns` 声明本次查询涉及的 `company_id/region_id/dept_id/owner_emp_id`，缺失则直接异常；新代码禁止直接注入 `JdbcTemplate`。用 ArchUnit 规则禁止 `com.jiangwei.platform.*` 新模块直接引用 `JdbcTemplate`。
   - **测试**：保留现有销售单测，新增 8 角色 × 5 种 scope 的矩阵测试，验证 JPA、ScopedJdbcTemplate、AI 工具、导出四条路径均不能越权。""".splitlines()
# This replaces only the single line; following sub-bullets may remain and duplicate. Remove following bullets until next numbered item "2. **角色隔离".
endperm = next(i for i in range(start + 1, len(lines)) if "2. **角色隔离的跨域工具矩阵**" in lines[i])
lines[start:endperm] = new_permission + [""]

p.write_text("\n".join(lines) + "\n", encoding="utf-8")
print("patched", p, len(lines))
