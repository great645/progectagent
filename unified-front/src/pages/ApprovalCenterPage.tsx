import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Button, Card, Input, Segmented, Table, Tag } from 'antd';
import { CheckOutlined, CloseOutlined } from '@ant-design/icons';
import { approvalApi } from '@/api/approvalApi';
import { payrollApi, bonusApi, budgetApi } from '@/api/financeWorkflowApi';
import { oaApi } from '@/api/oaApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';

const STATUS: Record<string, { color: string; label: string }> = {
  PENDING: { color: 'orange', label: '审批中' },
  PENDING_FINANCE: { color: 'orange', label: '审批中' },
  PENDING_MANAGEMENT: { color: 'blue', label: '审批中' },
  PENDING_DEPT: { color: 'orange', label: '审批中' },
  PENDING_SHAREHOLDER_CEO: { color: 'purple', label: '审批中' },
  APPROVED: { color: 'green', label: '已通过' },
  DISPATCHED: { color: 'green', label: '已通过' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
  PAID: { color: 'green', label: '已发放' },
  FAILED: { color: 'red', label: '发放失败' },
  DRAFT: { color: 'default', label: '草稿' },
};

const CATEGORY: Record<string, string> = {
  FINANCE: '财务审批',
  PERFORMANCE: '业务审批',
  BUSINESS: '业务审批',
  OA: 'OA审批',
};

function money(v: any) {
  if (v === null || v === undefined || v === '') return '—';
  return `¥${Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

function time(v: any) {
  return v ? String(v).replace('T', ' ').slice(0, 19) : '—';
}

export default function ApprovalCenterPage({ mode = 'all' }: { mode?: 'all' | 'finance' }) {
  const { message } = App.useApp();
  const role = useAuthStore((s) => s.user?.role || '');
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [status, setStatus] = useState('ALL');
  const [category, setCategory] = useState(mode === 'finance' ? 'FINANCE' : 'ALL');
  const [keyword, setKeyword] = useState('');
  const [comment, setComment] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    approvalApi.center().then((res) => setRows(res.data.data || []))
      .catch(() => message.error('审批中心加载失败')).finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const filtered = useMemo(() => rows.filter((r) => {
    const categoryOk = category === 'ALL'
      || (category === 'BUSINESS' ? ['BUSINESS', 'PERFORMANCE'].includes(r.category) : r.category === category);
    if (!categoryOk) return false;
    const statusOk = status === 'ALL' || (status === 'PENDING' ? String(r.status).startsWith('PENDING') : r.status === status);
    const k = keyword.trim().toLowerCase();
    const text = `${r.approvalNo} ${r.typeLabel} ${r.title} ${r.applicant} ${r.approver} ${r.info}`.toLowerCase();
    return statusOk && (!k || text.includes(k));
  }), [rows, status, category, keyword]);

  const categoryRows = useMemo(
    () => rows.filter((r) => category === 'ALL'
      || (category === 'BUSINESS' ? ['BUSINESS', 'PERFORMANCE'].includes(r.category) : r.category === category)),
    [rows, category],
  );
  const pending = categoryRows.filter((r) => String(r.status).startsWith('PENDING')).length;
  const approved = categoryRows.filter((r) => ['APPROVED', 'DISPATCHED'].includes(r.status)).length;
  const rejected = categoryRows.filter((r) => r.status === 'REJECTED').length;

  const run = async (fn: () => Promise<any>, ok: string) => {
    try {
      await fn();
      message.success(ok);
      load();
    } catch (err: any) {
      const msg = err?.response?.data?.message || err?.response?.data?.error || err?.message;
      message.error(msg || '审批失败，请检查当前角色或刷新后重试');
    }
  };

  const approveAction = (r: any, decision: 'APPROVED' | 'REJECTED') => {
    const id = r.sourceId;
    const rejected = decision === 'REJECTED';
    const reason = comment.trim() || '审批驳回';
    if (r.source === 'GENERIC') return run(() => approvalApi.act(id, decision, comment), decision === 'APPROVED' ? '已通过当前节点' : '已驳回');
    if (r.source === 'PAYROLL') {
      if (rejected) {
        if (r.status === 'PENDING_FINANCE') return run(() => payrollApi.financeRejectAdjustment(id, reason), '财务主管已驳回');
        if (r.status === 'PENDING_MANAGEMENT') return run(() => payrollApi.managementRejectAdjustment(id, reason), '管理层已驳回');
      } else {
        if (r.status === 'PENDING_FINANCE') return run(() => payrollApi.financeApproveAdjustment(id), '财务主管已通过');
        if (r.status === 'PENDING_MANAGEMENT') return run(() => payrollApi.managementApproveAdjustment(id), '管理层已批准');
      }
    }
    if (r.source === 'RATING') {
      if (rejected) return run(() => bonusApi.rejectRating(id, reason), '评级调整已驳回');
      if (r.status === 'PENDING_DEPT') return run(() => bonusApi.deptApproveRating(id), '部门主管已通过');
      if (r.status === 'PENDING_FINANCE') return run(() => bonusApi.financeApproveRating(id), '财务主管已批准');
    }
    if (r.source === 'ANNUAL_BONUS') {
      if (rejected) return run(() => bonusApi.rejectAnnual(id, reason), '年终奖已驳回');
      if (r.status === 'PENDING_DEPT') return run(() => bonusApi.deptApproveAnnual(id), '部门主管已通过');
      if (r.status === 'PENDING_FINANCE') return run(() => bonusApi.financeApproveAnnual(id), '财务主管已通过');
      if (r.status === 'PENDING_MANAGEMENT') return run(() => bonusApi.managementApproveAnnual(id), '管理层已批准');
    }
    if (r.source === 'BUDGET') {
      if (rejected) return run(() => budgetApi.reject(id, reason), '预算提案已驳回');
      if (r.status === 'PENDING_FINANCE') return run(() => budgetApi.approve(id, 'FINANCE'), '财务主管已通过');
      if (r.status === 'PENDING_MANAGEMENT') return run(() => budgetApi.approve(id, 'MANAGEMENT'), '管理层已通过');
      if (r.status === 'PENDING_SHAREHOLDER_CEO') return run(() => budgetApi.approve(id, 'SHAREHOLDER_CEO'), '股东会+CEO已确认');
    }
    if (r.source === 'OA') return run(() => oaApi.approve(id, decision, comment), decision === 'APPROVED' ? '已通过当前节点' : '已驳回');
    message.warning('当前状态没有可执行动作，请刷新后重试');
  };

  const canAct = (r: any): boolean => {
    if (!String(r.status).startsWith('PENDING')) return false;
    const normalized = role.toUpperCase();
    if (normalized === 'ADMIN') return true;
    if (normalized === 'MANAGEMENT') {
      if (r.source === 'PAYROLL') return r.status === 'PENDING_MANAGEMENT';
      if (r.source === 'ANNUAL_BONUS') return ['PENDING_MANAGEMENT'].includes(r.status);
      if (r.source === 'BUDGET') return r.status === 'PENDING_MANAGEMENT';
      return ['GENERIC', 'OA'].includes(r.source);
    }
    if (normalized === 'FINANCE') {
      if (r.source === 'PAYROLL') return r.status === 'PENDING_FINANCE';
      if (r.source === 'RATING') return r.status === 'PENDING_FINANCE';
      if (r.source === 'ANNUAL_BONUS') return r.status === 'PENDING_FINANCE';
      if (r.source === 'BUDGET') return r.status === 'PENDING_FINANCE';
      return ['GENERIC', 'OA'].includes(r.source);
    }
    if (normalized === 'HR' || normalized === 'DEPT_MANAGER') return r.source === 'OA';
    if (normalized === 'SALES_MANAGER') {
      return r.source === 'OA' || (r.source === 'RATING' && r.status === 'PENDING_DEPT')
        || (r.source === 'ANNUAL_BONUS' && r.status === 'PENDING_DEPT');
    }
    return false;
  };

  const tabs = mode === 'finance'
    ? [{ label: '财务审批', value: 'FINANCE' }]
    : [
        { label: '全部', value: 'ALL' },
        { label: 'OA审批', value: 'OA' },
        { label: '财务审批', value: 'FINANCE' },
        { label: '业务审批', value: 'BUSINESS' },
      ];

  return (
    <div>
      <PageHeader
        title={mode === 'finance' ? '财务审批' : '审批中心'}
        subtitle="全部审批事件：审批中、已通过、已驳回；展示申请人、审批人、审批信息和审批时间"
        extra={<Tag color="blue">全量审批</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="全部事件" value={categoryRows.length} />
        <MetricCard label="审批中" value={pending} tone="amber" />
        <MetricCard label="已通过" value={approved} tone="green" />
        <MetricCard label="已驳回" value={rejected} tone="red" />
      </div>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <div className="flex flex-wrap items-center gap-2 mb-3">
          <Segmented
            value={status}
            onChange={(v) => setStatus(String(v))}
            options={[
              { label: '全部状态', value: 'ALL' },
              { label: '审批中', value: 'PENDING' },
              { label: '已通过', value: 'APPROVED' },
              { label: '已驳回', value: 'REJECTED' },
            ]}
          />
          <Input value={comment} onChange={(e) => setComment(e.target.value)} placeholder="审批意见（通用/OA 使用）" style={{ width: 280 }} />
          <Input allowClear value={keyword} onChange={(e) => setKeyword(e.target.value)} placeholder="搜索审批单/申请人/审批人" style={{ width: 280 }} />
        </div>
        {mode !== 'finance' && (
          <Segmented className="!mb-3" value={category} onChange={(v) => setCategory(String(v))} options={tabs} />
        )}
        <Table
          size="small"
          rowKey={(r: any) => `${r.source}-${r.sourceId}`}
          loading={loading}
          dataSource={filtered}
          scroll={{ x: 1900 }}
          pagination={{ pageSize: 12, showSizeChanger: false }}
          columns={[
            { title: '提交时间', dataIndex: 'submittedAt', width: 160, render: time },
            { title: '审批单', dataIndex: 'approvalNo', width: 170 },
            { title: '类型', dataIndex: 'typeLabel', width: 170, render: (v: string, r: any) => <Tag>{v} · {CATEGORY[r.category] || r.category}</Tag> },
            { title: '事件/标题', dataIndex: 'title', ellipsis: true },
            { title: '申请人', dataIndex: 'applicant', width: 100 },
            { title: '审批人', dataIndex: 'approver', width: 100 },
            { title: '金额', dataIndex: 'amount', width: 110, align: 'right', render: money },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={STATUS[v]?.color}>{STATUS[v]?.label || v}</Tag> },
            { title: '审批信息', dataIndex: 'info', ellipsis: true },
            { title: '审批时间', dataIndex: 'approvedAt', width: 160, render: time },
            {
              title: '操作', width: 150, render: (_v, r: any) => {
                if (!String(r.status).startsWith('PENDING')) return <span className="text-slate-400">已处理</span>;
                if (!canAct(r)) return <span className="text-slate-400">待节点审批</span>;
                return (
                  <div className="flex gap-1">
                    <Button size="small" type="primary" icon={<CheckOutlined />} onClick={() => approveAction(r, 'APPROVED')}>通过</Button>
                    <Button size="small" danger icon={<CloseOutlined />} onClick={() => approveAction(r, 'REJECTED')}>驳回</Button>
                  </div>
                );
              },
            },
          ]}
        />
      </Card>
    </div>
  );
}
