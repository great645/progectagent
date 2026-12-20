import { useApprovalFilter } from '@/utils/useApprovalFilter';
import { useDecision } from '@/components/enterprise/Decision';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Button, Card, Input, Segmented, Table, Tag, Tooltip } from 'antd';
import { ApartmentOutlined, CheckOutlined, CloseOutlined } from '@ant-design/icons';
import { approvalApi } from '@/api/approvalApi';
import { payrollApi, bonusApi, budgetApi, financeExpenseApi } from '@/api/financeWorkflowApi';
import { oaApi } from '@/api/oaApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import {
  ApprovalChainDrawer,
  buildApprovalChain,
  formatTime,
  getCurrentApprover,
  getCurrentStepLabel,
  pickValue,
} from '@/components/ApprovalChain';
import { useAuthStore } from '@/store/useAuthStore';

const STATUS: Record<string, { color: string; label: string }> = {
  PENDING: { color: 'orange', label: '审批中' },
  PENDING_DIRECT_MANAGER: { color: 'orange', label: '待直属上级' },
  PENDING_DEPT_MANAGER: { color: 'orange', label: '待部门主管' },
  PENDING_DEPT: { color: 'orange', label: '待部门主管' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层' },
  PENDING_SHAREHOLDER_CEO: { color: 'purple', label: '待股东会+CEO' },
  APPROVED: { color: 'green', label: '已通过' },
  DISPATCHED: { color: 'green', label: '已投送' },
  PAID: { color: 'green', label: '已发放' },
  REJECTED: { color: 'red', label: '已驳回' },
  FAILED: { color: 'red', label: '发放失败' },
  CANCELLED: { color: 'default', label: '已取消' },
  DRAFT: { color: 'default', label: '草稿' },
};

const CATEGORY_LABEL: Record<string, string> = {
  FINANCE: '财务审批',
  PERFORMANCE: '绩效审批',
  BUSINESS: '业务审批',
  OA: 'OA审批',
};

type TabKey = 'mine' | 'all' | 'finance' | 'performance' | 'oa' | 'business';

function money(v: any) {
  if (v === null || v === undefined || v === '') return '—';
  const n = Number(v);
  if (Number.isNaN(n)) return '—';
  return `¥${n.toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

function apiError(err: any, fallback: string) {
  return err?.response?.data?.message || err?.response?.data?.error || err?.message || fallback;
}

function parseBool(value: any): boolean | undefined {
  if (typeof value === 'boolean') return value;
  if (typeof value === 'number') return value !== 0;
  if (typeof value === 'string') {
    const s = value.trim().toLowerCase();
    if (['true', '1', 'yes', 'y'].includes(s)) return true;
    if (['false', '0', 'no', 'n'].includes(s)) return false;
  }
  return undefined;
}

function normalizeSource(row: any): string {
  let source = String(row?.source || '').trim().toUpperCase();
  if (!source) {
    if (row?.adjustment_no || row?.direct_approved_by) source = 'PAYROLL';
    else if (row?.batch_no) source = 'PAYROLL_BATCH';
    else if (row?.rep_id && (row?.new_grade || row?.old_grade)) source = 'RATING';
    else if (row?.request_no) source = 'OA';
    else if (String(row?.type || '').toUpperCase() === 'EXPENSE') source = 'EXPENSE';
    else source = 'GENERIC';
  }
  if (['PAYROLL_ADJUSTMENT', 'PAYROLL_ADJ'].includes(source)) source = 'PAYROLL';
  if (['BATCH', 'PAYROLL_BATCH_APPROVAL'].includes(source)) source = 'PAYROLL_BATCH';
  if (['RATING_ADJUSTMENT', 'RATING_APPROVAL'].includes(source)) source = 'RATING';
  if (['ANNUAL', 'ANNUAL_BONUS_APPROVAL'].includes(source)) source = 'ANNUAL_BONUS';
  if (['EXPENSE_APPROVAL', 'FIN_EXPENSE'].includes(source)) source = 'EXPENSE';
  if (['APPROVAL', 'BUSINESS'].includes(source)) source = 'GENERIC';
  return source;
}

function categoryOf(row: any): string {
  const raw = String(row?.category || '').trim().toUpperCase();
  if (['FINANCE', 'PERFORMANCE', 'OA', 'BUSINESS'].includes(raw)) return raw;
  const source = normalizeSource(row);
  if (['PAYROLL', 'PAYROLL_BATCH', 'EXPENSE', 'ANNUAL_BONUS', 'BUDGET'].includes(source)) return 'FINANCE';
  if (source === 'RATING') return 'PERFORMANCE';
  if (source === 'OA') return 'OA';
  return raw || 'BUSINESS';
}

function isPendingStatus(status: any): boolean {
  return String(status || '').toUpperCase().startsWith('PENDING');
}

function leavePeriod(row: any) {
  return normalizeSource(row) === 'OA' && row.startDate && row.endDate
    ? row.startDate + ' 至 ' + row.endDate + ' · ' + Number(row.days) + ' 天'
    : '';
}

function rowKey(r: any): string {
  return `${normalizeSource(r)}-${pickValue(r, 'sourceId', 'source_id', 'id') ?? r?.approvalNo ?? r?.approval_no ?? ''}`;
}

function statusTag(status: any) {
  const key = String(status || '').toUpperCase();
  const meta = STATUS[key];
  return <Tag color={meta?.color}>{meta?.label || status || '—'}</Tag>;
}

function safeTime(value: any) {
  const t = formatTime(value);
  return t || '—';
}

function applicantNameOf(row: any) {
  if (normalizeSource(row) === 'RATING') {
    return (
      pickValue(row, 'createdByName', 'created_by_name', 'applicantName', 'applicant_name', 'applicant') || '—'
    );
  }
  return (
    pickValue(row, 'applicant', 'applicantName', 'applicant_name', 'createdByName', 'created_by_name') || '—'
  );
}

export default function ApprovalCenterPage({ mode = 'all' }: { mode?: 'all' | 'finance' }) {
  const { message } = App.useApp();
  const confirm = useDecision();
  const role = useAuthStore((s) => s.user?.role || '');
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [status, setStatus] = useApprovalFilter<string>('status', 'ALL');
  const [tab, setTab] = useApprovalFilter<TabKey>('tab', mode === 'finance' ? 'finance' : 'all');
  const [keyword, setKeyword] = useApprovalFilter<string>('keyword', '');
  const [actingKey, setActingKey] = useState<string | null>(null);
  const [chainRow, setChainRow] = useState<any>(null);

  const load = useCallback(() => {
    setLoading(true);
    approvalApi
      .center()
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('审批中心加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => {
    load();
  }, [load]);

  const canAct = useCallback(
    (r: any): boolean => {
      if (!isPendingStatus(r?.status)) return false;
      const backend = parseBool(pickValue(r, 'canApprove', 'can_approve', 'actionable'));
      if (backend !== undefined) return backend;
      const normalized = String(role || '').toUpperCase();
      if (normalized === 'ADMIN' || normalized === 'AUDIT') return true;
      const source = normalizeSource(r);
      const st = String(r?.status || '').toUpperCase();
      const roleIn = (...roles: string[]) => roles.includes(normalized);

      if (source === 'PAYROLL') {
        if (st === 'PENDING_DIRECT_MANAGER') {
          return roleIn('SALES_MANAGER', 'SALES_DIRECTOR', 'DEPT_MANAGER', 'MANAGEMENT');
        }
        if (st === 'PENDING_DEPT_MANAGER') {
          return roleIn('DEPT_MANAGER', 'SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT');
        }
        if (st === 'PENDING_FINANCE') return roleIn('FINANCE');
        if (st === 'PENDING_MANAGEMENT') return roleIn('MANAGEMENT');
        return roleIn('FINANCE', 'MANAGEMENT');
      }
      if (source === 'PAYROLL_BATCH') return st === 'PENDING_FINANCE' && roleIn('FINANCE');
      if (source === 'EXPENSE') return roleIn('FINANCE');
      if (source === 'RATING') {
        if (st === 'PENDING_DEPT' || st === 'PENDING_DEPT_MANAGER') {
          return roleIn('SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT');
        }
        if (st === 'PENDING_FINANCE') return roleIn('FINANCE');
        return false;
      }
      if (source === 'ANNUAL_BONUS') {
        if (st === 'PENDING_DEPT') return roleIn('SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT');
        if (st === 'PENDING_FINANCE') return roleIn('FINANCE');
        if (st === 'PENDING_MANAGEMENT') return roleIn('MANAGEMENT');
        return false;
      }
      if (source === 'BUDGET') {
        if (st === 'PENDING_FINANCE') return roleIn('FINANCE');
        if (st === 'PENDING_MANAGEMENT') return roleIn('MANAGEMENT');
        if (st === 'PENDING_SHAREHOLDER_CEO') return false;
        return false;
      }
      if (source === 'OA') {
        return roleIn('MANAGEMENT', 'FINANCE', 'HR', 'DEPT_MANAGER', 'SALES_MANAGER', 'SALES_DIRECTOR', 'SUPPLY_CHAIN');
      }
      if (source === 'GENERIC') {
        return roleIn('MANAGEMENT', 'FINANCE', 'HR', 'DEPT_MANAGER', 'SALES_MANAGER', 'SALES_DIRECTOR');
      }
      return false;
    },
    [role],
  );

  const matchesTab = useCallback(
    (r: any, currentTab: TabKey): boolean => {
      if (currentTab === 'all') return true;
      if (currentTab === 'mine') return isPendingStatus(r?.status) && canAct(r);
      const category = categoryOf(r);
      if (currentTab === 'finance') return category === 'FINANCE';
      if (currentTab === 'performance') return category === 'PERFORMANCE';
      if (currentTab === 'oa') return category === 'OA';
      return category === 'BUSINESS';
    },
    [canAct],
  );

  const tabOptions: { label: string; value: TabKey }[] = [
    { label: '待我审批', value: 'mine' },
    { label: '全部审批', value: 'all' },
    { label: '财务审批', value: 'finance' },
    { label: '绩效审批', value: 'performance' },
    { label: 'OA审批', value: 'oa' },
    { label: '业务审批', value: 'business' },
  ];

  const tabRows = useMemo(() => rows.filter((r) => matchesTab(r, tab)), [rows, tab, matchesTab]);

  const filtered = useMemo(() => {
    return tabRows.filter((r) => {
      const st = String(r.status || '').toUpperCase();
      const statusOk =
        status === 'ALL' || (status === 'PENDING' ? st.startsWith('PENDING') : st === status);
      if (!statusOk) return false;
      const k = keyword.trim().toLowerCase();
      if (!k) return true;
      const text = [
        r.approvalNo,
        r.approval_no,
        r.typeLabel,
        r.type,
        r.title,
        r.applicant,
        r.applicantName,
        r.createdByName,
        r.approver,
        r.currentApproverName,
        r.currentStepLabel,
        r.info,
      ]
        .filter((x) => x !== null && x !== undefined)
        .join(' ')
        .toLowerCase();
      return text.includes(k);
    });
  }, [tabRows, status, keyword]);

  const pendingCount = tabRows.filter((r) => isPendingStatus(r.status)).length;
  const approvedCount = tabRows.filter((r) => ['APPROVED', 'DISPATCHED', 'PAID'].includes(String(r.status).toUpperCase())).length;
  const rejectedCount = tabRows.filter((r) => ['REJECTED', 'FAILED'].includes(String(r.status).toUpperCase())).length;
  const myPendingCount = rows.filter((r) => isPendingStatus(r.status) && canAct(r)).length;

  const run = async (key: string, fn: () => Promise<any>, ok: string) => {
    setActingKey(key);
    try {
      await fn();
      message.success(ok);
      load();
    } catch (err: any) {
      message.error(apiError(err, '审批失败，请检查当前角色或刷新后重试'));
    } finally {
      setActingKey(null);
    }
  };

  const approveAction = (r: any, decision: 'APPROVED' | 'REJECTED', comment: string) => {
    const id = Number(pickValue(r, 'sourceId', 'source_id', 'id'));
    if (!id) {
      message.warning('审批事件缺少业务 ID，无法提交审批');
      return;
    }
    const key = rowKey(r);
    const source = normalizeSource(r);
    const st = String(r.status || '').toUpperCase();
    const rejected = decision === 'REJECTED';
    const reason = comment.trim() || '审批驳回';
    const okApprove = '已通过当前节点';
    const okReject = '已驳回';

    if (source === 'GENERIC') {
      return run(key, () => approvalApi.act(id, decision, comment), rejected ? okReject : okApprove);
    }
    if (source === 'PAYROLL') {
      type PayrollStageAction = { approve: () => Promise<any>; reject: () => Promise<any>; label: string };
      const map: Record<string, PayrollStageAction> = {
        PENDING_DIRECT_MANAGER: {
          approve: () => payrollApi.directApproveAdjustment(id, comment),
          reject: () => payrollApi.directRejectAdjustment(id, reason),
          label: '直属上级',
        },
        PENDING_DEPT_MANAGER: {
          approve: () => payrollApi.deptApproveAdjustment(id, comment),
          reject: () => payrollApi.deptRejectAdjustment(id, reason),
          label: '部门主管',
        },
        PENDING_FINANCE: {
          approve: () => payrollApi.financeApproveAdjustment(id),
          reject: () => payrollApi.financeRejectAdjustment(id, reason),
          label: '财务主管',
        },
        PENDING_MANAGEMENT: {
          approve: () => payrollApi.managementApproveAdjustment(id),
          reject: () => payrollApi.managementRejectAdjustment(id, reason),
          label: '管理层',
        },
      };
      const action = map[st];
      if (!action) {
        message.warning('当前状态没有可执行动作，请刷新后重试');
        return;
      }
      return run(key, rejected ? action.reject : action.approve, `${action.label}${rejected ? '已驳回' : '已通过'}`);
    }
    if (source === 'RATING') {
      if (rejected) return run(key, () => bonusApi.rejectRating(id, reason), '评级调整已驳回');
      if (st === 'PENDING_DEPT' || st === 'PENDING_DEPT_MANAGER') {
        return run(key, () => bonusApi.deptApproveRating(id), '部门/大区负责人已通过');
      }
      if (st === 'PENDING_FINANCE') return run(key, () => bonusApi.financeApproveRating(id), '财务主管已批准');
      message.warning('当前状态没有可执行动作，请刷新后重试');
      return;
    }
    if (source === 'ANNUAL_BONUS') {
      if (rejected) return run(key, () => bonusApi.rejectAnnual(id, reason), '年终奖已驳回');
      if (st === 'PENDING_DEPT') return run(key, () => bonusApi.deptApproveAnnual(id), '部门主管已通过');
      if (st === 'PENDING_FINANCE') return run(key, () => bonusApi.financeApproveAnnual(id), '财务主管已通过');
      if (st === 'PENDING_MANAGEMENT') return run(key, () => bonusApi.managementApproveAnnual(id), '管理层已批准');
      message.warning('当前状态没有可执行动作，请刷新后重试');
      return;
    }
    if (source === 'BUDGET') {
      if (rejected) return run(key, () => budgetApi.reject(id, reason), '预算提案已驳回');
      if (st === 'PENDING_FINANCE') return run(key, () => budgetApi.approve(id, 'FINANCE', comment), '财务主管已通过');
      if (st === 'PENDING_MANAGEMENT') return run(key, () => budgetApi.approve(id, 'MANAGEMENT', comment), '管理层已通过');
      if (st === 'PENDING_SHAREHOLDER_CEO') {
        return run(key, () => budgetApi.approve(id, 'SHAREHOLDER_CEO', comment), '股东会+CEO已确认');
      }
      message.warning('当前状态没有可执行动作，请刷新后重试');
      return;
    }
    if (source === 'EXPENSE') {
      if (rejected) return run(key, () => financeExpenseApi.reject(id, reason), '费用审批已驳回');
      return run(key, () => financeExpenseApi.approve(id, comment), '费用审批已通过');
    }
    if (source === 'PAYROLL_BATCH') {
      if (rejected) return run(key, () => payrollApi.financeRejectBatch(id, reason), '工资批次已驳回');
      return run(key, () => payrollApi.financeApproveBatch(id), '工资批次财务审核已通过');
    }
    if (source === 'OA') {
      return run(key, () => oaApi.approve(id, decision, comment), rejected ? okReject : okApprove);
    }
    message.warning('当前来源暂不支持直接审批，请刷新后重试');
  };

  const chainSteps = useMemo(() => {
    if (!chainRow) return [];
    return buildApprovalChain(chainRow, { source: normalizeSource(chainRow) });
  }, [chainRow]);

  const chainSummary = chainRow
    ? [
        { label: '审批单', value: pickValue(chainRow, 'approvalNo', 'approval_no') || `#${pickValue(chainRow, 'sourceId', 'source_id', 'id')}` },
        {
          label: '类型',
          value: `${chainRow.typeLabel || chainRow.type || '审批'} · ${CATEGORY_LABEL[categoryOf(chainRow)] || categoryOf(chainRow)}`,
        },
        { label: '标题', value: chainRow.title || '—' },
        { label: '申请人', value: applicantNameOf(chainRow) },
        { label: '提交时间', value: safeTime(pickValue(chainRow, 'submittedAt', 'submitted_at', 'createdAt', 'created_at')) },
        leavePeriod(chainRow) ? { label: '请假日期', value: leavePeriod(chainRow) } : { label: '金额', value: money(chainRow.amount) },
        { label: '当前节点', value: getCurrentStepLabel(chainRow) || '—' },
        { label: '当前审批人', value: getCurrentApprover(chainRow) || '—' },
        { label: '状态', value: statusTag(chainRow.status) },
      ]
    : [];

  return (
    <div>
      <PageHeader
        title={mode === 'finance' ? '财务审批' : '审批中心'}
        subtitle="按单据查找申请，先查看审批链，再确认本节点意见。"
        extra={<Tag color="blue">待我审批 {myPendingCount}</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="本组单据" value={tabRows.length} />
        <MetricCard label="审批中" value={pendingCount} tone="amber" />
        <MetricCard label="已通过" value={approvedCount} tone="green" />
        <MetricCard label="已驳回" value={rejectedCount} tone="red" />
      </div>

      <Card className="!mt-4" style={{ marginTop: 16 }} styles={{ body: { padding: 12 } }}>
        <div className="flex flex-wrap items-center gap-2">
          <Segmented
            value={tab}
            onChange={(v) => { setTab(String(v) as TabKey); setStatus("ALL"); }}
            options={tabOptions}
          />
          <Segmented
            disabled={tab === "mine"} value={status}
            onChange={(v) => setStatus(String(v))}
            options={[
              { label: '全部状态', value: 'ALL' },
              { label: '审批中', value: 'PENDING' },
              { label: '已通过', value: 'APPROVED' },
              { label: '已驳回', value: 'REJECTED' },
            ]}
          />
        </div>
        <div className="mt-3 flex flex-wrap items-center gap-2">

          <Input
            allowClear
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            placeholder="搜索审批单/标题/申请人/当前审批人"
            style={{ width: 300 }}
          />
          <span className="text-sm text-slate-600" role="status">匹配 {filtered.length} / {tabRows.length} 条
          </span>
          <Button size="small" onClick={() => { setKeyword(''); setStatus('ALL'); setTab(mode === 'finance' ? 'finance' : 'all'); }}>重置筛选</Button>
        </div>
        <Table key={JSON.stringify([keyword, status, tab])}
          className="mt-3"
          size="small"
          rowKey={rowKey}
          loading={loading}
          dataSource={filtered}
          scroll={{ x: 1100 }}
          pagination={{ pageSize: 12, showSizeChanger: false }}
          columns={[
            {
              title: '申请事项 / 单号',
              dataIndex: 'title',
              width: 225,
              render: (v: any, r: any) => (
                <Tooltip title={r.info ? String(r.info) : undefined}>
                  <div className="whitespace-normal"><strong>{v || '—'}</strong>
                    {leavePeriod(r) && <div className="text-xs">{leavePeriod(r)}</div>}
                    <div className="text-xs text-slate-500">{r.approvalNo || r.approval_no || '#' + pickValue(r, 'sourceId', 'source_id', 'id')}</div>
                  </div>
                </Tooltip>
              ),
            },
            { title: '状态', dataIndex: 'status', width: 106, render: statusTag },
            { title: '类型', width: 115, render: (_, r: any) =>
              <div>{r.typeLabel || r.type || '审批'}<div className="text-xs text-slate-500">{CATEGORY_LABEL[categoryOf(r)] || categoryOf(r)}</div></div> },
            {
              title: '申请人',
              dataIndex: 'applicant',
              width: 85,
              render: (_v: any, r: any) => applicantNameOf(r),
            },
            {
              title: '节点 / 审批人',
              key: 'currentApprover',
              width: 138,
              render: (_v: any, r: any) => {
                const step = getCurrentStepLabel(r);
                const approver = getCurrentApprover(r);
                return (
                  <div className="leading-5">
                    <div className="text-slate-700">{step || '—'}</div>
                    <div className="text-xs text-slate-500">{approver || '—'}</div>
                  </div>
                );
              },
            },
            {
              title: '金额',
              dataIndex: 'amount',
              width: 90,
              align: 'right',
              render: money,
            },
            {
              title: '提交时间',
              width: 110,
              render: (_, r: any) => safeTime(pickValue(r, 'submittedAt', 'submitted_at', 'createdAt', 'created_at')),
            },
            {
              title: '操作',
              width: 213,
              fixed: 'right',
              render: (_v: any, r: any) => {
                const key = rowKey(r);
                const pending = isPendingStatus(r.status);
                const allowed = pending && canAct(r);
                return (
                  <div className="flex flex-wrap items-center gap-1">
                    <Button size="small" icon={<ApartmentOutlined />} onClick={() => setChainRow(r)}>
                      审批链
                    </Button>
                    {allowed && (
                      <>
                        <Button
                          size="small"
                          type="primary"

                          loading={actingKey === key}
                          onClick={() => confirm('通过', <>{r.approvalNo || r.approval_no || key} · {r.title}<br />{leavePeriod(r) && <>{leavePeriod(r)}<br /></>}{applicantNameOf(r)} · {getCurrentStepLabel(r)}{r.amount != null && <> · {money(r.amount)}</>}</>, note => approveAction(r, 'APPROVED', note), true)}
                        >
                          通过
                        </Button>
                        <Button
                          size="small"
                          danger

                          loading={actingKey === key}
                          onClick={() => confirm('驳回', <>{r.approvalNo || r.approval_no || key} · {r.title}<br />{leavePeriod(r) && <>{leavePeriod(r)}<br /></>}{applicantNameOf(r)} · {getCurrentStepLabel(r)}{r.amount != null && <> · {money(r.amount)}</>}</>, note => approveAction(r, 'REJECTED', note), true)}
                        >
                          驳回
                        </Button>
                      </>
                    )}
                    {pending && !allowed && <span className="text-xs text-slate-400">待节点审批</span>}
                  </div>
                );
              },
            },
          ]}
        />
      </Card>

      <ApprovalChainDrawer
        open={!!chainRow}
        onClose={() => setChainRow(null)}
        title={`审批链${chainRow?.approvalNo ? ` · ${chainRow.approvalNo}` : ''}`}
        steps={chainSteps}
        summary={chainSummary}
        extra={
          chainRow?.info ? (
            <div className="mb-4 rounded border border-slate-200 bg-slate-50 p-3 text-xs leading-5 text-slate-600">
              <span className="font-semibold text-slate-700">审批信息：</span>
              {String(chainRow.info)}
            </div>
          ) : null
        }
      />
    </div>
  );
}
