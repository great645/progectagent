import { useDecision } from '@/components/enterprise/Decision';
import TaskTabs from '@/components/enterprise/TaskTabs';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Alert, App, Button, Card, Form, Input, Modal, Select, Table, Tag } from 'antd';
import { ApartmentOutlined, CalculatorOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { bonusApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import {
  ApprovalChainDrawer,
  buildApprovalChain,
  getCurrentApprover,
  pickValue,
} from '@/components/ApprovalChain';
import { useAuthStore } from '@/store/useAuthStore';

const RATING_STATUS: Record<string, { color: string; label: string }> = {
  PENDING_DEPT: { color: 'orange', label: '待部门/大区负责人' },
  PENDING_DEPT_MANAGER: { color: 'orange', label: '待部门主管' },
  PENDING_DIRECT_MANAGER: { color: 'orange', label: '待直属上级' },
  PENDING_FINANCE: { color: 'blue', label: '待财务主管' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
};

const ANNUAL_STATUS: Record<string, { color: string; label: string }> = {
  PENDING_DEPT: { color: 'orange', label: '待部门主管' },
  PENDING_DIRECT_MANAGER: { color: 'orange', label: '待直属上级' },
  PENDING_FINANCE: { color: 'blue', label: '待财务主管' },
  PENDING_MANAGEMENT: { color: 'purple', label: '待管理层' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
};

const DEPT_STATUS: Record<string, { color: string; label: string }> = {
  CALCULATED: { color: 'default', label: '已计算' },
  PENDING_FINANCE: { color: 'orange', label: '待财务审批' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  PENDING_PAYROLL: { color: 'purple', label: '已推送工资调整' },
};

const GRADE_OPTIONS = ['S', 'A', 'B', 'C', 'D'].map((grade) => ({ label: grade, value: grade }));

function upper(v: any) {
  return String(v || '').trim().toUpperCase();
}

function currentMonth() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

function money(v: any) {
  return `¥${Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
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

function ratingApplicant(row: any) {
  return (
    pickValue(
      row,
      'applicantName',
      'applicant_name',
      'applicant',
      'createdByName',
      'created_by_name',
      'createdBy',
      'created_by',
    ) || '—'
  );
}

function ratingDeptApprover(row: any) {
  return (
    pickValue(
      row,
      'deptApproverName',
      'dept_approver_name',
      'deptApprovedByName',
      'dept_approved_by_name',
      'deptManagerName',
      'dept_manager_name',
      'deptApprovedBy',
      'dept_approved_by',
    ) || '部门/大区负责人'
  );
}

function ratingFinanceApprover(row: any) {
  return (
    pickValue(
      row,
      'financeApproverName',
      'finance_approver_name',
      'financeApprovedByName',
      'finance_approved_by_name',
      'financeManagerName',
      'finance_manager_name',
      'financeApprovedBy',
      'finance_approved_by',
    ) || '财务主管'
  );
}

function ratingCurrentApprover(row: any) {
  const backend = getCurrentApprover(row);
  if (backend) return backend;
  const st = upper(row?.status);
  if (st === 'APPROVED') return ratingFinanceApprover(row);
  if (st === 'REJECTED') {
    return pickValue(row, 'rejectedByName', 'rejected_by_name', 'rejectedBy', 'rejected_by') || '—';
  }
  return '—';
}

function ratingStatusTag(status: any) {
  const meta = RATING_STATUS[upper(status)];
  return <Tag color={meta?.color}>{meta?.label || status || '—'}</Tag>;
}

export default function BonusPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const role = upper(useAuthStore((s) => s.user?.role) || '');
  const canFinance = role === 'FINANCE' || role === 'ADMIN';
  const canApplyRating = role === 'ADMIN' || role === 'FINANCE';
  const canDeptApproveRating = ['SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT', 'ADMIN'].includes(role);
  const canFinanceApproveRating = role === 'FINANCE' || role === 'ADMIN';
  const canRejectRating = ['SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT', 'FINANCE', 'ADMIN'].includes(role);

  const ratingRowPermissions = (r: any) => {
    const st = upper(r?.status);
    const pending = ['PENDING_DEPT', 'PENDING_DEPT_MANAGER', 'PENDING_FINANCE'].includes(st);
    const backend = parseBool(pickValue(r, 'canApprove', 'can_approve'));
    if (backend !== undefined) return { approve: backend && pending, reject: backend && pending };
    const approve =
      st === 'PENDING_DEPT' || st === 'PENDING_DEPT_MANAGER'
        ? canDeptApproveRating
        : st === 'PENDING_FINANCE'
          ? canFinanceApproveRating
          : false;
    return { approve, reject: pending && canRejectRating };
  };

  const [data, setData] = useState<any>(null);
  const [deptRows, setDeptRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [rejectTarget, setRejectTarget] = useState<any>(null);
  const [rejectReason, setRejectReason] = useState('');
  const [formulaOpen, setFormulaOpen] = useState(false);
  const [ratingOpen, setRatingOpen] = useState(false);
  const [ratingSaving, setRatingSaving] = useState(false);
  const [ratingRejectTarget, setRatingRejectTarget] = useState<any>(null);
  const [ratingRejectReason, setRatingRejectReason] = useState('');
  const [ratingChainRow, setRatingChainRow] = useState<any>(null);
  const [ratingForm] = Form.useForm();

  const load = useCallback(() => {
    setLoading(true);
    Promise.all([bonusApi.overview(), bonusApi.department()])
      .then(([overviewRes, deptRes]) => {
        setData(overviewRes.data.data);
        setDeptRows(deptRes.data.data || []);
      })
      .catch((err: any) => message.error(apiError(err, '绩效奖金数据加载失败')))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => {
    load();
  }, [load]);

  const run = async (fn: () => Promise<any>, ok: string) => {
    try {
      const res = await fn();
      const result = res?.data?.data;
      if (ok === '__DEPT_GENERATE__') {
        message.success(
          result?.updated
            ? `部门奖金已重算：更新 ${result.updated} 条`
            : result?.reason || '该期间无可计算的 CALCULATED 部门奖金记录',
        );
      } else if (ok === '__DEPT_PUSH__') {
        message.success(
          `部门奖金已推送工资调整：推送 ${result?.pushed ?? 0} 条，跳过 ${result?.skippedNoEmployee ?? 0} 条`,
        );
      } else if (ok === '__MONTHLY_GENERATE__') {
        message.success(`月度奖金已生成：${result?.generated ?? 0} 条，跳过 ${result?.skipped ?? 0} 条`);
      } else {
        message.success(ok);
      }
      load();
    } catch (err: any) {
      message.error(apiError(err, '操作失败，请检查当前角色'));
    }
  };

  const monthly = data?.monthly || [];
  const annual = data?.annual || [];
  const annualRows = data?.annualRows || [];
  const ratings = data?.ratings || [];
  const departmentRows = deptRows.length ? deptRows : data?.departmentBonus || [];
  const month = data?.month;
  const year = data?.year;
  const monthLabel = month || '当前期间';
  const yearLabel = year || '当前年度';

  const repOptions = useMemo(() => {
    const map = new Map<number, string>();
    const add = (rawId: any, rawName: any) => {
      const id = Number(rawId);
      if (!id) return;
      if (!map.has(id)) map.set(id, String(rawName || `销售代表 ${id}`));
    };
    for (const r of monthly) add(pickValue(r, 'repId', 'rep_id'), pickValue(r, 'repName', 'rep_name'));
    for (const r of annual) add(pickValue(r, 'repId', 'rep_id'), pickValue(r, 'repName', 'rep_name'));
    for (const r of ratings) add(pickValue(r, 'rep_id', 'repId'), pickValue(r, 'rep_name', 'repName'));
    return Array.from(map.entries()).map(([value, label]) => ({
      value,
      label: `${label}（ID ${value}）`,
    }));
  }, [monthly, annual, ratings]);

  const submitReject = async () => {
    if (!rejectTarget) return;
    if (!rejectReason.trim()) {
      message.warning('驳回原因不能为空');
      return;
    }
    try {
      await bonusApi.rejectDepartment(rejectTarget.id, rejectReason.trim());
      message.success('部门奖金已驳回');
      setRejectTarget(null);
      setRejectReason('');
      load();
    } catch (err: any) {
      message.error(apiError(err, '驳回失败'));
    }
  };

  const openRatingModal = () => {
    ratingForm.resetFields();
    ratingForm.setFieldsValue({ periodMonth: data?.month || currentMonth() });
    setRatingOpen(true);
  };

  const submitRating = async () => {
    let values: any;
    try {
      values = await ratingForm.validateFields();
    } catch {
      return;
    }
    setRatingSaving(true);
    try {
      const payload: any = {
        repId: values.repId,
        periodMonth: values.periodMonth,
        newGrade: values.newGrade,
        reason: values.reason.trim(),
      };
      if (values.oldGrade) payload.oldGrade = values.oldGrade;
      const res = await bonusApi.createRating(payload);
      const created = res?.data?.data;
      const st = created?.status;
      message.success(`评级调整已提交${st ? `（${RATING_STATUS[upper(st)]?.label || st}）` : ''}`);
      setRatingOpen(false);
      ratingForm.resetFields();
      load();
    } catch (err: any) {
      message.error(apiError(err, '评级调整提交失败，请检查角色与期间'));
    } finally {
      setRatingSaving(false);
    }
  };

  const submitRatingReject = async () => {
    if (!ratingRejectTarget) return;
    if (!ratingRejectReason.trim()) {
      message.warning('驳回原因不能为空');
      return;
    }
    try {
      await bonusApi.rejectRating(ratingRejectTarget.id, ratingRejectReason.trim());
      message.success('评级调整已驳回');
      setRatingRejectTarget(null);
      setRatingRejectReason('');
      load();
    } catch (err: any) {
      message.error(apiError(err, '评级调整驳回失败'));
    }
  };

  const ratingChainSteps = ratingChainRow
    ? buildApprovalChain(ratingChainRow, { source: 'RATING' })
    : [];
  const ratingChainSummary = ratingChainRow
    ? [
        { label: '销售代表', value: pickValue(ratingChainRow, 'rep_name', 'repName') || '—' },
        {
          label: '期间',
          value: String(pickValue(ratingChainRow, 'period_month', 'periodMonth') || '').slice(0, 7) || '—',
        },
        { label: '原评级', value: ratingChainRow.old_grade || ratingChainRow.oldGrade || '—' },
        { label: '申请评级', value: ratingChainRow.new_grade || ratingChainRow.newGrade || '—' },
        { label: '申请人', value: ratingApplicant(ratingChainRow) },
        { label: '当前审批人', value: ratingCurrentApprover(ratingChainRow) },
        { label: '部门/大区负责人', value: ratingDeptApprover(ratingChainRow) },
        { label: '财务主管', value: ratingFinanceApprover(ratingChainRow) },
        { label: '状态', value: ratingStatusTag(ratingChainRow.status) },
      ]
    : [];

  return (
    <div>
      <PageHeader
        title="绩效奖金"
        subtitle="按月核对奖金和部门分配，按年核对年终奖。评级调整需经部门或大区负责人及财务主管批准。"
        extra={
          <Button icon={<CalculatorOutlined />} onClick={() => setFormulaOpen(true)}>奖金计算公式</Button>
        }
      />
      <div className="report-page-kpis">
        <MetricCard
          label="本月月度奖金"
          value={money(monthly.reduce((s: number, r: any) => s + Number(r.bonusAmount || 0), 0))}
          hint={`期间 ${monthLabel}`}
          tone="violet"
        />
        <MetricCard
          label="非销售部门奖金"
          value={money(departmentRows.reduce((s: number, r: any) => s + Number(r.amount || 0), 0))}
          hint={`期间 ${monthLabel}`}
          tone="blue"
        />
        <MetricCard
          label="待审批评级"
          value={ratings.filter((r: any) => upper(r.status) !== 'APPROVED').length}
          tone="amber"
        />
        <MetricCard
          label="年终奖待审批"
          value={annualRows.filter((r: any) => upper(r.status) !== 'APPROVED').length}
          hint={`年度 ${yearLabel}`}
          tone="red"
        />
      </div>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <div className="mb-1 flex items-center gap-2 text-sm font-semibold text-slate-700">
              <CalculatorOutlined /> 奖金计算公式
            </div>
            <div className="text-sm leading-7 text-slate-600">
              <div>
                {data?.formula?.monthly ||
                  '月度奖金 = 销售额 × base_rate(0.0050) × 回款系数 × 评级系数；回款率 < 80% 时回款系数=0，否则 min(回款率/80%, 1.2)；毛利率 < 30% 不发；评级取目标期间及之前最新已批准调整'}
              </div>
              <div>
                {data?.formula?.annual ||
                  '年终奖 = (年度销售额 × 0.2% + 年度毛利 × 1%) × 年度评级系数 × 在职月数 ÷ 12；年度评级取年度内最新已批准调整，无则取年度末前最新已批准调整'}
              </div>
              <div>评级系数：{data?.formula?.gradeFactor || 'S=1.2，A=1.1，B=1.0，C=0.8，D=0.5'}</div>
            </div>
          </div>
        </div>
      </Card>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <TaskTabs
          items={[
            {
              key: 'monthly',
              label: '月度奖金',
              children: (
                <>
                  {canFinance && (
                    <div className="mb-2 flex justify-end">
                      <Button
                        icon={<ThunderboltOutlined />}
                        onClick={() => confirm('生成月度奖金', '奖金期间 ' + month, () => run(() => bonusApi.generateMonthly(month), '__MONTHLY_GENERATE__'))}
                      >
                        生成本月奖金
                      </Button>
                    </div>
                  )}
                  <Table
                    size="small"
                    rowKey="repId"
                    loading={loading}
                    dataSource={monthly}
                    pagination={false}
                    columns={[
                      { title: '销售代表', dataIndex: 'repName', width: 110 },
                      { title: '大区', dataIndex: 'regionName', width: 100 },
                      { title: '销售额', dataIndex: 'salesAmount', width: 120, align: 'right', render: money },
                      { title: '回款率', dataIndex: 'collectionRate', width: 90, align: 'right', render: (v: any) => `${v}%` },
                      { title: '毛利率', dataIndex: 'grossMargin', width: 90, align: 'right', render: (v: any) => `${v}%` },
                      { title: '评级', dataIndex: 'grade', width: 70, render: (v: string) => <Tag color="purple">{v}</Tag> },
                      { title: '回款系数', dataIndex: 'collectionFactor', width: 90, align: 'right' },
                      { title: '评级系数', dataIndex: 'gradeFactor', width: 90, align: 'right' },
                      { title: '本期抵扣', dataIndex: 'clawbackAmount', width: 110, align: 'right', render: (v:any) => v == null ? '未记录' : money(v) },
                      { title: '月度奖金', dataIndex: 'bonusAmount', width: 110, align: 'right', render: money },
                    ]}
                  />
                  <h3 className="mt-5 mb-2 font-semibold">追回台账 · 全部可见期间</h3>
                  <Table size="small" rowKey="id" dataSource={data?.clawbackLedger || []} pagination={{pageSize:8}}
                    columns={[
                      {title:'代表',render:(_,r:any)=>repOptions.find(o=>o.value===r.rep_id)?.label || '待核对代表'},
                      {title:'原期间',dataIndex:'origin_period',render:v=>v?.slice(0,7) || '缺失'},
                      {title:'登记金额',dataIndex:'clawback_amount',render:money},
                      {title:'抵扣期间',dataIndex:'applied_period',render:v=>v?.slice(0,7) || '未登记'},
                      {title:'已抵扣',dataIndex:'applied_amount',render:money},
                      {title:'核对结果',render:(_,r:any)=>r.status==='APPLIED'
                        ? Number(r.applied_amount)===Number(r.clawback_amount) ? '全额抵扣' : <Tag color="orange">金额不一致，请财务核实余额</Tag>
                        : r.status==='PENDING'?'待抵扣':r.status==='REVIEW'?'退款额待复核，未扣奖':r.status==='WAIVED'?'已核准不扣':r.status},
                      {title:'原因',dataIndex:'reason',render:v=>v || '未记录'},
                    ]}/>
                </>
              ),
            },
            {
              key: 'department',
              label: '部门绩效奖金',
              children: (
                <>
                  <Alert
                    className="!mb-3"
                    type="info"
                    showIcon
                    message={data?.departmentFormula}
                    description="销售代表按月度销售额/回款/毛利计算；财务、供应链、研发、管理层按岗位绩效基数和部门 KPI 计算，不走 ToB 销售额公式。"
                  />
                  {canFinance && (
                    <div className="mb-2 flex flex-wrap justify-end gap-2">
                      <Button
                        icon={<ThunderboltOutlined />}
                        onClick={() => confirm('生成部门奖金', '奖金期间 ' + month, () => run(() => bonusApi.generateDepartment(month), '__DEPT_GENERATE__'))}
                      >
                        生成/重算部门奖金
                      </Button>
                      <Button
                        type="primary"
                        onClick={() => confirm('推送工资', '奖金期间 ' + month, () => run(() => bonusApi.pushDepartmentPayroll(month), '__DEPT_PUSH__'))}
                      >
                        推送工资调整
                      </Button>
                    </div>
                  )}
                  <Table
                    size="small"
                    rowKey="id"
                    loading={loading}
                    dataSource={departmentRows}
                    pagination={false}
                    scroll={{ x: 1320 }}
                    locale={{ emptyText: '本月暂无部门奖金记录' }}
                    columns={[
                      { title: '部门', dataIndex: 'department_name', width: 130 },
                      { title: '人员/团队', dataIndex: 'employee_name', width: 120 },
                      { title: 'KPI 得分', dataIndex: 'kpi_score', width: 100, align: 'right' },
                      { title: '岗位基数', dataIndex: 'base_amount', width: 110, align: 'right', render: money },
                      { title: '系数', dataIndex: 'coefficient', width: 80, align: 'right' },
                      { title: '部门奖金', dataIndex: 'amount', width: 110, align: 'right', render: money },
                      {
                        title: '状态',
                        dataIndex: 'status',
                        width: 130,
                        render: (v: string) => (
                          <Tag color={DEPT_STATUS[upper(v)]?.color}>{DEPT_STATUS[upper(v)]?.label || v}</Tag>
                        ),
                      },
                      { title: '审批人', dataIndex: 'approved_by', width: 100, render: (v: string) => v || '—' },
                      { title: '驳回原因', dataIndex: 'reject_reason', width: 140, ellipsis: true, render: (v: string) => v || '—' },
                      {
                        title: '操作',
                        width: 240,
                        render: (_v: any, r: any) => (
                          <div className="flex flex-wrap gap-1">
                            {canFinance && r.status === 'CALCULATED' && (
                              <Button size="small" onClick={() => confirm('提交部门奖金', '业务单号 #' + r.id, () => run(() => bonusApi.submitDepartment(r.id), '部门奖金已提交财务审批'))}>
                                提交
                              </Button>
                            )}
                            {canFinance && ['CALCULATED', 'PENDING_FINANCE'].includes(r.status) && (
                              <Button size="small" type="primary" onClick={() => confirm('批准部门奖金', '业务单号 #' + r.id, () => run(() => bonusApi.approveDepartment(r.id), '部门奖金已批准'))}>
                                审批通过
                              </Button>
                            )}
                            {canFinance && ['CALCULATED', 'PENDING_FINANCE', 'APPROVED'].includes(r.status) && (
                              <Button
                                size="small"
                                danger
                                onClick={() => {
                                  setRejectReason('');
                                  setRejectTarget(r);
                                }}
                              >
                                驳回
                              </Button>
                            )}
                            {!canFinance && ['PENDING_FINANCE', 'APPROVED'].includes(r.status) && (
                              <span className="text-xs text-slate-400">仅财务可操作</span>
                            )}
                          </div>
                        ),
                      },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'annual',
              label: '年终奖',
              children: (
                <>
                  {canFinance && (
                    <div className="mb-2 flex justify-end">
                      <Button
                        icon={<ThunderboltOutlined />}
                        onClick={() => confirm('生成年终奖', '奖金期间 ' + year, () => run(() => bonusApi.generateAnnual(year), '年终奖已生成，进入部门主管审批'))}
                      >
                        生成年度年终奖
                      </Button>
                    </div>
                  )}
                  <Table
                    size="small"
                    rowKey="repId"
                    dataSource={annual}
                    pagination={false}
                    columns={[
                      { title: '销售代表', dataIndex: 'repName', width: 110 },
                      { title: '年度销售额', dataIndex: 'salesAmount', width: 120, align: 'right', render: money },
                      { title: '年度毛利', dataIndex: 'grossProfit', width: 120, align: 'right', render: money },
                      { title: '年度评级', dataIndex: 'annualGrade', width: 90, render: (v: string) => <Tag color="purple">{v}</Tag> },
                      { title: '年终奖试算', dataIndex: 'amount', width: 120, align: 'right', render: money },
                    ]}
                  />
                  <div className="mt-4 text-sm font-semibold text-slate-700">年终奖发放审批</div>
                  <Table
                    className="mt-2"
                    size="small"
                    rowKey="id"
                    dataSource={annualRows}
                    pagination={false}
                    locale={{ emptyText: '尚未生成年终奖记录' }}
                    columns={[
                      { title: '销售代表', dataIndex: 'rep_name', width: 110 },
                      { title: '年度', dataIndex: 'year', width: 80 },
                      { title: '金额', dataIndex: 'amount', width: 110, align: 'right', render: money },
                      {
                        title: '状态',
                        dataIndex: 'status',
                        width: 120,
                        render: (v: string) => (
                          <Tag color={ANNUAL_STATUS[upper(v)]?.color}>{ANNUAL_STATUS[upper(v)]?.label || v}</Tag>
                        ),
                      },
                      {
                        title: '操作',
                        width: 320,
                        render: (_v: any, r: any) => (
                          <div className="flex flex-wrap gap-1">
                            {r.status === 'PENDING_DEPT' && (
                              <Button size="small" onClick={() => confirm('通过部门审核', '业务单号 #' + r.id, () => run(() => bonusApi.deptApproveAnnual(r.id), '部门主管已通过'))}>
                                部门主管
                              </Button>
                            )}
                            {r.status === 'PENDING_FINANCE' && (
                              <Button size="small" onClick={() => confirm('通过财务审核', '业务单号 #' + r.id, () => run(() => bonusApi.financeApproveAnnual(r.id), '财务主管已通过'))}>
                                财务主管
                              </Button>
                            )}
                            {r.status === 'PENDING_MANAGEMENT' && (
                              <Button size="small" type="primary" onClick={() => confirm('批准年终奖', '业务单号 #' + r.id, () => run(() => bonusApi.managementApproveAnnual(r.id), '管理层已批准'))}>
                                管理层
                              </Button>
                            )}
                          </div>
                        ),
                      },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'rating',
              label: '绩效评级调整',
              children: (
                <>
                  <Alert
                    className="!mb-3"
                    type="info"
                    showIcon
                    message="评级调整审批链设计：申请（管理员/财务主管）→ 部门/大区负责人 → 财务主管 → 生效"
                    description="评级取目标期间及之前最新已批准调整；年度评级取年度内最新已批准调整，无则取年度末前最新已批准调整。审批按钮按当前角色与状态显示，完整步骤见每条记录的“审批链”。"
                  />
                  <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
                    <div className="text-xs text-slate-500">
                      当前期间 {monthLabel} · 每条调整展示申请人、当前审批人、部门/大区负责人、财务主管及状态
                    </div>
                    {canApplyRating && (
                      <Button type="primary" onClick={openRatingModal}>
                        申请调整
                      </Button>
                    )}
                  </div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={loading}
                    dataSource={ratings}
                    pagination={{ pageSize: 10, showSizeChanger: false }}
                    scroll={{ x: 1900 }}
                    locale={{ emptyText: '暂无评级调整' }}
                    columns={[
                      {
                        title: '销售代表',
                        width: 110,
                        render: (_v: any, r: any) => pickValue(r, 'rep_name', 'repName') || '—',
                      },
                      {
                        title: '期间',
                        width: 100,
                        render: (_v: any, r: any) =>
                          String(pickValue(r, 'period_month', 'periodMonth') || '').slice(0, 7) || '—',
                      },
                      { title: '原评级', dataIndex: 'old_grade', width: 80, render: (v: any, r: any) => v || r.oldGrade || '—' },
                      {
                        title: '申请评级',
                        dataIndex: 'new_grade',
                        width: 90,
                        render: (v: any, r: any) => <Tag color="purple">{v || r.newGrade || '—'}</Tag>,
                      },
                      { title: '原因', dataIndex: 'reason', ellipsis: true },
                      {
                        title: '申请人',
                        width: 100,
                        render: (_v: any, r: any) => ratingApplicant(r),
                      },
                      {
                        title: '当前审批人',
                        width: 130,
                        render: (_v: any, r: any) => ratingCurrentApprover(r),
                      },
                      {
                        title: '部门/大区负责人',
                        width: 140,
                        render: (_v: any, r: any) => ratingDeptApprover(r),
                      },
                      {
                        title: '财务主管',
                        width: 110,
                        render: (_v: any, r: any) => ratingFinanceApprover(r),
                      },
                      {
                        title: '状态',
                        dataIndex: 'status',
                        width: 160,
                        render: (v: any) => ratingStatusTag(v),
                      },
                      {
                        title: '操作',
                        width: 300,
                        fixed: 'right',
                        render: (_v: any, r: any) => {
                          const st = upper(r.status);
                          const perm = ratingRowPermissions(r);
                          return (
                            <div className="flex flex-wrap items-center gap-1">
                              <Button size="small" icon={<ApartmentOutlined />} onClick={() => setRatingChainRow(r)}>
                                审批链
                              </Button>
                              {st === 'PENDING_DEPT' && perm.approve && canDeptApproveRating && (
                                <Button
                                  size="small"
                                  type="primary"
                                  onClick={() => confirm('通过评级调整', '业务单号 #' + r.id, () => run(() => bonusApi.deptApproveRating(r.id), '部门/大区负责人已通过'))}
                                >
                                  部门审批
                                </Button>
                              )}
                              {st === 'PENDING_FINANCE' && perm.approve && canFinanceApproveRating && (
                                <Button
                                  size="small"
                                  type="primary"
                                  onClick={() => confirm('批准评级调整', '业务单号 #' + r.id, () => run(() => bonusApi.financeApproveRating(r.id), '财务主管已批准'))}
                                >
                                  财务审批
                                </Button>
                              )}
                              {['PENDING_DEPT', 'PENDING_FINANCE'].includes(st) && perm.reject && (
                                <Button
                                  size="small"
                                  danger
                                  onClick={() => {
                                    setRatingRejectReason('');
                                    setRatingRejectTarget(r);
                                  }}
                                >
                                  驳回
                                </Button>
                              )}
                              {st === 'APPROVED' && <span className="text-xs text-green-600">已生效</span>}
                              {['PENDING_DEPT', 'PENDING_DEPT_MANAGER', 'PENDING_FINANCE'].includes(st) &&
                                !perm.approve &&
                                !perm.reject && (
                                  <span className="text-xs text-slate-400">待节点审批</span>
                                )}
                            </div>
                          );
                        },
                      },
                    ]}
                  />
                </>
              ),
            },
          ]}
        />
      </Card>

      <Modal
        title="奖金计算公式"
        open={formulaOpen}
        onCancel={() => setFormulaOpen(false)}
        footer={<Button onClick={() => setFormulaOpen(false)}>知道了</Button>}
        width={700}
      >
        <div className="space-y-2 text-sm leading-7 text-slate-700">
          <div>
            <strong>月度奖金</strong>：销售额 × base_rate(0.0050) × 回款系数 × 评级系数。
          </div>
          <div>回款率 &lt; 80% 时，回款系数 = 0；否则回款系数 = min(回款率 / 80%, 1.2)。</div>
          <div>毛利率 &lt; 30% 不发；评级取目标期间及之前最新已批准调整。</div>
          <div>
            <strong>年终奖</strong>：(年度销售额 × 0.2% + 年度毛利 × 1%) × 年度评级系数 × 在职月数 ÷ 12。
          </div>
          <div>年度评级取年度内最新已批准调整，无则取年度末前最新已批准调整。</div>
          <div>
            <strong>评级系数</strong>：S = 1.2；A = 1.1；B = 1.0；C = 0.8；D = 0.5。
          </div>
        </div>
      </Modal>

      <Modal
        title="申请绩效评级调整"
        open={ratingOpen}
        onCancel={() => setRatingOpen(false)}
        onOk={submitRating}
        confirmLoading={ratingSaving}
        okText="提交申请"
        cancelText="取消"
        width={560}
      >
        <div className="mb-3 rounded border border-blue-200 bg-blue-50 p-3 text-xs leading-6 text-blue-700">
          审批链设计：申请（管理员/财务主管）→ 部门/大区负责人 → 财务主管 → 生效。提交后由 backend 按既有评级审批流程流转。
        </div>
        <Form form={ratingForm} layout="vertical">
          <Form.Item name="repId" label="销售代表" rules={[{ required: true, message: '请选择销售代表' }]}>
            <Select
              showSearch
              optionFilterProp="label"
              placeholder={repOptions.length ? '选择销售代表' : '当前期间暂无可选销售代表'}
              options={repOptions}
            />
          </Form.Item>
          <Form.Item
            name="periodMonth"
            label="目标期间"
            rules={[
              { required: true, message: '请填写目标期间' },
              { pattern: /^\d{4}-(0[1-9]|1[0-2])$/, message: '格式 YYYY-MM' },
            ]}
          >
            <Input placeholder="YYYY-MM" />
          </Form.Item>
          <Form.Item name="oldGrade" label="原评级（可留空，由后端自动取上一生效评级）">
            <Select allowClear options={GRADE_OPTIONS} placeholder="留空自动获取" />
          </Form.Item>
          <Form.Item name="newGrade" label="申请评级" rules={[{ required: true, message: '请选择申请评级' }]}>
            <Select options={GRADE_OPTIONS} />
          </Form.Item>
          <Form.Item name="reason" label="调整原因" rules={[{ required: true, message: '请填写调整原因' }]}>
            <Input.TextArea rows={3} maxLength={300} showCount placeholder="说明评级调整依据" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={`驳回评级调整${ratingRejectTarget?.rep_name ? ` · ${ratingRejectTarget.rep_name}` : ''}`}
        open={!!ratingRejectTarget}
        onCancel={() => setRatingRejectTarget(null)}
        onOk={submitRatingReject}
        okText="确认驳回"
        cancelText="取消"
        okButtonProps={{ danger: true }}
      >
        <Input.TextArea
          rows={3}
          value={ratingRejectReason}
          onChange={(e) => setRatingRejectReason(e.target.value)}
          placeholder="请填写驳回原因（必填）"
          maxLength={300}
          showCount
        />
      </Modal>

      <Modal
        title="驳回部门奖金"
        open={!!rejectTarget}
        onCancel={() => setRejectTarget(null)}
        onOk={submitReject}
        okButtonProps={{ danger: true }}
      >
        <div className="mb-2 text-sm text-slate-600">
          部门：{rejectTarget?.department_name}，人员/团队：{rejectTarget?.employee_name}
        </div>
        <Input.TextArea
          rows={3}
          placeholder="驳回原因（必填）"
          value={rejectReason}
          onChange={(e) => setRejectReason(e.target.value)}
        />
      </Modal>

      <ApprovalChainDrawer
        open={!!ratingChainRow}
        onClose={() => setRatingChainRow(null)}
        title={`评级调整审批链${ratingChainRow?.id ? ` · #${ratingChainRow.id}` : ''}`}
        steps={ratingChainSteps}
        summary={ratingChainSummary}
      />
    </div>
  );
}
