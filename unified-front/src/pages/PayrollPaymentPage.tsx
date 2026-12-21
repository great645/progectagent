import { canReviewPeriod, matchesPreview, reviewLines, sameRecipients } from '@/utils/payrollReview';
import { useSearchParams } from 'react-router-dom';
import { useDecision } from '@/components/enterprise/Decision';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert,
  App,
  Button,
  Card,
  Checkbox,
  Descriptions,
  Input,
  Modal,
  Steps,
  Table,
  Tag,
  Tooltip,
} from 'antd';
import {
  CheckCircleOutlined,
  ExclamationCircleOutlined,
  SendOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import { payrollApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { formatTime, pickValue } from '@/components/ApprovalChain';
import { useAuthStore } from '@/store/useAuthStore';

const BATCH_STATUS: Record<string, { color: string; label: string }> = {
  DRAFT: { color: 'default', label: '待提交' },
  PENDING: { color: 'orange', label: '待提交财务' },
  PENDING_FINANCE: { color: 'orange', label: '待财务审核' },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层' },
  APPROVED: { color: 'blue', label: '已批准待投送' },
  DISPATCHED: { color: 'purple', label: '已投送，待回执' },
  PAID: { color: 'green', label: '已发放' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
  FAILED: { color: 'red', label: '发放失败' },
};

const ADJUSTMENT_TYPE: Record<string, string> = {
  BONUS: '奖金补发',
  SALARY: '工资补发',
  CLAWBACK: '扣款/追回',
  DEDUCTION: '其他扣款',
};

function upper(v: any) {
  return String(v || '').trim().toUpperCase();
}

function currentMonth() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

function fmtMoney(v: any) {
  const n = Number(v || 0);
  if (Number.isNaN(n)) return '0';
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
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

function asBool(value: any, fallback: boolean): boolean {
  const parsed = parseBool(value);
  return parsed === undefined ? fallback : parsed;
}

function sameMonth(value: any, month: string) {
  if (!value || !month) return false;
  return String(value).slice(0, 7) === month;
}

function employeeKey(item: any) {
  const id = pickValue(item, 'employee_id', 'employeeId');
  if (id !== undefined) return `id:${id}`;
  const no = pickValue(item, 'employee_no', 'employeeNo');
  if (no !== undefined) return `no:${no}`;
  const name = pickValue(item, 'employee_name', 'employeeName', 'person');
  if (name !== undefined) return `name:${name}`;
  return `row:${pickValue(item, 'adjustment_id', 'adjustmentId', 'id') ?? Math.random()}`;
}

function batchStatusTag(status: any) {
  const meta = BATCH_STATUS[upper(status)];
  return <Tag color={meta?.color}>{meta?.label || status || '—'}</Tag>;
}

type ReasonAction = 'reject' | 'fail' | 'cancel';

export default function PayrollPaymentPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const role = upper(useAuthStore((s) => s.user?.role || ''));
  const canFinance = role === 'FINANCE' || role === 'ADMIN';
  const [params, setParams] = useSearchParams();
  const requested = params.get('month') || '';
  const targetMonth = requested || currentMonth();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [checked, setChecked] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [actingKey, setActingKey] = useState<string | null>(null);
  const [detail, setDetail] = useState<any>(null);
  const [reasonModal, setReasonModal] = useState<{ action: ReasonAction; batch: any } | null>(null);
  const [receipt, setReceipt] = useState<any>(null);
  const [receiptNo, setReceiptNo] = useState('');
  const [paid, setPaid] = useState('');
  const [receiptError, setReceiptError] = useState('');
  const [reason, setReason] = useState('');

  const [revision, reload] = useState(0);
  const load = useCallback(() => reload(n => n + 1), []);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setConfirmOpen(false);
    setReasonModal(null);
    setChecked(false);
    setDetail(null);
    setReceipt(null);
    setData(null);
    payrollApi.overview(requested || undefined)
      .then(res => { if (active) setData(res.data.data); })
      .catch(err => { if (active) message.error(apiError(err, '工资支付数据加载失败')); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [requested, revision, message]);

  const monthValue: string = data?.month || currentMonth();
  const evidenceSupported = data?.schedule?.receiptRequired === true;
  const periodReady = !loading && evidenceSupported && canReviewPeriod(targetMonth, data);
  const candidates: any[] = data?.candidates || [];

  const groups = useMemo(() => {
    const map = new Map<string, any>();
    for (const item of candidates) {
      const region = item.region_name || item.regionName || '未分配大区';
      const department = item.department_name || item.departmentName || '未分配部门';
      const key = `${region} / ${department}`;
      if (!map.has(key)) {
        map.set(key, {
          key,
          region,
          department,
          amount: 0,
          people: [],
        });
      }
      const group = map.get(key);
      const amount = Number(item.amount || 0);
      group.amount += amount;
      group.people.push({
        key: `person-${item.adjustment_id ?? item.adjustmentId ?? item.id}`,
        employeeKey: employeeKey(item),
        person: item.employee_name || item.employeeName || '未绑定员工',
        employeeNo: item.employee_no || item.employeeNo || '',
        amount,
        adjustmentNo: item.adjustment_no || item.adjustmentNo || '',
        adjustmentType: item.adjustment_type || item.adjustmentType || '',
        direction: item.direction || '',
        reason: item.reason || '',
        status: item.status || '',
        periodMonth: item.period_month || item.periodMonth || '',
      });
    }
    return Array.from(map.values())
      .map((group) => ({
        ...group,
        personCount: new Set(group.people.map((p: any) => p.employeeKey)).size,
      }))
      .sort((a, b) => `${a.region}${a.department}`.localeCompare(`${b.region}${b.department}`, 'zh-CN'));
  }, [candidates]);

  const regions = useMemo(() => {
    const map = new Map<string, any>();
    for (const group of groups) {
      if (!map.has(group.region)) {
        map.set(group.region, {
          region: group.region,
          amount: 0,
          departmentCount: 0,
          people: new Set<string>(),
        });
      }
      const region = map.get(group.region);
      region.amount += group.amount;
      region.departmentCount += 1;
      for (const p of group.people) region.people.add(p.employeeKey);
    }
    return Array.from(map.values()).map((r) => ({ ...r, peopleCount: r.people.size }));
  }, [groups]);

  const totalAmount = groups.reduce((sum, g) => sum + g.amount, 0);
  const totalPeople = new Set(candidates.map(employeeKey)).size;
  const departmentCount = groups.length;
  const regionCount = regions.length;

  const batches: any[] = data?.batches || [];
  const periodBatches = useMemo(
    () => batches.filter((b) => sameMonth(b.period_month || b.periodMonth, monthValue)),
    [batches, monthValue],
  );
  const activeBatch = periodBatches.find((b) =>
    ['DRAFT', 'PENDING_FINANCE', 'APPROVED', 'DISPATCHED'].includes(upper(b.status)),
  );
  const pendingReviewBatches = periodBatches.filter((b) => upper(b.status) === 'PENDING_FINANCE');
  const pendingPayBatches = periodBatches.filter((b) =>
    ['APPROVED', 'DISPATCHED'].includes(upper(b.status)),
  );
  const paidBatches = periodBatches.filter((b) => upper(b.status) === 'PAID');
  const dispatchedBatches = periodBatches.filter((b) => upper(b.status) === 'DISPATCHED');
  const sumAmount = (items: any[]) => items.reduce((s, b) => s + Number(b.total_amount || b.totalAmount || 0), 0);
  const reviewAmount = sumAmount(pendingReviewBatches);
  const payAmount = sumAmount(pendingPayBatches);
  const paidAmount = sumAmount(paidBatches);

  const scheduleRaw = data?.schedule || data?.paymentSchedule || data?.payment_schedule || {};
  const reviewDate =
    pickValue(scheduleRaw, 'reviewDate', 'review_date') || `${monthValue}-04`;
  const payDate = pickValue(scheduleRaw, 'payDate', 'pay_date') || `${monthValue}-05`;
  const companyWide = asBool(pickValue(scheduleRaw, 'companyWide', 'company_wide'), true);
  const demoMode = asBool(pickValue(scheduleRaw, 'demoMode', 'demo_mode'), true);

  const batchCtaLabel =
    upper(activeBatch?.status) === 'DRAFT'
      ? '核对已有草稿'
      : activeBatch
        ? '查看进行中批次'
        : '核对明细 · 生成并提交';

  const latestBatch = periodBatches[0];
  const latestStatus = upper(latestBatch?.status);
  const stepCurrent =
    latestStatus === 'DRAFT'
      ? 1
      : latestStatus === 'PENDING_FINANCE'
        ? 2
        : latestStatus === 'APPROVED'
          ? 3
          : latestStatus === 'DISPATCHED'
            ? 4
            : latestStatus === 'PAID'
              ? 5
              : 0;

  const openConfirm = () => {
    if (!periodReady || actingKey) return;
    if (!canFinance) {
      message.warning('仅财务/ADMIN 可确认、审核与发放工资');
      return;
    }
    if (activeBatch && upper(activeBatch.status) === 'DRAFT') {
      message.info('请先在批次表打开草稿明细，核对后从该行提交审核。');
      document.getElementById('payment-batch-list')?.scrollIntoView({ block: 'center' });
      return;
    }
    if (activeBatch && upper(activeBatch.status) !== 'DRAFT') {
      message.info(`当前期间已有进行中批次 ${activeBatch.batch_no || ''}，请在批次表中处理`);
      return;
    }
    if (!activeBatch && totalAmount <= 0) {
      message.warning('当前期间没有可支付的已审批工资调整');
      return;
    }
    setChecked(false);
    setConfirmOpen(true);
  };

  const confirmBatch = async () => {
    if (!periodReady || actingKey) return;
    if (!canFinance) {
      message.warning('仅财务/ADMIN 可确认、审核与发放工资');
      return;
    }
    if (!checked) {
      message.warning('请先勾选确认已核对所选期间待支付明细');
      return;
    }
    let generated = false;
    setActingKey('demo');
    try {
      if (activeBatch && upper(activeBatch.status) === 'DRAFT') {
        message.warning('请先打开已有草稿，核对人员和来源后再提交');
        return;
      } else if (activeBatch) {
        message.info('当前期间已有进行中批次，请在批次表中处理');
        setConfirmOpen(false);
        return;
      } else {
        const preview = reviewLines(candidates);
        const createdRes = await payrollApi.createBatch(data?.month, preview);
        const result = createdRes.data.data || {};
        if (result.created === false) {
          message.warning(result.reason || '没有可支付的已审批工资调整');
          setConfirmOpen(false);
          load();
          return;
        }
        generated = true;
        const batchId = result.batchId ?? result.id;
        if (!batchId) {
          setConfirmOpen(false);
          load();
          message.error('后端未返回批次 ID，请刷新后重试');
          return;
        }
        const resultStatus = upper(result.status);
        const batchNo = result.batchNo || result.batch_no || '';
        if (!resultStatus || resultStatus === 'DRAFT') {
          if (!matchesPreview(result, targetMonth, totalAmount, candidates.length)) {
            message.warning('已生成草稿，但期间、金额、笔数或状态与预览不一致。未送审，请打开批次明细核对。');
            setConfirmOpen(false);
            load();
            return;
          }
          const draft = (await payrollApi.batch(batchId)).data.data;
          if (!draft || draft.status !== 'DRAFT' || !sameMonth(draft.period_month, targetMonth)
              || !sameRecipients(candidates, draft.lines || [])) {
            message.warning('草稿明细与已核对的收款人或来源不一致。未送审，请查看草稿。');
            load();
            return;
          }
          await payrollApi.submitBatch(batchId, preview);
          message.success(`已生成批次 ${batchNo} 并提交财务审核`);
        } else {
          message.success(`已生成批次 ${batchNo}（状态：${BATCH_STATUS[resultStatus]?.label || resultStatus}）`);
        }
      }
      setConfirmOpen(false);
      setChecked(false);
      load();
    } catch (err: any) {
      message.error(generated ? '已生成批次，未确认送审结果。请核对批次状态。' : apiError(err, '未确认操作结果，请核对批次状态。'));
      setConfirmOpen(false);
      load();
    } finally {
      setActingKey(null);
    }
  };

  const runBatchAction = async (key: string, fn: () => Promise<any>, ok: string) => {
    setActingKey(key);
    try {
      await fn();
      message.success(ok);
      load();
    } catch (err: any) {
      message.error(apiError(err, '操作失败，请检查当前角色或刷新后重试'));
    } finally {
      setActingKey(null);
    }
  };

  const actionFlagKeys = (action: string): string[] => {
    switch (action) {
      case 'submit':
        return ['canSubmit', 'can_submit'];
      case 'approve':
        return ['canApprove', 'can_approve'];
      case 'reject':
        return ['canReject', 'can_reject'];
      case 'dispatch':
        return ['canDispatch', 'can_dispatch'];
      case 'markPaid':
        return ['canMarkPaid', 'can_mark_paid', 'canPay', 'can_pay'];
      case 'fail':
        return ['canFail', 'can_fail'];
      case 'cancel':
        return ['canCancel', 'can_cancel'];
      default:
        return [];
    }
  };

  const batchActionAllowed = (b: any, action: string): boolean => {
    if (!canFinance || !periodReady || actingKey || !sameMonth(b.period_month || b.periodMonth, targetMonth)) return false;
    const allowed = pickValue(b, 'allowedActions', 'allowed_actions');
    if (Array.isArray(allowed)) {
      return allowed.map((x: any) => String(x).toUpperCase()).includes(action.toUpperCase());
    }
    const flag = parseBool(pickValue(b, ...actionFlagKeys(action)));
    if (flag !== undefined) return flag;
    const operate = parseBool(pickValue(b, 'canOperate', 'can_operate'));
    if (operate !== undefined) return operate;
    return canFinance;
  };

  const openReason = (action: ReasonAction, batch: any) => {
    setReason('');
    setReasonModal({ action, batch });
  };

  const submitReason = async () => {
    if (!reasonModal) return;
    const { action, batch } = reasonModal;
    if (action !== 'cancel' && !reason.trim()) {
      message.warning('请填写原因');
      return;
    }
    const key = `${action}-${batch.id}`;
    setActingKey(key);
    try {
      if (action === 'reject') {
        await payrollApi.financeRejectBatch(batch.id, reason.trim());
        message.success('批次已驳回，占用的调整单已释放');
      } else if (action === 'fail') {
        await payrollApi.failBatch(batch.id, reason.trim());
        message.success('已标记发放失败');
      } else {
        await payrollApi.cancelBatch(batch.id, reason.trim() || '取消批次');
        message.success('批次已取消');
      }
      setReasonModal(null);
      setReason('');
      load();
    } catch (err: any) {
      message.error(apiError(err, '操作失败，请检查当前角色或刷新后重试'));
    } finally {
      setActingKey(null);
    }
  };

  const openDetail = async (id: number) => {
    try {
      const res = await payrollApi.batch(id);
      setDetail(res.data.data);
    } catch (err: any) {
      message.error(apiError(err, '批次明细加载失败'));
    }
  };

  const registerReceipt = async () => {
    if (!periodReady || !receipt || actingKey) return;
    if (!receiptNo.trim() || !/^\d+(?:\.\d{1,2})?$/.test(paid) || Number(paid) !== Number(receipt.total_amount)) {
      setReceiptError('请核对回执编号和实付金额，金额必须与批次一致。');
      return;
    }
    setActingKey('receipt-' + receipt.id);
    try {
      const response = await payrollApi.markBatchPaid(receipt.id, receiptNo.trim(), paid);
      if (response.data.data?.status !== 'PAID') throw new Error('未返回已登记状态');
      message.success('已登记支付回执，可在批次明细重查');
      setReceipt(null);
      load();
    } catch (e: any) {
      setReceiptError(apiError(e, '未确认登记结果，请重查原批次，勿重复发放。'));
    } finally { setActingKey(null); }
  };

  const renderBatchActions = (b: any) => {
    const st = upper(b.status);
    const keyBase = `${b.id}`;
    return (
      <div className="flex flex-wrap items-center gap-1">
        <Button size="small" onClick={() => openDetail(b.id)}>
          明细
        </Button>
        {st === 'DRAFT' && batchActionAllowed(b, 'submit') && (
          <Button
            size="small"
            type="primary"
            icon={<ThunderboltOutlined />}
            loading={actingKey === `submit-${keyBase}`}
            onClick={() => openDetail(b.id)}
          >
            核对后提交
          </Button>
        )}
        {st === 'PENDING_FINANCE' && batchActionAllowed(b, 'approve') && (
          <Button
            size="small"
            type="primary"
            icon={<CheckCircleOutlined />}
            loading={actingKey === `approve-${keyBase}`}
            onClick={() =>
              confirm('通过财务审核', <>{targetMonth} 工资批次 {b.batch_no || b.id} · ¥{fmtMoney(b.total_amount)}</>, () => runBatchAction(`approve-${keyBase}`, () => payrollApi.financeApproveBatch(b.id), '财务审核已通过'))
            }
          >
            财务批准
          </Button>
        )}
        {st === 'PENDING_FINANCE' && batchActionAllowed(b, 'reject') && (
          <Button
            size="small"
            danger
            icon={<ExclamationCircleOutlined />}
            loading={actingKey === `reject-${keyBase}`}
            onClick={() => openReason('reject', b)}
          >
            驳回
          </Button>
        )}
        {st === 'APPROVED' && batchActionAllowed(b, 'dispatch') && (
          <Button
            size="small"
            type="primary"
            icon={<SendOutlined />}
            loading={actingKey === `dispatch-${keyBase}`}
            onClick={() =>
              confirm('投送财会', <>{targetMonth} 工资批次 {b.batch_no || b.id} · ¥{fmtMoney(b.total_amount)}</>, () => runBatchAction(`dispatch-${keyBase}`, () => payrollApi.dispatchBatch(b.id), '已投送财会，等待发放'))
            }
          >
            投送
          </Button>
        )}
        {st === 'DISPATCHED' && batchActionAllowed(b, 'markPaid') && (
          <Button
            size="small"
            type="primary"
            icon={<CheckCircleOutlined />}
            onClick={() => { setReceipt(b); setReceiptNo(''); setPaid(''); setReceiptError(''); }}
          >
            登记回执
          </Button>
        )}
        {st === 'DISPATCHED' && batchActionAllowed(b, 'fail') && (
          <Button
            size="small"
            danger
            loading={actingKey === `fail-${keyBase}`}
            onClick={() => openReason('fail', b)}
          >
            失败
          </Button>
        )}
        {['DRAFT', 'PENDING_FINANCE', 'APPROVED'].includes(st) && batchActionAllowed(b, 'cancel') && (
          <Button
            size="small"
            loading={actingKey === `cancel-${keyBase}`}
            onClick={() => openReason('cancel', b)}
          >
            取消
          </Button>
        )}
      </div>
    );
  };

  const reasonTitle =
    reasonModal?.action === 'reject'
      ? '驳回工资支付批次'
      : reasonModal?.action === 'fail'
        ? '标记工资支付失败'
        : '取消工资支付批次';

  return (
    <div>
      <PageHeader
        title="工资支付"
        subtitle="先核对待付明细并生成批次，财务审核后再投送财会、确认发放。"
        extra={
          <div className="flex items-center gap-2">
            <label>支付期间 <input aria-label="支付期间" type="month" value={requested} disabled={loading || !!actingKey}
              onChange={e => setParams(e.target.value ? { month: e.target.value } : {})} /></label>
            <Button size="small" disabled={loading || !!actingKey} onClick={() => setParams({ month: currentMonth() })}>本月</Button>
            <Tag color={data?.demoFallback ? 'orange' : 'geekblue'}>
              期间 {data?.month || '加载中'}
              {data?.demoFallback ? '（演示回退）' : ''}
            </Tag>
          </div>
        }
      />

      <div className="my-3" role="status">请求期间 {targetMonth}　实际期间 {data?.month || '—'}　来源 工资调整及支付批次</div>
      {!loading && !periodReady && <Alert type="warning" showIcon
        message={data ? (!evidenceSupported ? '当前服务不支持逐笔核对和回执登记，工资批次仅供查阅。' : '回退或期间不一致，仅供查阅。请明确选择支付期间后重新核对。') : '本次查询未成功，禁止提交批次。'}
        action={<Button onClick={load}>重新查询</Button>} />}
      <Alert
        className="!mt-4"
        type="warning"
        showIcon
        icon={<ThunderboltOutlined />}
        message="工资处理只登记批次和回执，不连接银行。请核对来源、收款人和金额。"
        description={
          <div className="text-sm leading-7">
            <div>
              <strong>参考排期为每月 4 日审核、5 日发放。</strong>
              {Number(data?.excludedDemoCount) > 0 && <div>已排除 {data.excludedDemoCount} 笔带演示标识的调整，不计入待付。</div>}
            </div>
            <div>
              审核日：<strong>{reviewDate}</strong>；发放日：<strong>{payDate}</strong>；发放范围：
              <strong>{companyWide ? '全公司' : '按范围'}</strong>；当前期间：<strong>{monthValue}</strong>；
              排期模式：<strong>{demoMode ? '演示环境（放开日期限制）' : '参考排期'}</strong>。
            </div>
            <div>
              请核实期间、金额和批次。提交审核不代表已发放。
              {!canFinance && ' 当前账号仅可查看，仅财务/ADMIN 可确认、审核与发放。'}
            </div>
          </div>
        }
        action={
          <Tooltip title={!canFinance ? '仅财务/ADMIN 可执行工资确认与发放' : undefined}>
            <Button
              type="primary"
              icon={<ThunderboltOutlined />}
              disabled={!canFinance || !periodReady || !!actingKey || (!activeBatch && totalAmount <= 0)}
              onClick={openConfirm}
            >
              {batchCtaLabel}
            </Button>
          </Tooltip>
        }
      />

      <div className="report-page-kpis" style={{ marginTop: 16 }}>
        <MetricCard
          label="待支付人数/金额"
          value={`${totalPeople} 人`}
          hint={`¥${fmtMoney(totalAmount)} · 已批未付 ${candidates.length} 笔`}
          tone="amber"
        />
        <MetricCard
          label="待审核批次"
          value={pendingReviewBatches.length}
          hint={`¥${fmtMoney(reviewAmount)} · 待财务审核`}
          tone="blue"
        />
        <MetricCard
          label="待发放批次"
          value={pendingPayBatches.length}
          hint={`¥${fmtMoney(payAmount)} · 已批准/已投送待发放`}
          tone="violet"
        />
        <MetricCard
          label="本月已发/已确认"
          value={`¥${fmtMoney(paidAmount)}`}
          hint={`已发 ${paidBatches.length} 批 · 已投送 ${dispatchedBatches.length} 批 · 期间 ${monthValue}`}
          tone="green"
        />
      </div>

      <Card className="!mt-4" title="工资支付流程与固定规则" styles={{ body: { padding: 14 } }}>
        <Steps
          size="small"
          current={stepCurrent}
          items={[
            { title: '核对确认', description: '大区 / 部门 / 人员' },
            { title: '提交财务审核', description: '生成或提交批次' },
            { title: '财务审核', description: '审核通过或驳回' },
            { title: '投送财会', description: '全公司统一发放' },
            { title: '登记回执', description: '确认发放完成' },
          ]}
        />
        <div className="mt-3 flex flex-wrap items-center gap-2 text-xs text-slate-500">
          <Tag color="blue">每月 4 日审核</Tag>
          <Tag color="green">每月 5 日全公司发放</Tag>
          <Tag>{companyWide ? '全公司统一支付' : '按范围支付'}</Tag>
          <Tag color={demoMode ? 'purple' : 'default'}>{demoMode ? '演示模式：放开日期限制' : '参考排期'}</Tag>
          <span>
            当前期间 {monthValue} · 审核日 {reviewDate} · 发放日 {payDate}
          </span>
        </div>
      </Card>

      <Card
        className="!mt-4"
        title={`${monthValue} 待支付确认表（${regionCount} 大区 / ${departmentCount} 部门 / ${totalPeople} 人 / 共 ¥${fmtMoney(totalAmount)}）`}
        styles={{ body: { padding: 12 } }}
      >
        {regions.length > 0 && (
          <div className="mb-3 flex flex-wrap gap-2">
            {regions.map((region: any) => (
              <div
                key={region.region}
                className="rounded border border-slate-200 bg-slate-50 px-3 py-2 text-xs"
              >
                <div className="font-semibold text-slate-700">{region.region}</div>
                <div className="mt-1 text-slate-500">
                  {region.departmentCount} 部门 · {region.peopleCount} 人 · ¥{fmtMoney(region.amount)}
                </div>
              </div>
            ))}
          </div>
        )}
        <Table
          size="small"
          rowKey="key"
          loading={loading}
          dataSource={groups}
          pagination={false}
          locale={{ emptyText: '当前期间暂无已审批待支付工资调整' }}
          expandable={{
            expandRowByClick: true,
            expandedRowRender: (group: any) => (
              <div className="rounded border border-slate-200 bg-slate-50 p-2">
                <div className="mb-2 text-xs font-semibold text-slate-600">
                  {group.region} / {group.department} · 人员明细（{group.personCount} 人 / {group.people.length} 笔）
                </div>
                <Table
                  size="small"
                  rowKey="key"
                  pagination={false}
                  dataSource={group.people}
                  columns={[
                    { title: '人员', dataIndex: 'person', width: 110 },
                    { title: '工号', dataIndex: 'employeeNo', width: 110 },
                    { title: '调整单', dataIndex: 'adjustmentNo', width: 180 },
                    {
                      title: '类型',
                      dataIndex: 'adjustmentType',
                      width: 100,
                      render: (v: string, r: any) => (
                        <Tag>{ADJUSTMENT_TYPE[upper(v)] || v || (upper(r.direction) === 'DEDUCTION' ? '扣款' : '—')}</Tag>
                      ),
                    },
                    {
                      title: '金额',
                      dataIndex: 'amount',
                      width: 110,
                      align: 'right',
                      render: (v: any) => `¥${fmtMoney(v)}`,
                    },
                    { title: '原因', dataIndex: 'reason', ellipsis: true },
                  ]}
                />
              </div>
            ),
          }}
          columns={[
            { title: '大区', dataIndex: 'region', width: 140 },
            { title: '部门', dataIndex: 'department', width: 160 },
            { title: '人数', dataIndex: 'personCount', width: 80, align: 'right' },
            { title: '调整笔数', width: 90, align: 'right', render: (_v: any, r: any) => r.people.length },
            {
              title: '待支付金额',
              dataIndex: 'amount',
              align: 'right',
              render: (v: any) => `¥${fmtMoney(v)}`,
            },
            {
              title: '操作',
              width: 110,
              render: (_v: any, r: any) => (
                <span className="text-xs text-blue-600">展开查看人员（{r.personCount} 人）</span>
              ),
            },
          ]}
        />
        <div className="mt-3 flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 pt-3">
          <div className="text-xs text-slate-500">
            仅列出已批准且尚未进入批次的调整。生成后将按来源单、员工和金额再次核对。
          </div>
          <Button
            type="primary"
            icon={<ThunderboltOutlined />}
            disabled={!canFinance || !periodReady || !!actingKey || (!activeBatch && totalAmount <= 0)}
            onClick={openConfirm}
          >
            {batchCtaLabel}
          </Button>
        </div>
      </Card>

      <Card
        className="!mt-4"
        id="payment-batch-list"
        title={`支付批次（当前期间 ${monthValue}：${periodBatches.length} 批；全部 ${batches.length} 批）`}
        styles={{ body: { padding: 12 } }}
      >
        <Table
          size="small"
          rowKey="id"
          dataSource={periodBatches}
          pagination={false}
          scroll={{ x: 1200 }}
          locale={{ emptyText: '暂无支付批次' }}
          columns={[
            { title: '批次号', dataIndex: 'batch_no', width: 190 },
            {
              title: '期间',
              dataIndex: 'period_month',
              width: 120,
              render: (v: any, r: any) => {
                const period = String(v || r.periodMonth || '').slice(0, 7);
                return (
                  <span>
                    {period || '—'}
                    {period === monthValue && (
                      <Tag color="blue" className="!ml-1">
                        当前
                      </Tag>
                    )}
                  </span>
                );
              },
            },
            { title: '笔数', dataIndex: 'line_count', width: 80, align: 'right' },
            {
              title: '金额',
              dataIndex: 'total_amount',
              width: 130,
              align: 'right',
              render: (v: any) => `¥${fmtMoney(v)}`,
            },
            {
              title: '状态',
              dataIndex: 'status',
              width: 130,
              render: (v: string, r: any) => (
                <div className="leading-5">
                  <div>{batchStatusTag(v)}</div>
                  {v === 'PAID' && <div className="text-xs">{r.receipt_reference ? '回执已登记' : '历史记录未附回执'}</div>}
                  {r.reject_reason && <div className="text-[11px] text-red-500">驳回：{r.reject_reason}</div>}
                  {r.failed_reason && <div className="text-[11px] text-red-500">失败：{r.failed_reason}</div>}
                  {r.cancel_reason && <div className="text-[11px] text-slate-400">取消：{r.cancel_reason}</div>}
                </div>
              ),
            },
            {
              title: '操作',
              width: 360,
              fixed: 'right',
              render: (_v: any, r: any) => renderBatchActions(r),
            },
          ]}
        />
      </Card>

      <Modal
        title="核对明细 · 工资支付"
        open={confirmOpen}
        onCancel={() => setConfirmOpen(false)}
        onOk={confirmBatch}
        okText={upper(activeBatch?.status) === 'DRAFT' ? '确认提交批次' : '确认生成并提交'}
        cancelText="取消"
        confirmLoading={actingKey === 'demo'}
        okButtonProps={{ disabled: !checked || !periodReady }}
        width={660}
      >
        <Alert
          className="!mb-3"
          type="warning"
          showIcon
          message="本次仅生成工资批次并提交财务审核，不执行转账。"
        />
        <Descriptions size="small" column={2} bordered>
          <Descriptions.Item label="请求期间">{targetMonth}</Descriptions.Item>
          <Descriptions.Item label="实际期间">{monthValue}</Descriptions.Item>
          <Descriptions.Item label="来源">工资调整及支付批次</Descriptions.Item>
          <Descriptions.Item label="待支付人数">{totalPeople} 人</Descriptions.Item>
          <Descriptions.Item label="待支付金额">¥{fmtMoney(totalAmount)}</Descriptions.Item>
          <Descriptions.Item label="调整笔数">{candidates.length} 笔</Descriptions.Item>
          <Descriptions.Item label="大区 / 部门">{regionCount} / {departmentCount}</Descriptions.Item>
          <Descriptions.Item label="发放范围">{companyWide ? '全公司统一发放' : '按范围发放'}</Descriptions.Item>
          <Descriptions.Item label="审核日">{reviewDate}</Descriptions.Item>
          <Descriptions.Item label="发放日">{payDate}</Descriptions.Item>
          {activeBatch && (
            <Descriptions.Item label="当前批次" span={2}>
              {activeBatch.batch_no} · {BATCH_STATUS[upper(activeBatch.status)]?.label || activeBatch.status}
            </Descriptions.Item>
          )}
        </Descriptions>
        <div className="mt-3 rounded border border-amber-200 bg-amber-50 p-3 text-xs leading-6 text-amber-700">
          确认后系统将实际执行以下操作。
          {upper(activeBatch?.status) === 'DRAFT'
            ? '提交已生成的 DRAFT 批次，进入财务审核。'
            : '生成工资支付批次并提交财务审核。'}
          提交后请在批次列表查看审批和发放状态。
        </div>
        <Checkbox
          className="!mt-3"
          checked={checked}
          onChange={(e) => setChecked(e.target.checked)}
        >
          {upper(activeBatch?.status) === 'DRAFT'
            ? '我已核对所选期间待支付明细、人员与金额，确认提交当前批次'
            : '我已核对所选期间待支付明细、人员与金额，确认生成并提交批次'}
        </Checkbox>
      </Modal>

      <Modal
        title={`${reasonTitle}${reasonModal?.batch?.batch_no ? ` · ${reasonModal.batch.batch_no}` : ''}`}
        open={!!reasonModal}
        onCancel={() => setReasonModal(null)}
        onOk={submitReason}
        okText="确认"
        cancelText="取消"
        okButtonProps={{
          danger: reasonModal?.action !== 'cancel',
          loading: reasonModal ? actingKey === `${reasonModal.action}-${reasonModal.batch?.id}` : false,
        }}
      >
        <div className="mb-2 text-sm text-slate-600">
          {reasonModal?.action === 'reject'
            ? '驳回后批次占用的工资调整单会释放回待支付池，可重新生成批次。'
            : reasonModal?.action === 'fail'
              ? '标记发放失败后批次占用的调整单会释放，并冲回已入账费用。'
              : '取消后批次占用的工资调整单会释放回待支付池。'}
        </div>
        <Input.TextArea
          rows={3}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder={reasonModal?.action === 'cancel' ? '取消原因（可选）' : '请填写原因（必填）'}
          maxLength={300}
          showCount
        />
      </Modal>

      <Modal title="登记工资支付回执" open={!!receipt} onCancel={() => !actingKey && setReceipt(null)}
        okText="确认登记" onOk={registerReceipt} confirmLoading={!!actingKey} maskClosable={false}>
        <p>请对照已完成的银行回单或财务凭证填写，本操作不会发起转账。</p>
        <p className="my-3">{targetMonth} · {receipt?.batch_no} · 应付 ¥{fmtMoney(receipt?.total_amount)}</p>
        <label>回执编号<Input maxLength={120} value={receiptNo} onChange={e => setReceiptNo(e.target.value)} /></label>
        <label>回执实付金额（元）<Input inputMode="decimal" value={paid} onChange={e => setPaid(e.target.value)} /></label>
        {receiptError && <Alert showIcon type="error" message={receiptError} />}
      </Modal>

      <Modal
        title={detail?.batch_no || '批次明细'}
        open={!!detail}
        onCancel={() => setDetail(null)}
        footer={detail?.status === 'DRAFT' && batchActionAllowed(detail, 'submit')
          ? <Button type="primary" onClick={() => confirm('提交审核',
              <>{detail.batch_no} · {detail.lines.length} 笔 · ¥{fmtMoney(detail.total_amount)}<br />请逐笔核对收款人、来源单与金额。</>,
              () => runBatchAction('submit-' + detail.id, () => payrollApi.submitBatch(detail.id, reviewLines(detail.lines)), '已提交财务审核'))}>核对明细并提交</Button>
          : null}
        width={960}
      >
        {detail && (
          <>
            <Descriptions size="small" column={3} bordered>
              <Descriptions.Item label="期间">{String(detail.period_month || '').slice(0, 7)}</Descriptions.Item>
              <Descriptions.Item label="笔数">{detail.line_count}</Descriptions.Item>
              <Descriptions.Item label="金额">¥{fmtMoney(detail.total_amount)}</Descriptions.Item>
              <Descriptions.Item label="状态" span={3}>
                {batchStatusTag(detail.status)}
              </Descriptions.Item>
              <Descriptions.Item label="提交人">{detail.submitted_by || '—'}</Descriptions.Item>
              <Descriptions.Item label="提交时间">{formatTime(detail.submitted_at) || '—'}</Descriptions.Item>
              <Descriptions.Item label="财务审核">{detail.finance_approved_by || '—'}</Descriptions.Item>
              <Descriptions.Item label="审核时间">{formatTime(detail.finance_approved_at) || '—'}</Descriptions.Item>
              <Descriptions.Item label="投送人">{detail.dispatched_by || '—'}</Descriptions.Item>
              <Descriptions.Item label="投送时间">{formatTime(detail.dispatched_at) || '—'}</Descriptions.Item>
              <Descriptions.Item label="发放确认人">{detail.paid_by || '—'}</Descriptions.Item>
              <Descriptions.Item label="发放确认时间">{formatTime(detail.paid_at) || '—'}</Descriptions.Item>
              <Descriptions.Item label="处理说明">{detail.reject_reason || detail.failed_reason || detail.cancel_reason || '—'}</Descriptions.Item>
              <Descriptions.Item label="回执编号">{detail.receipt_reference || (detail.status === 'PAID' ? '历史记录未附回执' : '尚未登记')}</Descriptions.Item>
              <Descriptions.Item label="实付金额">{detail.receipt_amount != null ? fmtMoney(detail.receipt_amount) : '—'}</Descriptions.Item>
            </Descriptions>
            {detail.archived && <Alert message="以下为释放前的明细快照，不再占用待支付调整单。" type="info" />}
            <Table
              className="mt-3"
              size="small"
              rowKey="id"
              dataSource={detail.lines || []}
              pagination={false}
              scroll={{ x: 900 }}
              columns={[
                { title: '大区', dataIndex: 'region_name', width: 120 },
                { title: '部门', dataIndex: 'department_name', width: 140 },
                { title: '人员', dataIndex: 'employee_name', width: 110 },
                { title: '调整单号', dataIndex: 'adjustment_no', width: 180 },
                { title: '收款人', dataIndex: 'payee', width: 110 },
                {
                  title: '类别',
                  dataIndex: 'category',
                  width: 90,
                  render: (v: string) => <Tag>{v === 'BONUS' ? '奖金' : v === 'SALARY' ? '工资' : v || '—'}</Tag>,
                },
                {
                  title: '金额',
                  dataIndex: 'amount',
                  width: 120,
                  align: 'right',
                  render: (v: any) => `¥${fmtMoney(v)}`,
                },
              ]}
            />
          </>
        )}
      </Modal>
    </div>
  );
}
