import ReviewDesk, { DocumentDrill } from './ReviewDesk';
import TaskTabs from '@/components/enterprise/TaskTabs';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Alert,
  App,
  Button,
  Card,
  Col,
  Empty,
  Progress,
  Row,
  Select,
  Space,
  Table,
  Tag,
  Dropdown,
} from 'antd';
import { DownOutlined, ReloadOutlined, RightOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { financeApi, salesPerfApi } from '@/api/financeApi';
import { payrollApi } from '@/api/financeWorkflowApi';
import { financeReconciliationApi } from '@/api/financeReconciliationApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';
import {
  aggregateSalesRows,
  asRows,
  buildApSummary,
  buildArSummary,
  buildPayrollSummary,
  buildResponsibilityCenters,
  buildTobSummary,
  normalizeAgingRow,
  num,
  pctPart,
  pick,
  pickNum,
  recentMonths,
} from '@/utils/financeInsights';

const ADJ_STATUS: Record<string, { color: string; label: string }> = {
  DRAFT: { color: 'default', label: '草稿' },
  PENDING: { color: 'orange', label: '待审批' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
};

const BATCH_STATUS: Record<string, { color: string; label: string }> = {
  DRAFT: { color: 'default', label: '待提交' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  APPROVED: { color: 'blue', label: '已批准待发放' },
  DISPATCHED: { color: 'green', label: '已投送财会' },
  PAID: { color: 'green', label: '已发放' },
  FAILED: { color: 'red', label: '发放失败' },
  CANCELLED: { color: 'default', label: '已取消' },
};

const PAYABLE_STATUS: Record<string, { color: string; label: string }> = {
  OPEN: { color: 'orange', label: '未付款' },
  PARTIAL: { color: 'blue', label: '部分付款' },
  PAID: { color: 'green', label: '已结清' },
  OVERDUE: { color: 'red', label: '逾期' },
};

const INVOICE_STATUS: Record<string, { color: string; label: string }> = {
  PAID: { color: 'green', label: '已结清' },
  PARTIAL: { color: 'blue', label: '部分回款' },
  OPEN: { color: 'orange', label: '未回款' },
  OVERDUE: { color: 'red', label: '逾期' },
};

const MATCH_STATUS: Record<string, { color: string; label: string }> = {
  PENDING_INVOICE: { color: 'default', label: '待发票' },
  MATCHED: { color: 'green', label: '匹配一致' },
  MISMATCH: { color: 'red', label: '匹配差异' },
  MATCHED_OVERRIDE: { color: 'purple', label: '人工确认' },
};

const INCOME_STATUS: Record<string, { color: string; label: string }> = {
  PENDING: { color: 'orange', label: '待审批' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  DRAFT: { color: 'default', label: '草稿' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
};

const CENTER_TYPE: Record<string, { color: string; label: string }> = {
  PROFIT_CENTER: { color: 'green', label: '利润中心' },
  COST_CENTER: { color: 'amber', label: '成本中心' },
  UNASSIGNED: { color: 'default', label: '未分配' },
};

function fmtMoney(v: any): string {
  if (v === null || v === undefined || v === '') return '—';
  const n = Number(v);
  if (!Number.isFinite(n)) return '—';
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

function fmtPct(v: any): string {
  if (v === null || v === undefined || v === '') return '—';
  const n = Number(v);
  if (!Number.isFinite(n)) return '—';
  return `${n.toFixed(2)}%`;
}

function statusTag(map: Record<string, { color: string; label: string }>, value: any) {
  const key = String(value ?? '').toUpperCase();
  const item = map[key];
  if (!item) return <Tag>{value ? String(value) : '—'}</Tag>;
  return <Tag color={item.color}>{item.label}</Tag>;
}

export default function FinancePage() {
  const { message } = App.useApp();
  const navigate = useNavigate();
  const role = (useAuthStore((s) => s.user?.role) || '').toUpperCase();
  const canViewSalesPerf =
    role === 'ADMIN' || role === 'MANAGEMENT' || role.startsWith('SALES_');

  const currentMonth = useMemo(() => dayjs().format('YYYY-MM'), []);
  const [month, setMonth] = useState<string | undefined>(undefined);
  const [data, setData] = useState<any>(null);
  const [payrollOverview, setPayrollOverview] = useState<any>(null);
  const [apFallback, setApFallback] = useState<any[] | null>(null);
  const [tobFallback, setTobFallback] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [reloadKey, setReloadKey] = useState(0);

  const requestVersion = useRef(0);
  const [failed, setFailed] = useState(false);
  const load = useCallback(async () => {
    const version = ++requestVersion.current;
    const current = () => version === requestVersion.current;
    setFailed(false);
    setLoading(true);
    try {
      const res = await financeApi.overview(month);
      if (!current()) return;
      const d = res.data.data || {};
      setData(d);
      const resolved = month || d.month;
      const tasks: Promise<void>[] = [];

      // 工资/支付批次明细走现有 payroll overview，同时作为 payrollSummary 缺失时的降级来源
      tasks.push(
        payrollApi
          .overview(resolved)
          .then((r) => { if (current()) setPayrollOverview(r.data.data || null); })
          .catch(() => { if (current()) setPayrollOverview(null); }),
      );

      // AP 汇总字段未落地时，用现有应付列表接口做派生（只读）
      if (!d.apSummary) {
        tasks.push(
          financeReconciliationApi
            .payables()
            .then((r) => { if (current()) setApFallback(asRows(r.data.data)); })
            .catch(() => { if (current()) setApFallback(null); }),
        );
      } else {
        setApFallback(null);
      }

      // ToB 销售绩效：优先使用财务总览 tobPerformance；缺失且角色可访问时调用现有 /sales-perf/overview
      if (!d.tobPerformance && canViewSalesPerf) {
        tasks.push(
          salesPerfApi
            .overview(resolved)
            .then((r) => { if (current()) setTobFallback(r.data.data || null); })
            .catch(() => { if (current()) setTobFallback(null); }),
        );
      } else {
        setTobFallback(null);
      }

      await Promise.all(tasks);
    } catch {
      if (current()) setFailed(true);
    } finally {
      if (current()) setLoading(false);
    }
  }, [month, canViewSalesPerf, message]);

  useEffect(() => {
    load();
  }, [load, reloadKey]);

  const resolvedMonth = data?.month || month || currentMonth;
  const monthOptions = useMemo(() => {
    const set = new Set<string>(recentMonths(currentMonth, 18));
    if (data?.month) set.add(data.month);
    return [
      { label: `自动 · ${currentMonth}`, value: '' },
      ...Array.from(set)
        .sort()
        .reverse()
        .map((m) => ({ label: m, value: m })),
    ];
  }, [currentMonth, data?.month]);

  const ar = useMemo(() => buildArSummary(data), [data]);
  const ap = useMemo(() => buildApSummary(data, apFallback), [data, apFallback]);
  const payroll = useMemo(() => buildPayrollSummary(data, payrollOverview), [data, payrollOverview]);
  const tob = useMemo(() => buildTobSummary(data, tobFallback), [data, tobFallback]);
  const centers = useMemo(() => buildResponsibilityCenters(data), [data]);

  const revenue = num(data?.revenue);
  const cost = num(data?.cost);
  const expense = num(data?.expenseTotal);
  const netProfit = num(data?.netProfit);
  const compBase = Math.max(revenue, 1);

  const byRegionRows = useMemo(
    () =>
      asRows(data?.byRegion).map((r) => ({
        ...r,
        gross_margin: pctPart(num(r.gross_profit), num(r.revenue)),
      })),
    [data?.byRegion],
  );
  const byProductRows = useMemo(
    () =>
      asRows(data?.byProduct).map((r) => ({
        ...r,
        gross_margin: pctPart(num(r.gross_profit), num(r.revenue)),
      })),
    [data?.byProduct],
  );
  const trendRows = useMemo(() => asRows(data?.trend), [data?.trend]);
  const agingRows = useMemo(() => ar.aging.map(normalizeAgingRow), [ar.aging]);
  const budgetRows = useMemo(() => asRows(data?.budgetExecutions), [data?.budgetExecutions]);
  const budgetUnmatchedRows = useMemo(() => {
    const raw = data?.budgetUnmatchedExpense;
    if (!raw) return [];
    if (Array.isArray(raw)) return asRows(raw);
    return Object.entries(raw).map(([key, amount]) => {
      const [dept, ...rest] = key.split('/');
      return { key, departmentCode: dept, category: rest.join('/') || '—', amount };
    });
  }, [data?.budgetUnmatchedExpense]);
  const budgetOverCount = budgetRows.filter((r) => r.overBudget).length;
  const unmatchedTotal = budgetUnmatchedRows.reduce((s, r) => s + num(r.amount), 0);

  const tobRows = tob.rows;
  const tobDerived = useMemo(() => (tobRows.length ? aggregateSalesRows(tobRows) : null), [tobRows]);

  const go = (path: string) => navigate(path);

  /* ------------------------------ Tab a: 经营总览 ------------------------------ */
  const overviewTab = (
    <Row gutter={[14, 14]}>
      <Col xs={24} xl={12}>
        <Card title="营收 / 成本 / 费用 / 利润构成" size="small" styles={{ body: { padding: 14 } }}>
          <div className="space-y-3">
            {[
              { name: '营业成本', value: cost, color: '#d97706', hint: '药品 / 原材料成本' },
              { name: '期间费用', value: expense, color: '#7c3aed', hint: '仅已批准 费用入账' },
              { name: '净利润', value: netProfit, color: netProfit >= 0 ? '#059669' : '#dc2626', hint: `净利率 ${fmtPct(data?.netMargin)}` },
            ].map((item) => (
              <div key={item.name}>
                <div className="mb-1 flex items-baseline justify-between text-xs">
                  <span className="text-slate-600">
                    {item.name}
                    <span className="ml-1 text-[11px] text-slate-400">{item.hint}</span>
                  </span>
                  <span className="font-semibold text-slate-800">
                    {fmtMoney(item.value)}
                    <span className="ml-1 text-slate-400">
                      {compBase ? `${((Math.abs(num(item.value)) / compBase) * 100).toFixed(2)}%` : '—'}
                    </span>
                  </span>
                </div>
                <div className="h-2 overflow-hidden rounded bg-slate-100">
                  <div
                    className="h-full rounded"
                    style={{
                      width: `${Math.min(100, compBase ? (Math.abs(num(item.value)) / compBase) * 100 : 0)}%`,
                      background: item.color,
                    }}
                  />
                </div>
              </div>
            ))}
          </div>
          <div className="mt-4 grid grid-cols-2 gap-2 border-t border-slate-100 pt-3 text-xs sm:grid-cols-4">
            <div>
              <div className="text-slate-400">营业收入</div>
              <div className="font-semibold text-slate-800">{fmtMoney(data?.revenue)}</div>
            </div>
            <div>
              <div className="text-slate-400">毛利 / 毛利率</div>
              <div className="font-semibold text-slate-800">
                {fmtMoney(data?.grossProfit)} · {fmtPct(data?.grossMargin)}
              </div>
            </div>
            <div>
              <div className="text-slate-400">期间费用</div>
              <div className="font-semibold text-slate-800">{fmtMoney(data?.expenseTotal)}</div>
            </div>
            <div>
              <div className="text-slate-400">净利润 / 净利率</div>
              <div className="font-semibold text-slate-800">
                {fmtMoney(data?.netProfit)} · {fmtPct(data?.netMargin)}
              </div>
            </div>
          </div>
        </Card>
      </Col>
      <Col xs={24} xl={12}>
        <Card
          title="月度趋势（营收 / 成本 / 回款）"
          size="small"
          extra={<span className="text-[11px] text-slate-400">来源：fin_invoice 按月汇总</span>}
          styles={{ body: { padding: 10 } }}
        >
          <Table
            size="small"
            rowKey="month"
            loading={loading}
            dataSource={trendRows}
            pagination={false}
            scroll={{ y: 210 }}
            locale={{ emptyText: '暂无月度趋势数据' }}
            columns={[
              { title: '月份', dataIndex: 'month', width: 86 },
              { title: '营收', dataIndex: 'revenue', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '成本', dataIndex: 'cost', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '回款', dataIndex: 'collected', align: 'right', render: (v: any) => fmtMoney(v) },
              {
                title: '回款率',
                align: 'right',
                width: 86,
                render: (_v: any, r: any) => fmtPct(pctPart(num(r.collected), num(r.revenue))),
              },
            ]}
          />
        </Card>
      </Col>
      <Col xs={24} xl={12}>
        <Card title="按大区损益" size="small" extra={<span className="text-[11px] text-slate-400">单位：元</span>} styles={{ body: { padding: 10 } }}>
          <Table
            size="small"
            rowKey="region_name"
            loading={loading}
            dataSource={byRegionRows}
            pagination={false}
            locale={{ emptyText: '暂无大区损益数据' }}
            columns={[
              { title: '大区', dataIndex: 'region_name' },
              { title: '营收', dataIndex: 'revenue', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '成本', dataIndex: 'cost', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '毛利', dataIndex: 'gross_profit', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '毛利率', dataIndex: 'gross_margin', align: 'right', render: (v: any) => fmtPct(v) },
              { title: '应收', dataIndex: 'receivable', align: 'right', render: (v: any) => fmtMoney(v) },
            ]}
          />
        </Card>
      </Col>
      <Col xs={24} xl={12}>
        <Card title="产品毛利 Top" size="small" extra={<span className="text-[11px] text-slate-400">按营收降序 Top 10</span>} styles={{ body: { padding: 10 } }}>
          <Table
            size="small"
            rowKey="product_name"
            loading={loading}
            dataSource={byProductRows}
            pagination={false}
            locale={{ emptyText: '暂无产品毛利数据' }}
            columns={[
              { title: '产品', dataIndex: 'product_name', ellipsis: true },
              { title: '营收', dataIndex: 'revenue', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '毛利', dataIndex: 'gross_profit', align: 'right', render: (v: any) => fmtMoney(v) },
              { title: '毛利率', dataIndex: 'gross_margin', align: 'right', render: (v: any) => fmtPct(v) },
            ]}
          />
        </Card>
      </Col>
    </Row>
  );

  /* --------------------------- Tab b: 成本与利润中心 --------------------------- */
  const centerNotes = Array.isArray(data?.responsibilityCenterNotes) ? data.responsibilityCenterNotes : [];
  const profitCenterSummary = data?.profitCenterSummary;
  const costCenterSummary = data?.costCenterSummary;

  const centerTab = (
    <div>
      <Alert
        type="info"
        showIcon
        className="!mb-3"
        message="责任中心 / 成本利润中心"
        description="对比各中心的收支、毛利和往来款。预算执行率只统计已批准的费用。"
      />
      {(profitCenterSummary || costCenterSummary) && (
        <div className="mb-3 flex flex-wrap gap-2 text-xs">
          {profitCenterSummary && (
            <Tag color="green">
              利润中心 {profitCenterSummary.centerCount ?? 0} 个 · 收入 {fmtMoney(profitCenterSummary.revenue)} · 毛利{' '}
              {fmtMoney(profitCenterSummary.grossProfit)}（{fmtPct(profitCenterSummary.grossMargin)}）
            </Tag>
          )}
          {costCenterSummary && (
            <Tag color="amber">
              成本中心 {costCenterSummary.centerCount ?? 0} 个 · 费用 {fmtMoney(costCenterSummary.expense)} · 预算执行{' '}
              {fmtPct(costCenterSummary.actualBudgetExecution)}
            </Tag>
          )}
        </div>
      )}
      {centers.length ? (
        <Table
          size="small"
          rowKey="key"
          loading={loading}
          dataSource={centers}
          pagination={false}
          scroll={{ x: 1480 }}
          columns={[
            { title: '编码', dataIndex: 'code', width: 110, fixed: 'left' },
            { title: '名称', dataIndex: 'name', width: 170, fixed: 'left' },
            {
              title: '类型',
              dataIndex: 'type',
              width: 100,
              render: (v: string) => {
                const item = CENTER_TYPE[String(v || '').toUpperCase()];
                return item ? <Tag color={item.color}>{item.label}</Tag> : <Tag>{v || '—'}</Tag>;
              },
            },
            {
              title: '部门',
              width: 120,
              render: (_v: any, r: any) => r.departmentName || r.departmentCode || '—',
            },
            { title: '负责人', dataIndex: 'manager', width: 100 },
            { title: '收入', dataIndex: 'revenue', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '成本', dataIndex: 'cost', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '毛利', dataIndex: 'grossProfit', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '毛利率', dataIndex: 'grossMargin', align: 'right', width: 90, render: (v: any) => fmtPct(v) },
            { title: '费用', dataIndex: 'expense', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '应收', dataIndex: 'receivable', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '应付', dataIndex: 'payable', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '预算', dataIndex: 'budgetAmount', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            { title: '预算实际', dataIndex: 'budgetActual', align: 'right', width: 120, render: (v: any) => fmtMoney(v) },
            {
              title: '预算执行',
              dataIndex: 'executionRate',
              width: 150,
              render: (v: any) => {
                if (v === null || v === undefined || v === '') return '—';
                const n = Number(v);
                return (
                  <div className="min-w-[110px]">
                    <Progress
                      percent={Math.min(100, Math.max(0, n))}
                      size="small"
                      status={n > 100 ? 'exception' : 'normal'}
                      format={() => fmtPct(v)}
                    />
                  </div>
                );
              },
            },
          ]}
        />
      ) : (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={
            <span className="text-slate-500">
              暂无责任中心数据（财务总览未返回 byResponsibilityCenter，或当期未配置成本/利润中心）
            </span>
          }
        />
      )}
      {centerNotes.length > 0 && (
        <div className="mt-3 rounded border border-slate-100 bg-slate-50 px-3 py-2 text-[11px] leading-6 text-slate-500">
          <div className="mb-1 font-semibold text-slate-600">口径说明</div>
          {centerNotes.map((n: string, i: number) => (
            <div key={i}>· {n}</div>
          ))}
        </div>
      )}
    </div>
  );

  /* ----------------------------- Tab c: 应收与应付 ----------------------------- */
  const invoiceColumns = [
    { title: '发票号', dataIndex: 'invoice_no', width: 130 },
    { title: '客户', dataIndex: 'customer_name', ellipsis: true },
    { title: '产品', dataIndex: 'product_name', ellipsis: true },
    { title: '金额', dataIndex: 'amount', width: 110, align: 'right' as const, render: (v: any) => fmtMoney(v) },
    { title: '已回', dataIndex: 'paid_amount', width: 110, align: 'right' as const, render: (v: any) => fmtMoney(v) },
    { title: '未回', dataIndex: 'open_amount', width: 110, align: 'right' as const, render: (v: any) => fmtMoney(v) },
    {
      title: '成本口径',
      dataIndex: 'cost_basis',
      width: 90,
      render: (v: string) => <Tag color={v === 'BATCH' ? 'green' : 'default'}>{v === 'BATCH' ? '批次' : v ? '标准' : '—'}</Tag>,
    },
    { title: '到期', dataIndex: 'due_date', width: 105, render: (v: any) => (v ? String(v).slice(0, 10) : '—') },
    { title: '状态', dataIndex: 'status', width: 95, render: (v: string) => statusTag(INVOICE_STATUS, v) },
  ];

  const apColumns = [
    { title: '应付单', dataIndex: 'payable_no', width: 165, render: (v: string) =>
          v ? <Button size="small" type="link" onClick={() => go('/finance/ap-reconciliation?tab=ap&q=' + encodeURIComponent(v))}>{v}</Button> : '—' },
    { title: '供应商', dataIndex: 'supplier_name', ellipsis: true, render: (v: any) => v || '—' },
    { title: '应付金额', dataIndex: 'amount', width: 115, align: 'right' as const, render: (v: any) => fmtMoney(v) },
    { title: '已付', dataIndex: 'paid_amount', width: 110, align: 'right' as const, render: (v: any) => fmtMoney(v) },
    {
      title: '未付',
      dataIndex: 'open_amount',
      width: 115,
      align: 'right' as const,
      render: (v: any, r: any) => (
        <span className={r.isOverdue ? 'font-semibold text-red-600' : ''}>{fmtMoney(v)}</span>
      ),
    },
    {
      title: '到期日',
      dataIndex: 'due_date',
      width: 120,
      render: (v: any, r: any) => (
        <span>
          {v ? String(v).slice(0, 10) : '—'}
          {r.isOverdue && <Tag color="red" className="!ml-1">逾期</Tag>}
        </span>
      ),
    },
    { title: '状态', dataIndex: 'status', width: 95, render: (v: string) => statusTag(PAYABLE_STATUS, v) },
    {
      title: '三单匹配',
      dataIndex: 'match_status',
      width: 105,
      render: (v: any) => (v ? statusTag(MATCH_STATUS, v) : '—'),
    },
  ];

  const arApTab = (
    <div className="space-y-4">
      <Card title={resolvedMonth + ' 月结前核对'} size="small">
        <p>按开票月查出库关联和批次成本，按开票月或回款月查累计回款，按贷项月查退货，按付款月查累计核销。只列异常，不改账、不关账。</p>
        {Array.isArray(data?.monthReview) ? <Table size="small" rowKey={(r:any)=>r.kind+r.document_no}
          dataSource={data.monthReview} loading={loading} pagination={{pageSize:6}}
          locale={{emptyText:'以上五项未检出差异，其他关账条件仍须财务确认'}}
          columns={[
            {title:'单号',dataIndex:'document_no'}, {title:'关联单号',dataIndex:'related_no',render:v=>v||'缺失'},
            {title:'账面金额',dataIndex:'amount',render:v=>v==null?'缺失':fmtMoney(v)},
            {title:'对照金额',dataIndex:'compared',render:v=>v==null?'—':fmtMoney(v)},
            {title:'下一步',dataIndex:'kind',render:(v:string)=>({
              LINK:'仓库与财务核对出库和发票双向关联',COST:'成本会计核对发票成本与出库批次成本',
              RECEIPT:'应收会计核对已收与回款流水',CREDIT:'财务核对贷项、原退货与发票',
              PAYABLE:'应付会计核对累计已付与回执合计',
            } as Record<string,string>)[v] || '请财务核对'},
          ]}/> : <p role="status">尚未取得核对结果</p>}
      </Card>
      <Card
        size="small"
        title="应收与回款（AR）"
        extra={<span className="text-[11px] text-slate-400">口径：fin_invoice 金额 - 已回款；红冲冲减应收</span>}
        styles={{ body: { padding: 12 } }}
      >
        <div className="report-page-kpis mb-3">
          <MetricCard label="应收余额" value={data ? fmtMoney(ar.receivable) : '—'} tone="amber" hint={ar.fromBackend ? '来自 arSummary' : '由财务总览 / 账龄派生'} />
          <MetricCard label="逾期应收" value={data ? fmtMoney(ar.overdue) : '—'} tone="red" hint="到期日早于当前日期且未收回" />
          <MetricCard label="已回款" value={data ? fmtMoney(ar.collected) : '—'} tone="green" hint={`回款率 ${fmtPct(ar.collectionRate)}`} />
          <MetricCard label="发票数" value={ar.invoiceCount ?? '—'} hint={`回款率 ${fmtPct(ar.collectionRate)}`} tone="blue" />
        </div>
        <Row gutter={[12, 12]}>
          <Col xs={24} xl={8}>
            <div className="mb-1 text-xs font-semibold text-slate-600">应收账龄</div>
            <Table
              size="small"
              rowKey="bucket"
              loading={loading}
              dataSource={agingRows}
              pagination={false}
              locale={{ emptyText: '暂无未结清应收' }}
              columns={[
                { title: '账龄', dataIndex: 'bucket' },
                { title: '笔数', dataIndex: 'cnt', align: 'right', width: 70, render: (v: any) => v ?? '—' },
                { title: '金额', dataIndex: 'amount', align: 'right', render: (v: any) => fmtMoney(v) },
              ]}
            />
          </Col>
          <Col xs={24} xl={16}>
            <div className="mb-1 text-xs font-semibold text-slate-600">发票与回款明细</div>
            <Table
              size="small"
              rowKey="id"
              loading={loading}
              dataSource={asRows(data?.invoices)}
              pagination={{ pageSize: 8, showSizeChanger: false }}
              scroll={{ x: 900 }}
              locale={{ emptyText: '暂无发票数据' }}
              columns={invoiceColumns}
            />
          </Col>
        </Row>
      </Card>

      <Card
        size="small"
        title="应付与到期（AP）"
        extra={
          <Button type="link" size="small" onClick={() => go('/finance/ap-reconciliation')}>
            应付与对账 <RightOutlined />
          </Button>
        }
        styles={{ body: { padding: 12 } }}
      >
        <div className="report-page-kpis mb-3">
          <MetricCard label="应付未付" value={data ? fmtMoney(ap.unpaid) : '—'} tone="red" hint={ap.fromBackend ? '来自 apSummary' : '由应付列表派生'} />
          <MetricCard label="逾期应付" value={data ? fmtMoney(ap.overdue) : '—'} tone="red" hint={`${ap.overdueCount} 笔逾期`} />
          <MetricCard label="已付金额" value={data ? fmtMoney(ap.paid) : '—'} tone="green" hint={`应付总额 ${fmtMoney(ap.totalAmount)}`} />
          <MetricCard label="未结笔数" value={ap.unpaidCount} hint={`共 ${ap.count} 笔应付`} tone="amber" />
        </div>
        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={ap.rows}
          pagination={{ pageSize: 8, showSizeChanger: false }}
          scroll={{ x: 980 }}
          locale={{ emptyText: '暂无应付数据' }}
          columns={apColumns}
        />
        <div className="mt-2 text-[11px] text-slate-400">
          应付单由已放行 GRN 同步生成；三单匹配（订单/入库/发票）与付款核销请前往“应付与对账”处理。
        </div>
      </Card>
    </div>
  );

  /* ---------------------------- Tab d: 预算执行 ---------------------------- */
  const budgetTab = (
    <div>
      <Alert
        type="info"
        showIcon
        className="!mb-3"
        message="预算执行口径"
        description={
          <span>
            预算实际发生额只统计<b>已批准</b>的费用，待审和草稿不计入执行率。
            无预算科目的已批准费用单独列示，不计算执行率。当前待审费用{' '}
            <b>{data?.pendingExpenseCount ?? 0}</b> 笔 / <b>{fmtMoney(data?.pendingExpenseTotal)}</b>。
          </span>
        }
      />
      <div className="report-page-kpis mb-3">
        <MetricCard label="预算总额" value={data ? fmtMoney(data?.budgetAmount) : '—'} hint="按部门 + 科目匹配" />
        <MetricCard label="实际发生（已批准）" value={data ? fmtMoney(data?.budgetActual) : '—'} tone="amber" hint="仅含已批准的费用" />
        <MetricCard label="预算执行率" value={fmtPct(data?.budgetExecution)} tone={num(data?.budgetExecution) > 100 ? 'red' : 'violet'} hint="预算为 0 时不计算" />
        <MetricCard label="超支科目" value={budgetOverCount} tone={budgetOverCount ? 'red' : 'green'} hint="实际 > 预算" />
      </div>
      <Card title="预算执行明细" size="small" styles={{ body: { padding: 10 } }}>
        <Table
          size="small"
          rowKey={(r: any) => `${r.departmentCode}-${r.category}`}
          loading={loading}
          dataSource={budgetRows}
          pagination={false}
          locale={{ emptyText: '当期暂无预算数据' }}
          columns={[
            { title: '部门', dataIndex: 'departmentCode', width: 110 },
            { title: '科目', dataIndex: 'category', width: 140 },
            { title: '预算金额', dataIndex: 'budgetAmount', align: 'right', width: 140, render: (v: any) => fmtMoney(v) },
            { title: '实际发生', dataIndex: 'actualAmount', align: 'right', width: 140, render: (v: any) => fmtMoney(v) },
            {
              title: '执行率',
              dataIndex: 'executionRate',
              width: 190,
              render: (v: any) => {
                if (v === null || v === undefined || v === '') return '—';
                const n = Number(v);
                return (
                  <Progress
                    percent={Math.min(100, Math.max(0, n))}
                    size="small"
                    status={n > 100 ? 'exception' : 'normal'}
                    format={() => fmtPct(v)}
                  />
                );
              },
            },
            {
              title: '状态',
              dataIndex: 'overBudget',
              width: 90,
              render: (v: any) => (v ? <Tag color="red">超支</Tag> : <Tag color="green">正常</Tag>),
            },
          ]}
        />
      </Card>
      <Row gutter={[12, 12]} className="mt-3">
        <Col xs={24} xl={12}>
          <Card title="未匹配预算科目的已批准费用" size="small" extra={<span className="text-xs text-slate-400">合计 {fmtMoney(unmatchedTotal)}</span>} styles={{ body: { padding: 10 } }}>
            <Table
              size="small"
              rowKey={(r: any) => r.key ?? `${r.departmentCode}-${r.category}`}
              dataSource={budgetUnmatchedRows}
              pagination={false}
              locale={{ emptyText: '无未匹配预算的费用' }}
              columns={[
                { title: '部门', dataIndex: 'departmentCode', width: 110 },
                { title: '科目', dataIndex: 'category' },
                { title: '金额', dataIndex: 'amount', align: 'right', render: (v: any) => fmtMoney(v) },
              ]}
            />
          </Card>
        </Col>
        <Col xs={24} xl={12}>
          <Card title="待审费用（不计入预算执行）" size="small" styles={{ body: { padding: 10 } }}>
            <Table
              size="small"
              rowKey="id"
              dataSource={asRows(data?.pendingExpenseList)}
              pagination={false}
              locale={{ emptyText: '当前无待审费用' }}
              columns={[
                { title: '费用单', dataIndex: 'expense_no', width: 130 },
                { title: '部门', dataIndex: 'department_code', width: 80 },
                { title: '类别', dataIndex: 'category', width: 100 },
                { title: '金额', dataIndex: 'amount', align: 'right', render: (v: any) => fmtMoney(v) },
                { title: '状态', dataIndex: 'status', width: 100, render: (v: string) => statusTag(INCOME_STATUS, v) },
              ]}
            />
          </Card>
        </Col>
      </Row>
    </div>
  );

  /* ----------------------- Tab e: 工资与支付计划 ----------------------- */
  const payrollTab = (
    <div>
      <Alert
        type="info"
        showIcon
        className="!mb-3"
        message="工资调整与支付节奏"
        description={
          <span>
            工资调整采用 <b>财务主管 → 管理层</b> 两级审批；<b>每月 4 日</b>完成当月调整审核，<b>每月 5 日</b>发放（以财务发放通知为准）。
            已批准未进入批次的调整进入工资支付候选；支付批次经财务主管审批后投送财会统一发放。
          </span>
        }
        action={
          <Space direction="vertical" size={4}>
            <Button size="small" type="primary" onClick={() => go('/finance/payroll-adjustments')}>
              工资调整 <RightOutlined />
            </Button>
            <Button size="small" onClick={() => go('/finance/payroll-payments')}>
              工资支付 <RightOutlined />
            </Button>
          </Space>
        }
      />
      {data?.demoFallback && (
        <div className="mb-2 text-[11px] text-orange-500">
          当前月无数据，改为展示 {data.month} 的工资与支付摘要。
        </div>
      )}
      <div className="report-page-kpis mb-3">
        <MetricCard
          label="待审调整"
          value={payroll.pendingAdjustmentCount}
          tone="amber"
          hint={`金额 ${fmtMoney(payroll.pendingAdjustmentAmount)} · 待财务 ${payroll.pendingFinanceCount} 笔 / 待管理层 ${payroll.pendingManagementCount} 笔`}
        />
        <MetricCard
          label="已批未发"
          value={fmtMoney(payroll.approvedUnpaid)}
          tone="red"
          hint={`${payroll.approvedUnpaidCount} 笔待支付候选`}
        />
        <MetricCard
          label="支付在途"
          value={fmtMoney(payroll.inTransitAmount)}
          tone="blue"
          hint={`共 ${payroll.batchCount} 个支付批次`}
        />
        <MetricCard
          label="已发放"
          value={fmtMoney(payroll.paidAmount)}
          tone="green"
          hint={payroll.fromBackend ? '来自工资摘要 payrollSummary' : '由工资 overview / 批次派生'}
        />
      </div>

      <Card title="本月工资调整" size="small" styles={{ body: { padding: 10 } }}>
        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={payroll.adjustments}
          pagination={false}
          scroll={{ x: 900 }}
          locale={{ emptyText: '当期暂无工资调整单' }}
          columns={[
            { title: '调整单', dataIndex: 'adjustment_no', width: 150 },
            { title: '员工', dataIndex: 'employee_name', width: 90, render: (v: any) => v || '—' },
            { title: '类型', dataIndex: 'adjustment_type', width: 90 },
            {
              title: '金额',
              width: 110,
              align: 'right' as const,
              render: (_v: any, r: any) => {
                const signed = pick(r, ['signed_amount', 'signedAmount']);
                if (signed !== undefined) {
                  return <span className={num(signed) < 0 ? 'text-red-600' : ''}>{fmtMoney(signed)}</span>;
                }
                return fmtMoney(pick(r, ['amount']));
              },
            },
            { title: '原因', dataIndex: 'reason', ellipsis: true, render: (v: any) => v || '—' },
            {
              title: '期间',
              dataIndex: 'period_month',
              width: 90,
              render: (v: any) => (v ? String(v).slice(0, 7) : '—'),
            },
            { title: '状态', dataIndex: 'status', width: 100, render: (v: string) => statusTag(ADJ_STATUS, v) },
          ]}
        />
      </Card>

      <Row gutter={[12, 12]} className="mt-3">
        <Col xs={24} xl={13}>
          <Card title="工资支付批次" size="small" styles={{ body: { padding: 10 } }}>
            <Table
              size="small"
              rowKey="id"
              dataSource={payroll.batches}
              pagination={false}
              locale={{ emptyText: '当期暂无支付批次' }}
              columns={[
                { title: '批次号', dataIndex: 'batch_no', width: 150 },
                { title: '期间', dataIndex: 'period_month', width: 86, render: (v: any) => (v ? String(v).slice(0, 7) : '—') },
                { title: '金额', dataIndex: 'total_amount', align: 'right' as const, render: (v: any) => fmtMoney(v) },
                { title: '笔数', dataIndex: 'line_count', align: 'right' as const, width: 64, render: (v: any) => v ?? '—' },
                { title: '状态', dataIndex: 'status', width: 110, render: (v: string) => statusTag(BATCH_STATUS, v) },
              ]}
            />
          </Card>
        </Col>
        <Col xs={24} xl={11}>
          <Card
            title="支付计划（历史只读）"
            size="small"
            extra={<span className="text-[11px] text-slate-400">新发放走工资支付批次</span>}
            styles={{ body: { padding: 10 } }}
          >
            <Table
              size="small"
              rowKey="id"
              dataSource={payroll.plans}
              pagination={false}
              locale={{ emptyText: '当期暂无历史支付计划' }}
              columns={[
                { title: '计划单', dataIndex: 'plan_no', width: 140 },
                { title: '月份', dataIndex: 'plan_month', width: 86, render: (v: any) => (v ? String(v).slice(0, 7) : '—') },
                { title: '金额', dataIndex: 'total_amount', align: 'right' as const, render: (v: any) => fmtMoney(v) },
                {
                  title: '状态',
                  dataIndex: 'status',
                  width: 86,
                  render: (v: string) => <Tag color={v === 'PENDING' ? 'orange' : 'default'}>{v || '—'}</Tag>,
                },
                {
                  title: '标记',
                  dataIndex: 'ledger_flag',
                  width: 110,
                  render: (v: string) => (v ? <Tag color="default">{v === 'LEGACY_READONLY' ? '历史只读' : v}</Tag> : '—'),
                },
              ]}
            />
          </Card>
        </Col>
      </Row>
    </div>
  );

  /* ----------------------- Tab f: ToB 销售绩效摘要 ----------------------- */
  const tobPath = canViewSalesPerf ? '/sales-performance' : '/finance/bonus';
  const tobBtnText = canViewSalesPerf ? '查看 ToB 销售绩效' : '查看绩效奖金';

  const tobTab = (
    <div>
      {tob.source === null ? (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={
            <div className="space-y-2 text-slate-500">
              <div>本期暂无销售绩效摘要。</div>
              <div className="text-xs text-slate-400">
                {canViewSalesPerf
                  ? '已尝试调用 /sales-perf/overview，但未取得数据。'
                  : '当前角色（FINANCE）无 /sales-perf/overview 访问权限，可前往绩效奖金页查看月度/年度奖金汇总。'}
              </div>
              <Button type="primary" size="small" onClick={() => go(tobPath)}>
                {tobBtnText} <RightOutlined />
              </Button>
            </div>
          }
        />
      ) : (
        <>
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
            <Space wrap>
              <Tag color="purple">
                数据来源：{tob.source === 'overview' ? '财务总览 tobPerformance' : '/sales-perf/overview'}
              </Tag>
              {tob.finalCount !== undefined && <Tag color="green">已生成快照 {tob.finalCount} 人</Tag>}
              {(tob.trialCount ?? 0) > 0 && <Tag color="orange">试算未生成 {tob.trialCount} 人</Tag>}
              {tob.source === 'sales-perf' && <Tag color="default">期间 {data?.month || resolvedMonth}</Tag>}
            </Space>
            <Button type="primary" size="small" onClick={() => go(tobPath)}>
              {tobBtnText} <RightOutlined />
            </Button>
          </div>
          <div className="report-page-kpis mb-3">
            <MetricCard label="销售额" value={fmtMoney(tob.salesAmount)} tone="green" hint={`${tob.repCount ?? '—'} 名销售代表`} />
            <MetricCard label="目标" value={fmtMoney(tob.targetAmount)} hint={`达成率 ${fmtPct(tob.achievementRate)}`} />
            <MetricCard label="毛利率" value={fmtPct(tob.grossMargin)} tone="amber" hint={`毛利 ${fmtMoney(tob.grossProfit)}`} />
            <MetricCard label="回款率" value={fmtPct(tob.collectionRate)} tone="blue" hint="以财务开票与回款为准" />
            <MetricCard
              label="退货"
              value={tob.returnAmount !== undefined ? fmtMoney(tob.returnAmount) : '—'}
              tone={tob.returnAmount ? 'red' : 'green'}
              hint={
                tob.returnAmount !== undefined
                  ? `贷项/退货${tob.returnCount !== undefined ? ` ${tob.returnCount} 笔` : ''}`
                  : '暂无退货数据'
              }
            />
            <MetricCard
              label="绩效奖金（应发）"
              value={fmtMoney(tob.bonusAmount)}
              tone="violet"
              hint={
                tob.netBonusAmount !== undefined || tob.clawbackAmount !== undefined
                  ? `净额 ${fmtMoney(tob.netBonusAmount ?? tob.bonusAmount)} · 追回 ${fmtMoney(tob.clawbackAmount)}`
                  : `共 ${tobRows.length} 人 · 平均评分 ${tobDerived?.avgScore ?? '—'}`
              }
            />
            <MetricCard label="已发奖金" value={fmtMoney(tob.paidBonus)} tone="green" hint={tob.pendingBonus !== undefined ? `待发 ${fmtMoney(tob.pendingBonus)}` : '已发放口径来自奖金快照'} />
            <MetricCard label="评级 A 及以上" value={tobRows.filter((r) => r.grade === 'S' || r.grade === 'A').length} tone="violet" hint={`试算/未生成 ${tob.trialCount ?? (tobDerived?.trialCount ?? 0)} 人`} />
          </div>
          {tobRows.length ? (
            <Table
              size="small"
              rowKey="key"
              dataSource={tobRows}
              pagination={{ pageSize: 8, showSizeChanger: false }}
              scroll={{ x: 1200 }}
              columns={[
                { title: '销售代表', dataIndex: 'repName', width: 96 },
                { title: '大区', dataIndex: 'regionName', width: 100 },
                { title: '客户归属', dataIndex: 'customerAttribution', width: 120, render: (v: any) => v || '—' },
                { title: '目标', dataIndex: 'targetAmount', align: 'right', width: 110, render: (v: any) => fmtMoney(v) },
                { title: '销售额', dataIndex: 'salesAmount', align: 'right', width: 110, render: (v: any) => fmtMoney(v) },
                { title: '达成率', dataIndex: 'achievementRate', align: 'right', width: 86, render: (v: any) => fmtPct(v) },
                { title: '毛利率', dataIndex: 'grossMargin', align: 'right', width: 86, render: (v: any) => fmtPct(v) },
                { title: '回款率', dataIndex: 'collectionRate', align: 'right', width: 86, render: (v: any) => fmtPct(v) },
                { title: '退货', dataIndex: 'returnAmount', align: 'right', width: 100, render: (v: any) => fmtMoney(v) },
                { title: '评分', dataIndex: 'score', align: 'right', width: 70, render: (v: any) => v ?? '—' },
                {
                  title: '评级',
                  dataIndex: 'grade',
                  width: 78,
                  render: (v: string) => {
                    const color = v === 'S' ? 'purple' : v === 'A' ? 'green' : v === 'B' ? 'blue' : v === 'C' ? 'orange' : 'red';
                    return v ? <Tag color={color}>{v}</Tag> : '—';
                  },
                },
                { title: '应发奖金', dataIndex: 'bonusAmount', align: 'right', width: 100, render: (v: any) => fmtMoney(v) },
                {
                  title: '状态',
                  dataIndex: 'bonusStatusLabel',
                  width: 110,
                  render: (v: string, r: any) => {
                    const trial = r.bonusSource === 'TRIAL' || r.bonusFinal === false || r.bonusStatus === 'NOT_GENERATED';
                    const color = trial ? 'orange' : /已发放|已投送|已批准|已生成/.test(v || '') ? 'green' : 'blue';
                    return v ? <Tag color={color}>{v}</Tag> : '—';
                  },
                },
              ]}
            />
          ) : (
            <div className="text-xs text-slate-400">汇总字段未包含销售代表明细行，可前往 ToB 销售绩效页查看明细。</div>
          )}
          <div className="mt-2 text-[11px] text-slate-400">
            口径：奖金与评级与绩效奖金页一致，已生成月份读取月度奖金快照（最终），未生成月份按规则试算；
            评级取目标期间及之前最新已批准评级；奖金审批后推送工资调整单并进入工资支付批次。
          </div>
        </>
      )}
    </div>
  );

  return (
    <div className="finance-work">
      <PageHeader title="财务总览" extra={<>
        <Select style={{width:150}} aria-label="财务期间" value={month ?? ''} options={monthOptions}
          onChange={v=>setMonth(v||undefined)}/>
        <Button aria-label="刷新财务数据" title="刷新" icon={<ReloadOutlined />} loading={loading} onClick={()=>setReloadKey(k=>k+1)}/>
        {data&&<DocumentDrill key={resolvedMonth} period={resolvedMonth}/>}
        {['FINANCE','ADMIN'].includes(role)&&<ReviewDesk area="FINANCE" month={resolvedMonth} onChange={()=>setReloadKey(k=>k+1)}/>}
        <Dropdown trigger={['click']} menu={{onClick:({key})=>go(key),items:[
          {key:'/finance/budget',label:'费用与预算'},
          {key:'/finance/ap-reconciliation',label:'应付与对账'},
          {key:'/finance/payroll-adjustments',label:'工资调整'},
          {key:'/finance/payroll-payments',label:'工资支付'},
          {key:'/finance/bonus',label:'绩效奖金'},
          ...(canViewSalesPerf?[{key:'/sales-performance',label:'ToB 销售绩效'}]:[])
        ]}}><Button>业务办理 <DownOutlined/></Button></Dropdown>
      </>}/>
      {data&&(data.demoFallback || resolvedMonth!==(month||currentMonth))&&
        <div role="status" className="period-warning">查询 {month||currentMonth}，{data.demoFallback?'演示回退':'实际显示'} {resolvedMonth}。仅供核对历史数据，请勿据此办理本期支付。</div>}
      {failed && <div role="alert" className="mb-3 text-red-700">财务数据加载失败，请刷新重试。{data && "下方保留上次加载结果。"}</div>}
      <div className="report-page-kpis">
        <MetricCard
          label="营业收入"
          value={data ? fmtMoney(data?.revenue) : '—'}
          tone="green"
          hint={`${resolvedMonth} · 发票 ${data?.invoiceCount ?? '—'} 张 · 已回款 ${fmtMoney(data?.collected)}`}
        />
        <MetricCard
          label="营业成本"
          value={data ? fmtMoney(data?.cost) : '—'}
          tone="amber"
          hint={`毛利 ${fmtMoney(data?.grossProfit)} · 毛利率 ${fmtPct(data?.grossMargin)}`}
        />
        <MetricCard
          label="期间费用"
          value={data ? fmtMoney(data?.expenseTotal) : '—'}
          tone="violet"
          hint={`已批准 ${fmtMoney(data?.approvedExpenseTotal)} · 待审 ${data?.pendingExpenseCount ?? 0} 笔 ${fmtMoney(data?.pendingExpenseTotal)}`}
        />
        <MetricCard
          label="净利润"
          value={data ? fmtMoney(data?.netProfit) : '—'}
          tone={netProfit >= 0 ? 'green' : 'red'}
          hint={`净利率 ${fmtPct(data?.netMargin)} · 利润总额 ${fmtMoney(data?.profitBeforeTax)}`}
        />
        <MetricCard
          label="应收 / 回款率"
          value={fmtPct(ar.collectionRate)}
          tone="amber"
          hint={`应收 ${fmtMoney(ar.receivable)} · 逾期 ${fmtMoney(ar.overdue)}`}
        />
        <MetricCard
          label="应付未付"
          value={fmtMoney(data ? ap.unpaid : undefined)}
          tone={ap.overdue > 0 ? 'red' : 'amber'}
          hint={`逾期 ${fmtMoney(ap.overdue)} · 未结 ${ap.unpaidCount} 笔`}
        />
        <MetricCard
          label="预算执行率"
          value={fmtPct(data?.budgetExecution)}
          tone={num(data?.budgetExecution) > 100 ? 'red' : 'violet'}
          hint={`预算 ${fmtMoney(data?.budgetAmount)} · 实际 ${fmtMoney(data?.budgetActual)}（仅已批准）`}
        />
        <MetricCard
          label="工资待发"
          value={fmtMoney(payroll.approvedUnpaid)}
          tone="blue"
          hint={`已发 ${fmtMoney(payroll.paidAmount)} · 在途 ${fmtMoney(payroll.inTransitAmount)} · 待审 ${payroll.pendingAdjustmentCount} 笔`}
        />
      </div>
      <details className="my-2 text-xs text-slate-500"><summary className="cursor-pointer">统计口径与期间说明</summary>
        费用批准后入账，销售绩效按开票与回款统计。应付按单据状态查询，工资支付页独立选择期间。
      </details>

      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <TaskTabs
          items={[
            { key: 'overview', label: '经营总览', children: overviewTab },
            { key: 'centers', label: '成本与利润中心', children: centerTab },
            { key: 'arap', label: '应收与应付', children: arApTab },
            { key: 'budget', label: '预算执行', children: budgetTab },
            { key: 'payroll', label: '工资与支付计划', children: payrollTab },
            { key: 'tob', label: 'ToB 销售绩效摘要', children: tobTab },
          ]}
        />
      </Card>

    </div>
  );
}
