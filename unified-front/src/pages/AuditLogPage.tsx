import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Button, Card, Input, Select, Table, Tag } from 'antd';
import { useApprovalFilter } from '@/utils/useApprovalFilter';
import { auditApi } from '@/api/auditApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const OP_LABEL: Record<string, string> = {
  ACCEPTANCE_RECHECK: '全局验收复查',
  TOB_CUSTOMER_HANDOFF: '客户交接',
  LOGIN: '登录',
  PO_CREATE: '采购单创建',
  PO_APPROVE: '采购单审批',
  PO_CLOSE: '采购单关闭',
  GRN_CREATE: '登记收货',
  GRN_RELEASE: '入库放行',
  GRN_REJECT: '入库驳回',
  TWO_INVOICE_TICKET_TRANSFER: '两票制工单转派',
  TWO_INVOICE_TICKET_CLOSE: '两票制工单关闭',
  TWO_INVOICE_REOPEN: '两票制重开',
  TOB_ORDER_CREATE: '销售订单创建',
  TOB_ORDER_CONFIRM: '销售订单确认',
  TOB_ORDER_CANCEL: '销售订单取消',
  TOB_ORDER_COMPLETE: '销售订单完成',
  TOB_ORDER_RETURN: '销售订单退货',
  TOB_CUSTOMER_CREATE: '客户创建',
  TOB_CUSTOMER_UPDATE: '客户变更',
  TOB_CREDIT_HOLD: '信用冻结',
  TOB_CREDIT_RELEASE: '信用解冻',
  OA_LEAVE_RECORD: '请假审批记录',
  OA_PERMISSION_RECORD: '权限申请记录',
  OA_PROMOTION_WRITEBACK: '晋升回写',
  OA_SALARY_WRITEBACK: '调薪回写',
  OA_OTHER_RECORD: '其他申请记录',
  APPROVAL_ACTION: '审批操作',
  TWO_INVOICE_REVIEW: '两票制复核',
  PAYROLL_CREATE: '工资调整创建',
  PAYROLL_FINANCE_APPROVE: '工资调整-财务',
  PAYROLL_MANAGEMENT_APPROVE: '工资调整-管理层',
  PAYROLL_BATCH_CREATE: '支付批次创建',
  PAYROLL_BATCH_SUBMIT: '支付批次提交',
  PAYROLL_BATCH_FINANCE_APPROVE: '支付批次审批',
  PAYROLL_BATCH_DISPATCH: '投送财会',
  BUDGET_PROPOSE: '预算建议',
  BUDGET_FINAL_APPROVE: '预算最终审批',
  BONUS_MONTHLY_GENERATE: '月度奖金生成',
  BONUS_ANNUAL_GENERATE: '年终奖生成',
  RATING_DEPT_APPROVE: '评级-部门主管',
  RATING_FINANCE_APPROVE: '评级-财务主管',
  ANNUAL_BONUS_APPROVE: '年终奖-管理层',
  OA_SUBMIT: 'OA 提交',
  OA_APPROVE: 'OA 审批',
  RAW_TABLE_READ: '原始表读取',
  ORG_EMPLOYEE_CREATE: '新增员工',
  ORG_EMPLOYEE_UPDATE: '修改员工',
  REGISTER: '注册账号',
  FEFO_ALLOCATE: 'FEFO 出库',
  ALERT_ACK: '关闭预警',
  RECALL_CREATE: '创建召回',
  RECALL_CLOSE: '关闭召回',
  PRODUCTION_REPORT_CREATE: '生产报工',
  QUALITY_INSPECTION_CREATE: '质量检验',
};

function detailText(detail: any, message?: string) {
  if (message) return message;
  if (!detail) return '—';
  if (typeof detail === 'string') {
    try {
      return JSON.parse(detail).message || detail;
    } catch {
      return detail;
    }
  }
  return detail.message || JSON.stringify(detail);
}

export default function AuditLogPage() {
  const { message } = App.useApp();
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [businessKey, setBusinessKey] = useApprovalFilter<string>('businessKey', '');
  const [keyword, setKeyword] = useApprovalFilter<string>('keyword', '');
  const [role, setRole] = useApprovalFilter<string>('role', '全部');

  const load = useCallback(() => {
    setLoading(true);
    auditApi.logs(300, businessKey)
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('操作日志加载失败'))
      .finally(() => setLoading(false));
  }, [message, businessKey]);

  useEffect(() => { load(); }, [load]);

  const filtered = useMemo(() => rows.filter((r) => {
    const k = keyword.trim().toLowerCase();
    const text = `${r.username} ${r.operation} ${OP_LABEL[r.operation] || ""} ${r.resource} ${r.resource_id ?? ""} ${detailText(r.detail, r.message)}`.toLowerCase();
    return (role === '全部' || r.role === role) && (!k || text.includes(k));
  }), [rows, keyword, role]);

  const users = new Set(rows.map((r) => r.username)).size;
  const ops = new Set(rows.map((r) => r.operation)).size;

  return (
    <div>
      <PageHeader
        title="全员操作日志"
        subtitle="按工号或业务编号检索全部日志，再筛选最近 300 条匹配记录。"
        extra={<Tag color="blue">审计留痕</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="日志条数" value={rows.length} />
        <MetricCard label="操作人" value={users} tone="blue" />
        <MetricCard label="操作类型" value={ops} tone="violet" />
        <MetricCard label="最近操作" value={rows[0]?.username || '—'} hint={OP_LABEL[rows[0]?.operation] || rows[0]?.operation || ''} tone="green" />
      </div>

      <Card className="!mt-4" title="操作明细" styles={{ body: { padding: 12 } }}>
        <div className="flex flex-wrap items-center gap-2 mb-3">
          <Input.Search defaultValue={businessKey} allowClear placeholder="全库查工号或业务编号" onSearch={v => setBusinessKey(v.trim())} style={{width:260}} />
          <Input
            allowClear
            placeholder="搜索用户 / 操作 / 资源 / 内容"
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            style={{ width: 320 }}
          />
          <Select
            value={role}
            onChange={setRole}
            style={{ width: 160 }}
            options={['全部', 'ADMIN', 'FINANCE', 'MANAGEMENT', 'SUPPLY_CHAIN', 'HR', 'DEPT_MANAGER', 'SALES_DIRECTOR', 'SALES_MANAGER', 'SALES_REP', 'MEMBER']
              .map((x) => ({ label: x === '全部' ? '全部角色' : x, value: x }))}
          />
          <Button onClick={() => { setRole('全部'); setKeyword(''); }}>清除筛选</Button>
          <Button loading={loading} onClick={load}>刷新</Button>
          <span role="status">匹配 {filtered.length} 条</span>
        </div>
        <Table key={JSON.stringify([keyword, role])} scroll={{ x: 1140 }}
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={filtered}
          pagination={{ pageSize: 15, showSizeChanger: false }}
          columns={[
            { title: '时间', dataIndex: 'created_at', width: 170, render: (v: string) => v ? String(v).replace('T', ' ').slice(0, 19) : '—' },
            { title: '操作人', dataIndex: 'username', width: 110 },
            { title: '角色', dataIndex: 'role', width: 120, render: (v: string) => <Tag>{v}</Tag> },
            { title: '操作', dataIndex: 'operation', width: 170, render: (v: string) => <Tag color="blue">{OP_LABEL[v] || v}</Tag> },
            { title: '资源', dataIndex: 'resource', width: 190 },
            { title: '资源ID', dataIndex: 'resource_id', width: 90 },
            { title: '内容', render: (_v, r: any) => detailText(r.detail, r.message) },
          ]}
        />
      </Card>
    </div>
  );
}
