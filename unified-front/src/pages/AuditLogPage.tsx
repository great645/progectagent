import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Card, Input, Select, Table, Tag } from 'antd';
import { auditApi } from '@/api/auditApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const OP_LABEL: Record<string, string> = {
  LOGIN: '登录',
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
  const [keyword, setKeyword] = useState('');
  const [role, setRole] = useState('全部');

  const load = useCallback(() => {
    setLoading(true);
    auditApi.logs(300)
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('操作日志加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const filtered = useMemo(() => rows.filter((r) => {
    const k = keyword.trim().toLowerCase();
    const text = `${r.username} ${r.operation} ${r.resource} ${detailText(r.detail, r.message)}`.toLowerCase();
    return (role === '全部' || r.role === role) && (!k || text.includes(k));
  }), [rows, keyword, role]);

  const users = new Set(rows.map((r) => r.username)).size;
  const ops = new Set(rows.map((r) => r.operation)).size;

  return (
    <div>
      <PageHeader
        title="全员操作日志"
        subtitle="谁在什么时候对哪个模块做了什么；关键审批、工资、预算、两票制复核操作留痕"
        extra={<Tag color="blue">审计留痕</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="日志条数" value={rows.length} />
        <MetricCard label="操作人" value={users} tone="blue" />
        <MetricCard label="操作类型" value={ops} tone="violet" />
        <MetricCard label="最近操作" value={rows[0]?.username || '—'} hint={rows[0]?.operation || ''} tone="green" />
      </div>

      <Card className="!mt-4" title="操作明细" styles={{ body: { padding: 12 } }}>
        <div className="flex flex-wrap items-center gap-2 mb-3">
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
        </div>
        <Table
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
