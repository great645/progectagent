# 八模块实测与 OA 请假验收

工作区为 `D:\AAAA-ProjectAgent-frontend-astra`，分支 `frontend/astra`，基线 `c5c3b355d8da0fc481a98a98a876df71fe54db15`。在已有新版、徽标、雾蓝主题和导航的未提交状态上增量修改。以下结论仅适用于重新打包的隔离版本。

## 按影响排序

1. **高 · 已修复**　V54 同一申请人同时发送两次相同标识的请假 POST，均返回 200，库中两条不同 ID。V55 后并发返回同一 ID，仅一条申请、一次 OA_SUBMIT。终审后重试返回原结果。同标识改内容返回 409，换标识可合法新建同内容的单据。
2. **中 · 已修复**　审批中心有权限处理却没有起止日期和天数。申请人能看到终态，但数据库已有三条处理记录，原申请列表未返回历史。现在列表、抽屉与确认框展示日期，申请人展开可见各节点处理人、时间、结果和意见。申请列表按后端指定人展示操作，最终权限仍由服务端判定。
3. **中 · 待定位**　此前提到的评估数据集 500 在下面的隔离场景未复现。不据此推断原环境已恢复。若原环境还有问题，需要对应请求路径、脱敏异常类型与迁移版本才能进一步对照。未接入原库、未运行模型、未改智能助手。
4. **低 · 已修复**　原 OA 输入关键词后刷新恢复成空串。两页现按当前标签页、账号与页面保存筛选。表单标明起止必填、默认按自然日含首尾，提交前校验。HTTP 错误和异常业务响应不提示成功。
5. **边界**　请假仅记录结果，未接考勤，表单和展开结果均明示。样例库没有两票制风险项，不能验证真实风险处置。未进行真实审批、付款、发薪、库存更新或权限配置。

## 浏览器复现表

每行按对应合成用户从 `/login` 进入。使用 Edge、同一份新版 Vite 页面、真实 Spring 接口与 PostgreSQL，无 mock。角色为实际登录响应值。表中给出每个模块的一条操作路径，不代表验证过其余页面或全部权限。

| 模块与页面 | 岗位 | 操作与复现步骤 | 期望 | 实测与分类 |
|---|---|---|---|---|
| 协同办公 `/oa`、`/approval-center` | MEMBER → DEPT_MANAGER 两人 → HR | 发起请假，三人依次选「待我审批」、搜索标题、刷新、查看审批链并通过，申请人刷新展开 | 仅当前节点可以处理，历史与终态一致 | 已修复。双击 1 个请求、1 张单，过程 PENDING → PENDING → APPROVED，RECORDED，3 条意见 |
| 终端预警 `/terminal-review` | SUPPLY_CHAIN | 从默认风险队列切换「全部可适用」，搜索终端并选中记录 | 显示发票链证据和复核输入框 | 查证通过。120 条中合规 36、不适用 84，待核 0 属样本缺口，未提交复核 |
| 销售与绩效 `/sales-performance` | SALES_DIRECTOR | 选一名销售代表，再打开「公式说明」 | 缩小匹配范围并展示绩效口径 | 通过，匹配 1 / 2，公式说明打开 |
| 财务中心 `/finance` | FINANCE | 切换「预算执行」 | 有口径说明和执行明细 | 通过，样例期间 2026-11，有表格行 |
| 供应链 `/supply-chain/inventory` | SUPPLY_CHAIN | 用不存在的批号搜索，再输入表中首个批号 | 无匹配时清空，再命中指定批号 | 通过，接口 20 行，空态和命中均验证 |
| 基础资料 `/org` | HR | 搜索 qa_staff，点击姓名 | 抽屉显示对应员工档案 | 通过，成功打开正确档案 |
| 智能助手 `/eval` | MEMBER | 选「评估数据集」和「QA公开制度」 | 题集能读取并展示 | 通过。GET /api/v1/eval/940001/dataset 返回 200，引用 ID 非空、空数组、NULL 三题均显示 |
| 平台治理 `/audit` | HR | 搜索 OA_APPROVE | 可追溯相应处理人 | 通过，命中主管和 HR，独立 SQL 核对一次提交、三次审批、一次记录 |

## OA 变更与证据

