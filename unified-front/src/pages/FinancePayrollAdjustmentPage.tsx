import { useDecision } from '@/components/enterprise/Decision';
import { useCallback, useEffect, useState } from 'react';
import { Alert, App, Button, Card, Form, Input, InputNumber, Modal, Select, Table, Tag, Tooltip } from 'antd';
import { ApartmentOutlined, CheckOutlined, CloseOutlined, PlusOutlined } from '@ant-design/icons';
import { payrollApi } from '@/api/financeWorkflowApi';
import { orgApi } from '@/api/orgApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import {
  ApprovalChain,
  ApprovalChainDrawer,
  buildApprovalChain,
  getCurrentApprover,
  getCurrentStepLabel,
  pickValue,
} from '@/components/ApprovalChain';
import { useAuthStore } from '@/store/useAuthStore';

const STATUS: Record<string, { color: string; label: string }> = {
  DRAFT: { color: 'default', label: '草稿' },
  PENDING: { color: 'orange', label: '待审批' },
  PENDING_DIRECT_MANAGER: { color: 'orange', label: '待直属上级' },
  PENDING_DEPT_MANAGER: { color: 'orange', label: '待部门主管' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
};

const TYPE_LABEL: Record<string, string> = {
  BONUS: '奖金补发',
  SALARY: '工资补发',
  CLAWBACK: '扣款/追回',
  DEDUCTION: '其他扣款',
};

type Stage = 'direct' | 'dept' | 'finance' | 'management';

const STAGE_LABEL: Record<Stage, string> = {
  direct: '直属上级',
  dept: '部门主管',
  finance: '财务主管',
  management: '管理层',
};

const RISK_THRESHOLD = 50000;

function upper(v: any) {
  return String(v || '').trim().toUpperCase();
}

function currentMonth() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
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

function isPendingStatus(status: any): boolean {
  return upper(status).startsWith('PENDING');
}

function stageForStatus(status: any): Stage | null {
  const st = upper(status);
  if (st === 'PENDING_DIRECT_MANAGER') return 'direct';
  if (st === 'PENDING_DEPT_MANAGER') return 'dept';
  if (st === 'PENDING_FINANCE' || st === 'PENDING') return 'finance';
  if (st === 'PENDING_MANAGEMENT') return 'management';
  return null;
}

function signedAmount(row: any) {
  const value = pickValue(row, 'signedAmount', 'signed_amount');
  if (value !== undefined && value !== null && value !== '') return Number(value);
  const raw = Number(row?.amount ?? 0);
  if (upper(row?.direction) === 'DEDUCTION') return -Math.abs(raw);
  return raw;
}

function rowRisks(row: any): string[] {
  const risks: string[] = [];
  const abs = Math.abs(signedAmount(row) || 0);
  if (abs >= RISK_THRESHOLD) risks.push('大额调整');
  if (
    ['CLAWBACK', 'DEDUCTION'].includes(upper(row?.adjustment_type)) ||
    upper(row?.direction) === 'DEDUCTION'
  ) {
    risks.push('扣款/追回');
  }
  if (upper(row?.status) === 'REJECTED') risks.push('已驳回');
  return risks;
}

function statusTag(v: any) {
  const meta = STATUS[upper(v)];
  return <Tag color={meta?.color}>{meta?.label || v || '—'}</Tag>;
}

export default function FinancePayrollAdjustmentPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const role = upper(useAuthStore((s) => s.user?.role || ''));
  const userId = useAuthStore((s) => s.user?.userId);
  const canCreate = role === 'FINANCE' || role === 'ADMIN';
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [actingKey, setActingKey] = useState<string | null>(null);
  const [rejectTarget, setRejectTarget] = useState<any>(null);
  const [rejectReason, setRejectReason] = useState('');
  const [chainRow, setChainRow] = useState<any>(null);
  const [myName, setMyName] = useState('');
  const [form] = Form.useForm();

  const load = useCallback(() => {
    setLoading(true);
    payrollApi
      .overview()
      .then((res) => setData(res.data.data))
      .catch((err: any) => message.error(apiError(err, '工资调整数据加载失败')))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    if (!userId || role === 'ADMIN' || role === 'AUDIT') return;
    let cancelled = false;
    orgApi
      .employees()
      .then((res) => {
        if (cancelled) return;
        const list = res.data.data || [];
        const me = list.find((e: any) => Number(e.user_id ?? e.userId) === Number(userId));
        if (me?.name) setMyName(String(me.name));
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [userId, role]);

  const canApproveRow = (r: any): boolean => {
    if (!isPendingStatus(r?.status)) return false;
    const backend = parseBool(pickValue(r, 'canApprove', 'can_approve', 'actionable'));
    if (backend !== undefined) return backend;
    if (role === 'ADMIN' || role === 'AUDIT') return true;
    const currentApproverId = Number(
      pickValue(
        r,
        'currentApproverId',
        'current_approver_id',
        'currentApproverUserId',
        'current_approver_user_id',
      ),
    );
    if (userId && currentApproverId && Number(userId) === currentApproverId) return true;
    const stage = stageForStatus(r?.status);
    if (!stage) return false;
    if (stage === 'direct' || stage === 'dept') {
      const approverName = getCurrentApprover(r).trim();
      const roleLabels = ['直属上级', '部门主管', '财务主管', '管理层', '当前节点审批人', '待分配'];
      if (myName && approverName && !roleLabels.includes(approverName)) {
        return approverName === myName;
      }
      if (stage === 'direct') {
        return ['SALES_MANAGER', 'SALES_DIRECTOR', 'DEPT_MANAGER', 'MANAGEMENT'].includes(role);
      }
      return ['DEPT_MANAGER', 'SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT'].includes(role);
    }
    if (stage === 'finance') return role === 'FINANCE';
    if (stage === 'management') return role === 'MANAGEMENT';
    return false;
  };

  const approve = async (r: any) => {
    const stage = stageForStatus(r?.status);
    if (!stage) {
      message.warning('当前状态没有可执行动作，请刷新后重试');
      return;
    }
    const key = `approve-${r.id}`;
    setActingKey(key);
    try {
      if (stage === 'direct') await payrollApi.directApproveAdjustment(r.id);
      else if (stage === 'dept') await payrollApi.deptApproveAdjustment(r.id);
      else if (stage === 'finance') await payrollApi.financeApproveAdjustment(r.id);
      else await payrollApi.managementApproveAdjustment(r.id);
      message.success(`${STAGE_LABEL[stage]}已通过`);
      load();
    } catch (err: any) {
      message.error(apiError(err, '审批失败，请检查当前角色或刷新后重试'));
    } finally {
      setActingKey(null);
    }
  };

  const openReject = (r: any) => {
    setRejectReason('');
    setRejectTarget(r);
  };

  const submitReject = async () => {
    if (!rejectTarget) return;
    if (!rejectReason.trim()) {
      message.warning('驳回原因不能为空');
      return;
    }
    const stage = stageForStatus(rejectTarget.status);
    if (!stage) {
      message.warning('当前状态不支持驳回，请刷新后重试');
      return;
    }
    const key = `reject-${rejectTarget.id}`;
    setActingKey(key);
    try {
      if (stage === 'direct') await payrollApi.directRejectAdjustment(rejectTarget.id, rejectReason.trim());
      else if (stage === 'dept') await payrollApi.deptRejectAdjustment(rejectTarget.id, rejectReason.trim());
      else if (stage === 'finance') await payrollApi.financeRejectAdjustment(rejectTarget.id, rejectReason.trim());
      else await payrollApi.managementRejectAdjustment(rejectTarget.id, rejectReason.trim());
      message.success(`${STAGE_LABEL[stage]}已驳回`);
      setRejectTarget(null);
      setRejectReason('');
      load();
    } catch (err: any) {
      message.error(apiError(err, '驳回失败，请检查当前角色或刷新后重试'));
    } finally {
      setActingKey(null);
    }
  };

  const create = async () => {
    let values: any;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setSaving(true);
    try {
      const periodMonth = data?.month || currentMonth();
      await payrollApi.createAdjustment({
        employeeId: values.employeeId,
        amount: values.amount,
        adjustmentType: values.adjustmentType,
        reason: values.reason,
        periodMonth,
      });
      message.success('调整单已创建，进入审批链');
      setOpen(false);
      form.resetFields();
      load();
    } catch (err: any) {
      message.error(apiError(err, '创建调整单失败，请检查员工与金额'));
    } finally {
      setSaving(false);
    }
  };

  const rows: any[] = data?.adjustments || [];
  const pendingDirect = rows.filter((r) => upper(r.status) === 'PENDING_DIRECT_MANAGER').length;
  const pendingDept = rows.filter((r) => upper(r.status) === 'PENDING_DEPT_MANAGER').length;
  const pendingFinance = rows.filter((r) => ['PENDING_FINANCE', 'PENDING'].includes(upper(r.status))).length;
  const pendingManagement = rows.filter((r) => upper(r.status) === 'PENDING_MANAGEMENT').length;
  const [search, setSearch] = useState('');
  const visible = rows.filter(r => [r.adjustment_no, r.employee_name, r.employee_no, getCurrentApprover(r)]
    .join(' ').toLowerCase().includes(search.trim().toLowerCase()));
  const approved = rows.filter((r) => upper(r.status) === 'APPROVED').length;

  const chainSteps = chainRow ? buildApprovalChain(chainRow, { source: 'PAYROLL' }) : [];
  const chainSummary = chainRow
    ? [
        { label: '调整单', value: chainRow.adjustment_no || `#${chainRow.id}` },
        { label: '员工', value: chainRow.employee_name || chainRow.employee_no || '—' },
        {
          label: '大区/部门',
          value: `${chainRow.region_name || '—'} / ${chainRow.department_name || '—'}`,
        },
        { label: '类型', value: TYPE_LABEL[upper(chainRow.adjustment_type)] || chainRow.adjustment_type || '—' },
        {
          label: '金额',
          value: `¥${Number(signedAmount(chainRow) || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`,
        },
        { label: '当前节点', value: getCurrentStepLabel(chainRow) || STATUS[upper(chainRow.status)]?.label || '—' },
        { label: '当前审批人', value: getCurrentApprover(chainRow) || '—' },
        { label: '状态', value: statusTag(chainRow.status) },
      ]
    : [];

  return (
    <div>
      <PageHeader
        title="工资调整"
        subtitle="查找调整单，核对金额和审批链。批准后才能进入工资支付批次。"
        extra={
          <div className="flex items-center gap-2">
            <Tag color={data?.demoFallback ? 'orange' : 'blue'}>
              期间 {data?.month || '—'}
              {data?.demoFallback ? '（演示回退）' : ''}
            </Tag>
            {canCreate && (
              <Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>
                新建调整单
              </Button>
            )}
          </div>
        }
      />
      <div className="report-page-kpis">
        <MetricCard label="待直属上级" value={pendingDirect} tone="amber" />
        <MetricCard label="待部门主管" value={pendingDept} tone="amber" />
        <MetricCard
          label="待财务/管理层"
          value={pendingFinance + pendingManagement}
          tone="blue"
          hint={`财务 ${pendingFinance} · 管理层 ${pendingManagement}`}
        />
        <MetricCard label="已批准" value={approved} tone="green" />
      </div>

      <Alert
        className="!mt-4"
        type="warning"
        showIcon
        message="审批链与风险提示"
        description={
          <div className="text-sm leading-7">
            <div>
              审批链：<strong>直属上级</strong> → <strong>部门主管</strong> → <strong>财务主管</strong> → 生效；
              旧流程保留财务主管 → 管理层。每个节点按当前审批人校验，非当前审批人不可操作（ADMIN / AUDIT 兜底）。
            </div>
            <div>
              请重点复核 5 万元及以上的调整、扣款和追回单。驳回时必须填写原因。历史单据的审批顺序以审批链为准。
            </div>
          </div>
        }
      />

      <Card className="!mt-4" title="工资调整单" styles={{ body: { padding: 12 } }}>
        <div className="filter-row">
          <Input allowClear placeholder="调整单号、员工、工号或当前审批人" value={search} onChange={e => setSearch(e.target.value)} />
          <span role="status">匹配 {visible.length} 条</span>
        </div>
        <Table key={search}
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={visible}
          pagination={{ pageSize: 10, showSizeChanger: false }}
          scroll={{ x: 1650 }}
          expandable={{
            expandedRowRender: (r: any) => (
              <div className="rounded border border-slate-200 bg-slate-50 p-3">
                <div className="mb-1 text-xs font-semibold text-slate-600">
                  审批链 · {r.adjustment_no}（当前审批人：{getCurrentApprover(r) || '—'}）
                </div>
                <ApprovalChain steps={buildApprovalChain(r, { source: 'PAYROLL' })} compact />
              </div>
            ),
          }}
          columns={[
            { title: '调整单', dataIndex: 'adjustment_no', width: 180 },
            {
              title: '员工',
              width: 120,
              render: (_v: any, r: any) => (
                <div className="leading-5">
                  <div>{r.employee_name || '—'}</div>
                  <div className="text-xs text-slate-400">{r.employee_no || ''}</div>
                </div>
              ),
            },
            {
              title: '大区/部门',
              width: 160,
              render: (_v: any, r: any) => `${r.region_name || '—'} / ${r.department_name || '—'}`,
            },
            {
              title: '类型',
              dataIndex: 'adjustment_type',
              width: 100,
              render: (v: string) => <Tag color="blue">{TYPE_LABEL[upper(v)] || v || '—'}</Tag>,
            },
            {
              title: '金额',
              dataIndex: 'amount',
              width: 120,
              align: 'right',
              render: (_v: any, r: any) => {
                const value = signedAmount(r);
                return (
                  <span className={value < 0 ? 'text-red-600' : ''}>
                    ¥{Math.abs(Number(value) || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}
                    {value < 0 ? '（扣）' : ''}
                  </span>
                );
              },
            },
            {
              title: '当前审批人',
              width: 130,
              render: (_v: any, r: any) => getCurrentApprover(r) || '—',
            },
            {
              title: '状态',
              dataIndex: 'status',
              width: 120,
              render: (v: string) => statusTag(v),
            },
            {
              title: '风险',
              width: 130,
              render: (_v: any, r: any) => {
                const risks = rowRisks(r);
                if (!risks.length) return <span className="text-slate-300">—</span>;
                return (
                  <span className="inline-flex flex-wrap gap-1">
                    {risks.map((risk) => (
                      <Tag key={risk} color={risk === '大额调整' ? 'red' : risk === '已驳回' ? 'red' : 'orange'}>
                        {risk}
                      </Tag>
                    ))}
                  </span>
                );
              },
            },
            {
              title: '原因 / 驳回原因',
              dataIndex: 'reason',
              ellipsis: true,
              render: (v: any, r: any) => (
                <div className="leading-5">
                  <div>{v || '—'}</div>
                  {r.reject_reason && <div className="text-xs text-red-500">驳回：{r.reject_reason}</div>}
                </div>
              ),
            },
            {
              title: '操作',
              width: 260,
              fixed: 'right',
              render: (_v: any, r: any) => {
                const pending = isPendingStatus(r.status);
                const allowed = canApproveRow(r);
                return (
                  <div className="flex flex-wrap items-center gap-1">
                    <Button size="small" icon={<ApartmentOutlined />} onClick={() => setChainRow(r)}>
                      审批链
                    </Button>
                    {pending && allowed && (
                      <>
                        <Button
                          size="small"
                          type="primary"
                          icon={<CheckOutlined />}
                          loading={actingKey === `approve-${r.id}`}
                          onClick={() => confirm('通过调薪', <>{r.adjustment_no || r.id} · {r.employee_name} · {getCurrentApprover(r)}</>, () => approve(r))}
                        >
                          通过
                        </Button>
                        <Button
                          size="small"
                          danger
                          icon={<CloseOutlined />}
                          loading={actingKey === `reject-${r.id}`}
                          onClick={() => openReject(r)}
                        >
                          驳回
                        </Button>
                      </>
                    )}
                    {pending && !allowed && (
                      <Tooltip title="当前节点仅指定审批人可操作">
                        <span>
                          <Button size="small" type="primary" icon={<CheckOutlined />} disabled>
                            通过
                          </Button>
                          <Button size="small" danger icon={<CloseOutlined />} disabled className="!ml-1">
                            驳回
                          </Button>
                        </span>
                      </Tooltip>
                    )}
                    {!pending && <span className="text-xs text-slate-400">已处理</span>}
                  </div>
                );
              },
            },
          ]}
        />
      </Card>

      <Modal
        title={`驳回工资调整单${rejectTarget?.adjustment_no ? ` · ${rejectTarget.adjustment_no}` : ''}`}
        open={!!rejectTarget}
        onCancel={() => setRejectTarget(null)}
        onOk={submitReject}
        okText="确认驳回"
        cancelText="取消"
        okButtonProps={{ danger: true, loading: actingKey === `reject-${rejectTarget?.id}` }}
      >
        <div className="mb-2 text-sm text-slate-600">
          当前节点：{rejectTarget ? STAGE_LABEL[stageForStatus(rejectTarget.status) || 'finance'] : ''}
          {rejectTarget?.employee_name ? ` · 员工：${rejectTarget.employee_name}` : ''}
        </div>
        <Input.TextArea
          rows={3}
          value={rejectReason}
          onChange={(e) => setRejectReason(e.target.value)}
          placeholder="请填写驳回原因（必填）"
          maxLength={300}
          showCount
        />
      </Modal>

      <ApprovalChainDrawer
        open={!!chainRow}
        onClose={() => setChainRow(null)}
        title={`审批链${chainRow?.adjustment_no ? ` · ${chainRow.adjustment_no}` : ''}`}
        steps={chainSteps}
        summary={chainSummary}
      />

      <Modal
        title="新建工资调整单"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={create}
        confirmLoading={saving}
        okText="创建"
      >
        <Form form={form} layout="vertical" className="pt-2">
          <Form.Item name="employeeId" label="员工 ID" rules={[{ required: true, message: '请输入员工 ID' }]}>
            <InputNumber min={1} className="w-full" placeholder="例如 1（陈静）" />
          </Form.Item>
          <Form.Item name="adjustmentType" label="调整类型" initialValue="BONUS">
            <Select
              options={[
                { label: '奖金补发', value: 'BONUS' },
                { label: '工资补发', value: 'SALARY' },
                { label: '扣款/追回', value: 'CLAWBACK' },
                { label: '其他扣款', value: 'DEDUCTION' },
              ]}
            />
          </Form.Item>
          <Form.Item name="amount" label="调整金额" rules={[{ required: true, message: '请输入调整金额' }]}>
            <InputNumber min={0.01} precision={2} className="w-full" />
          </Form.Item>
          <Form.Item name="reason" label="调整原因">
            <Input.TextArea rows={3} maxLength={300} showCount />
          </Form.Item>
          <div className="text-xs text-slate-400">归属期间：{data?.month || currentMonth()}（由后端当前期间返回）</div>
        </Form>
      </Modal>
    </div>
  );
}