- `OaRequestService.java` 和 `ApprovalCenterService.java` 保留原路由、事务、审批授权与审计。只向申请人自己的请假记录附已决历史。审批中心补请假日期与天数。已有链路能流转，原问题集中在重复写入、信息缺失和筛选丢失。
- 既有迁移最高为 V54。新增 `platform-server/src/main/resources/db/migration/V55__oa_leave_submission_key.sql`。同一申请人的提交标识由 PostgreSQL 唯一索引约束，以保证并发或响应丢失后重试仍可找到原单。旧数据、旧客户端和其他申请类型可为空。重放不新增步骤与审计，原序列可能跳号。未修改历史 SQL，未对现用数据库执行迁移。
- `OaRequestPage.tsx`、`ApprovalCenterPage.tsx`、`useApprovalFilter.ts`、`oaApi.ts` 和 `oaApi.test.ts` 处理同一草稿防重、确认结果、明细与筛选。相同表单在未关闭的草稿内重试沿用标识，明确取消、刷新重填或重新发起视为新申请。旧后端不支持持久防重与新增响应字段，本次未切换现有服务。
- 预期失败均在隔离环境验证。普通成员进审批中心、同事代批、后续主管抢先批、申请人自批均为 403。日期反向 400。审批意见 501 字在浏览器触发 400，无成功消息，仍为第一步。主管驳回后申请人看到一条已决意见，无 RECORDED，后续再处理 409。HTTP 200 携带失败业务码仅由 Vitest 单测覆盖。
- 同目录 `baseline.txt` 为 V54 真实 HTTP/SQL 输出，`filter-before.txt` 为前端修复前的浏览器实测摘录，`verified.txt` 为最终运行输出。日志中 NON-2XX 和 400 为上述负向用例。四组前端 34 项、五组后端 37 项全通过，两端构建成功。Vite 提醒部分包大于 500 kB、浏览器兼容数据可更新。

## 在 wei 复现

Windows PowerShell。使用当前工作区已安装的 npm 依赖、Edge、Maven 离线缓存和 JDK 21。Playwright Core 1.55.0 已位于 `unified-front/node_modules/.ui-check/node_modules`。若重装依赖后缺失，在 unified-front 下执行 `npm.cmd install --prefix node_modules/.ui-check --no-save --package-lock=false playwright-core@1.55.0`。需要 PostgreSQL 16 含 pgvector、pgcrypto 和 Redis。二进制默认路径见 run.mjs，可通过 QA_PGBIN、QA_JAVA 和 QA_REDIS 指定。

```powershell
Set-Location 'D:\AAAA-ProjectAgent-frontend-astra\platform-server'
$env:JAVA_HOME='D:\jdks\jdk21'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
$env:MAVEN_OPTS='-Dfile.encoding=UTF-8'
mvn.cmd -B -o -ntp "-Dtest=OaRequestServiceTest,OaPromotionChainTest,ApprovalCenterOaLinkTest,ApprovalCenterUnifiedTest,ApprovalRouteServiceTest" package
if ($LASTEXITCODE -ne 0) { throw '后端打包失败' }
Set-Location ..\unified-front
npm.cmd test
if ($LASTEXITCODE -ne 0) { throw '前端测试失败' }
npm.cmd run build
if ($LASTEXITCODE -ne 0) { throw '前端构建失败' }
node qa/isolated/run.mjs
if ($LASTEXITCODE -ne 0) { throw '隔离验收失败' }
```

`run.mjs` 检查回环端口空闲，在 platform-server/target 下新建随机临时目录和空集群，核对 data_directory 与库名，运行 Flyway 与项目自带样例，退出时停止本轮进程、删除本轮临时集群。Vite 31949 仅代理至 Spring 18086，PostgreSQL 55483、Redis 16396。无须启动或停止日常 3000/8080。

`checks.mjs` 在新库中生成随机密码和 8 名合成员工，员工 ID 与登录 ID 不同。直属上级、部门负责人分设两个账号，临时库请假路由中原有固定 HR 席位绑定到合成 HR，保留 MANAGER → DEPT_HEAD → HR 和现有去重规则。销售总监绑定样例大区。HTTP 和 SQL 断言完成后运行 `browser.mjs`，由新浏览器上下文分别登录，不借用本机用户会话。浏览器仅放行隔离地址的读取、登录和 OA 提交/审批。
