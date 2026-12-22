import { useRef } from 'react';
import TaskTabs from '@/components/enterprise/TaskTabs';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert,
  App,
  Button,
  Card,
  Col,
  Empty,
  Modal,
  Row,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
} from 'antd';
import { QuestionCircleOutlined, ReloadOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { salesPerfApi } from '@/api/financeApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';
import {
  aggregateSalesRows,
  asRows,
  normalizePerfRow,
  num,
  type PerfRow,
} from '@/utils/financeInsights';

const GRADE_COLOR: Record<string, string> = {
  S: 'purple',
  A: 'green',
  B: 'blue',
  C: 'orange',
  D: 'red',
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

function gradeTag(v?: string) {
  if (!v) return '—';
  return <Tag color={GRADE_COLOR[v] || 'default'}>{v}</Tag>;
}

function bonusSourceText(row: PerfRow): string {
  if (row.gradeSource === 'PERSISTED_SNAPSHOT') return '评级来源：已生成月份快照（已批准评级）';
  if (row.gradeSource === 'APPROVED_RATING') return '评级来源：目标期间及之前最新已批准评级';
  return '';
}

function statusTag(row: PerfRow) {
  const label = row.bonusStatusLabel || '—';
  const trial = row.bonusSource === 'TRIAL' || row.bonusFinal === false || row.bonusStatus === 'NOT_GENERATED';
  if (trial) return <Tag color="orange">{label}</Tag>;
  const color = /已发放|已投送|已批准|已生成/.test(label) ? 'green' : /待发|待/.test(label) ? 'purple' : 'blue';
  return <Tag color={color}>{label}</Tag>;
}

function productColumns() {
  return [
    { title: '产品', dataIndex: 'productName', width: 180, ellipsis: true },
    { title: '大区', dataIndex: 'regionName', width: 110, render: (v: any) => v || '全部' },
    { title: '销售额', dataIndex: 'salesAmount', align: 'right' as const, width: 120, render: (v: any) => fmtMoney(v) },
    { title: '目标', dataIndex: 'targetAmount', align: 'right' as const, width: 120, render: (v: any) => fmtMoney(v) },
    { title: '达成率', dataIndex: 'achievementRate', align: 'right' as const, width: 90, render: (v: any) => fmtPct(v) },
    { title: '毛利率', dataIndex: 'grossMargin', align: 'right' as const, width: 90, render: (v: any) => fmtPct(v) },
    { title: '回款率', dataIndex: 'collectionRate', align: 'right' as const, width: 90, render: (v: any) => fmtPct(v) },
    { title: '退货', dataIndex: 'returnAmount', align: 'right' as const, width: 110, render: (v: any) => fmtMoney(v) },
  ];
}

function normalizeProductRows(data: any): any[] {
  const raw = data?.byProduct ?? data?.productRows ?? data?.productPerformance ?? [];
  return asRows(raw).map((r, i) => {
    const salesAmount = Number(r.salesAmount ?? r.sales_amount ?? r.sales ?? r.revenue ?? NaN);
    const costAmount = Number(r.costAmount ?? r.cost_amount ?? r.cost ?? NaN);
    const targetAmount = Number(r.targetAmount ?? r.target_amount ?? r.target ?? NaN);
    const grossProfit = Number(r.grossProfit ?? r.gross_profit ?? NaN);
    const collected = Number(r.collected ?? r.collectedAmount ?? NaN);
    const toNum = (n: number) => (Number.isFinite(n) ? n : undefined);
    const s = toNum(salesAmount);
    const c = toNum(costAmount);
    const t = toNum(targetAmount);
    const g = toNum(grossProfit) ?? (s !== undefined && c !== undefined ? s - c : undefined);
    const col = toNum(collected);
    return {
      key: r.id ?? r.productId ?? r.product_id ?? i,
      productName: String(r.productName ?? r.product_name ?? r.name ?? '—'),
      regionName: r.regionName ?? r.region_name ?? r.region ?? '',
      salesAmount: s,
      targetAmount: t,
      achievementRate: r.achievementRate ?? r.achievement_rate ?? (s !== undefined && t ? (s / t) * 100 : undefined),
      grossMargin: r.grossMargin ?? r.gross_margin ?? (s !== undefined && s !== 0 && g !== undefined ? (g / s) * 100 : undefined),
      collectionRate: r.collectionRate ?? r.collection_rate ?? (col !== undefined && s ? (col / s) * 100 : undefined),
      returnAmount: r.returnAmount ?? r.return_amount ?? r.returns,
    };
  });
}

export default function SalesPerformancePage() {
  const { message } = App.useApp();
  const role = (useAuthStore((s) => s.user?.role) || '').toUpperCase();
  const currentMonth = useMemo(() => dayjs().format('YYYY-MM'), []);

  const [period, setPeriod] = useState<string | undefined>(undefined);
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [regionFilter, setRegionFilter] = useState<string | undefined>(undefined);
  const [repFilter, setRepFilter] = useState<string | undefined>(undefined);
  const [formulaOpen, setFormulaOpen] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  const requestVersion = useRef(0);
  const load = useCallback(() => {
    const version = ++requestVersion.current;
    setLoading(true);
    salesPerfApi
      .overview(period)
      .then((res) => { if (requestVersion.current === version) setData(res.data.data || {}); })
      .catch((err: any) => message.error(err?.response?.data?.message || '销售绩效加载失败'))
      .finally(() => { if (requestVersion.current === version) setLoading(false); });
  }, [period, message]);

  useEffect(() => {
    load();
  }, [load, reloadKey]);

  const resolvedMonth = data?.month || period || currentMonth;
  const resolvedYear = Number(String(resolvedMonth).slice(0, 4)) || dayjs().year();
  const resolvedMonthNo = String(resolvedMonth).slice(5, 7) || dayjs().month() + 1 + '';
  const yearOptions = useMemo(() => {
    const years = new Set<number>([resolvedYear, resolvedYear - 1, resolvedYear + 1, dayjs().year()]);
    return Array.from(years)
      .sort((a, b) => b - a)
      .map((y) => ({ label: `${y} 年`, value: y }));
  }, [resolvedYear]);
  const monthOptions = useMemo(
    () => Array.from({ length: 12 }, (_, i) => ({ label: `${String(i + 1).padStart(2, '0')} 月`, value: String(i + 1).padStart(2, '0') })),
    [],
  );

  const allRows: PerfRow[] = useMemo(
    () => asRows(data?.rows).map((r, i) => normalizePerfRow(r, i)),
    [data],
  );
  const productRows = useMemo(() => normalizeProductRows(data), [data]);

  const regionOptions = useMemo(
    () => Array.from(new Set(allRows.map((r) => r.regionName))).filter(Boolean).map((v) => ({ label: v, value: v })),
    [allRows],
  );
  const repOptions = useMemo(
    () =>
      allRows
        .filter((r) => !regionFilter || r.regionName === regionFilter)
        .map((r) => ({ label: `${r.repName}（${r.regionName}）`, value: r.repName })),
    [allRows, regionFilter],
  );
  const filteredRows = useMemo(
    () =>
      allRows.filter(
        (r) => (!regionFilter || r.regionName === regionFilter) && (!repFilter || r.repName === repFilter),
      ),
    [allRows, regionFilter, repFilter],
  );
  const aggregate = useMemo(() => aggregateSalesRows(filteredRows), [filteredRows]);
  const summary = data?.summary || {};
  const hasRows = allRows.length > 0;

  const kpi = useMemo(() => {
    if (hasRows) return aggregate;
    return {
      salesAmount: num(summary.salesAmount),
      targetAmount: num(summary.targetAmount),
      achievementRate: summary.achievementRate as number | undefined,
      grossProfit: summary.grossProfit as number | undefined,
      grossMargin: summary.grossMargin as number | undefined,
      collected: summary.collected as number | undefined,
      collectionRate: summary.collectionRate as number | undefined,
      returnAmount: summary.returnAmount as number | undefined,
      returnRate: summary.returnRate as number | undefined,
      bonusAmount: num(summary.bonusAmount),
      paidBonus: summary.paidBonus as number | undefined,
      repCount: num(summary.repCount),
      avgScore: undefined as number | undefined,
      finalCount: num(summary.finalBonusCount),
      trialCount: num(summary.trialBonusCount),
    };
  }, [hasRows, aggregate, summary]);

  const scheme = data?.scheme || {};
  const rule = data?.rule || {};
  const baseRate = Number(rule.base_rate);
  const baseRateText = Number.isFinite(baseRate) ? `${(baseRate * 100).toFixed(2)}%` : '—';

  const scopeText =
    role === 'SALES_REP'
      ? '本人'
      : role === 'SALES_MANAGER'
        ? '本大区'
        : role === 'SALES_DIRECTOR'
          ? '全量（销售总监）'
          : role === 'ADMIN' || role === 'MANAGEMENT'
            ? '全量'
            : role || '当前角色';

  const regionRows = useMemo(() => {
    const map = new Map<string, PerfRow[]>();
    for (const r of filteredRows) {
      if (!map.has(r.regionName)) map.set(r.regionName, []);
      map.get(r.regionName)!.push(r);
    }
    return Array.from(map.entries()).map(([region, rows]) => {
      const agg = aggregateSalesRows(rows);
      return { key: region, region, ...agg };
    });
  }, [filteredRows]);

  const clawbacks = asRows(data?.clawbacks);

  /* ------------------------------ 明细表格 ------------------------------ */
  const repColumns = [
    { title: '销售代表', dataIndex: 'repName', width: 96, fixed: 'left' as const },
    { title: '大区', dataIndex: 'regionName', width: 100 },
    {
      title: '客户归属',
      dataIndex: 'customerAttribution',
      width: 150,
      ellipsis: true,
      render: (v: string, r: PerfRow) => {
        if (v) return v;
        return (
          <Tooltip title="按发票客户确定所属销售代表。暂未提供每位代表的客户明细。">
            <span className="text-slate-400">—</span>
          </Tooltip>
        );
      },
    },
    { title: '目标', dataIndex: 'targetAmount', align: 'right' as const, width: 115, render: (v: any) => fmtMoney(v) },
    { title: '销售额', dataIndex: 'salesAmount', align: 'right' as const, width: 115, render: (v: any) => fmtMoney(v) },
    { title:'本期贷项 / 净额对照',width:192,render:(_:any,r:any)=><details>
      <summary>{fmtMoney(r.raw?.creditTotal)} / {fmtMoney(r.raw?.netSalesComparison)}</summary>
      <small>按贷项月对照，不重算评级</small>
      {r.raw?.creditDetails?.map((x:any)=><div key={x.credit_note_no}>{x.invoice_no} · {x.return_no} · {x.credit_note_no} · {fmtMoney(x.amount)}</div>)}
    </details>},
    { title: '达成率', dataIndex: 'achievementRate', align: 'right' as const, width: 86, render: (v: any) => fmtPct(v) },
    { title: '毛利率', dataIndex: 'grossMargin', align: 'right' as const, width: 86, render: (v: any) => fmtPct(v) },
    {
      title: '回款率',
      dataIndex: 'collectionRate',
      align: 'right' as const,
      width: 86,
      render: (v: any) => fmtPct(v),
    },
    {
      title: '回款额',
      dataIndex: 'collected',
      align: 'right' as const,
      width: 115,
      render: (v: any) => fmtMoney(v),
    },
    {
      title: '退货',
      dataIndex: 'returnAmount',
      align: 'right' as const,
      width: 110,
      render: (v: any, r: PerfRow) => {
        if (v === undefined) return <span className="text-slate-400">—</span>;
        return (
          <span>
            {fmtMoney(v)}
            {r.returnRate !== undefined && <span className="ml-1 text-[10px] text-slate-400">({fmtPct(r.returnRate)})</span>}
          </span>
        );
      },
    },
    { title: '评分', dataIndex: 'score', align: 'right' as const, width: 72, render: (v: any) => v ?? '—' },
    {
      title: '评分等级',
      dataIndex: 'scoreGrade',
      width: 84,
      align: 'center' as const,
      render: (v: string) => gradeTag(v),
    },
    {
      title: '奖金评级',
      dataIndex: 'grade',
      width: 90,
      align: 'center' as const,
      render: (v: string, r: PerfRow) => (
        <Tooltip title={bonusSourceText(r) || undefined}>{gradeTag(v)}</Tooltip>
      ),
    },
    {
      title: '应发奖金',
      dataIndex: 'bonusAmount',
      align: 'right' as const,
      width: 110,
      render: (v: any) => fmtMoney(v),
    },
    {
      title: '已发奖金',
      dataIndex: 'paidBonus',
      align: 'right' as const,
      width: 110,
      render: (v: any) => (v === undefined ? '—' : fmtMoney(v)),
    },
    {
      title: '状态',
      dataIndex: 'bonusStatusLabel',
      width: 130,
      render: (_v: any, r: PerfRow) => statusTag(r),
    },
  ];

  const regionColumns = [
    { title: '大区', dataIndex: 'region', width: 120 },
    { title: '销售人数', dataIndex: 'repCount', align: 'right' as const, width: 86 },
    { title: '目标', dataIndex: 'targetAmount', align: 'right' as const, width: 120, render: (v: any) => fmtMoney(v) },
    { title: '销售额', dataIndex: 'salesAmount', align: 'right' as const, width: 120, render: (v: any) => fmtMoney(v) },
    { title: '达成率', dataIndex: 'achievementRate', align: 'right' as const, width: 90, render: (v: any) => fmtPct(v) },
    { title: '毛利率', dataIndex: 'grossMargin', align: 'right' as const, width: 90, render: (v: any) => fmtPct(v) },
    { title: '回款率', dataIndex: 'collectionRate', align: 'right' as const, width: 90, render: (v: any) => fmtPct(v) },
    { title: '退货', dataIndex: 'returnAmount', align: 'right' as const, width: 110, render: (v: any) => fmtMoney(v) },
    { title: '应发奖金', dataIndex: 'bonusAmount', align: 'right' as const, width: 110, render: (v: any) => fmtMoney(v) },
  ];

  const repTab = (
    <div>
      <Table
        size="small"
        rowKey="key"
        loading={loading}
        dataSource={filteredRows}
        pagination={{ pageSize: 10, showSizeChanger: false }}
        scroll={{ x: 1680 }}
        locale={{ emptyText: '当前筛选条件下暂无销售绩效数据' }}
        columns={repColumns}
      />
      <div className="mt-2 text-[11px] text-slate-400">
        说明：评分为绩效评分（S≥95 / A≥85 / B≥75 / C≥60 / D&lt;60），奖金评级取目标期间及之前最新已批准评级或月度快照；
        奖金为已生成快照或试算值，审批后进入财务工资调整单与工资支付批次。
        {data?.bonusNote ? ` ${data.bonusNote}` : ''}
      </div>
    </div>
  );

  const regionTab = (
    <Table
      size="small"
      rowKey="key"
      loading={loading}
      dataSource={regionRows}
      pagination={false}
      scroll={{ x: 1100 }}
      locale={{ emptyText: '暂无大区汇总数据' }}
      columns={regionColumns}
    />
  );

  const productTab = (
    <div>
      {productRows.length ? (
        <Table
          size="small"
          rowKey="key"
          dataSource={productRows}
          pagination={false}
          scroll={{ x: 1000 }}
          columns={productColumns()}
        />
      ) : (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description="当前仅有销售代表的绩效明细。有财务权限时，可在财务总览查看产品毛利排名。"
        />
      )}
    </div>
  );

  const clawbackTab = (
    <div>
      <Table
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={clawbacks}
        pagination={false}
        locale={{ emptyText: '暂无跨期追回' }}
        columns={[
          { title: '销售代表 ID', dataIndex: 'rep_id', width: 110, render: (v: any) => v ?? '—' },
          { title: '原始月份', dataIndex: 'origin_period', width: 120, render: (v: any) => (v ? String(v).slice(0, 7) : '—') },
          { title: '追回金额', dataIndex: 'clawback_amount', width: 120, align: 'right' as const, render: (v: any) => fmtMoney(v) },
          { title: '原因', dataIndex: 'reason', ellipsis: true, render: (v: any) => v || '—' },
          { title: '状态', dataIndex: 'status', width: 100, render: (v: string) => (v ? <Tag color="orange">{v}</Tag> : '—') },
        ]}
      />
      <div className="mt-2 text-[11px] text-slate-400">
        追回金额在应发奖金中抵扣（净额 = max(0, 应发奖金 - 可抵扣追回)）；审批后随工资调整单进入工资支付。
      </div>
    </div>
  );

  const formulaModal = (
    <Modal
      open={formulaOpen}
      onCancel={() => setFormulaOpen(false)}
      width={760}
      title="绩效评分与奖金公式说明"
      footer={<Button type="primary" onClick={() => setFormulaOpen(false)}>我知道了</Button>}
    >
      <div className="space-y-4 text-sm leading-7 text-slate-600">
        <section>
          <div className="mb-1 font-semibold text-slate-800">1. 月度绩效评分与绩效等级</div>
          <p>
            评分 = 销售额达成率得分 × 销售权重（{scheme.sales_weight ?? '—'}%） + 回款率得分 × 回款权重（
            {scheme.collection_weight ?? '—'}%） + 毛利得分 × 毛利权重（{scheme.profit_weight ?? '—'}%） + 合规分（
            {scheme.compliance_weight ?? '—'}）。
          </p>
          <p>
            销售额达成率得分 = min(达成率, 120)；回款率得分 = min(回款率, 120)；毛利得分 = min(毛利率 ÷ 40% × 100,
            120)（毛利率按 40% 为满分口径）；合规分 = 合规权重。
          </p>
          <p>绩效等级：S ≥ 95，A ≥ 85，B ≥ 75，C ≥ 60，D &lt; 60（由评分派生，与奖金评级分开列示）。</p>
        </section>
        <section>
          <div className="mb-1 font-semibold text-slate-800">2. 评级系数</div>
          <Table
            size="small"
            rowKey="grade"
            pagination={false}
            dataSource={[
              { grade: 'S', factor: '1.20' },
              { grade: 'A', factor: '1.10' },
              { grade: 'B', factor: '1.00' },
              { grade: 'C', factor: '0.80' },
              { grade: 'D', factor: '0.50' },
            ]}
            columns={[
              { title: '评级', dataIndex: 'grade', width: 100, render: (v: string) => gradeTag(v) },
              { title: '评级系数', dataIndex: 'factor' },
            ]}
          />
        </section>
        <section>
          <div className="mb-1 font-semibold text-slate-800">3. 月度奖金（与绩效奖金页同口径）</div>
          <p>
            回款系数 = min(回款率 ÷ 回款率门槛（{rule.collection_threshold ?? '—'}%）, 1.2)；回款率低于门槛或销售额 ≤ 0
            时回款系数为 0。
          </p>
          <p>
            应发奖金 = 销售额 × 基础费率（{baseRateText}）× 回款系数 × 评级系数；毛利率低于毛利门槛（
            {rule.gross_margin_floor ?? '—'}%）或回款系数为 0 时奖金为 0。
          </p>
          <p>跨期追回抵扣：净额 = max(0, 应发奖金 - 可抵扣追回)，追回台账见“跨期追回台账”。</p>
        </section>
        <section>
          <div className="mb-1 font-semibold text-slate-800">4. 年度奖金</div>
          <p>年度奖金 =（年度销售额 × 0.2% + 年度毛利 × 1.0%）× 年度评级系数 × 在职月数 ÷ 12。</p>
        </section>
        <section>
          <div className="mb-1 font-semibold text-slate-800">5. 数据状态与审批发放</div>
          <p>
            已生成月份：读取 perf.monthly_bonus 月度奖金快照（最终值）；未生成月份：按上述规则试算（试算值，非最终）。
            评级取目标期间及之前最新已批准评级。
          </p>
          <p>
            奖金审批后推送工资调整单（财务主管 → 管理层两级审批），进入每月工资支付批次；每月 4 日完成当月调整审核，每月 5
            日发放（以财务发放通知为准）。
          </p>
        </section>
      </div>
    </Modal>
  );

  return (
    <div>
      <PageHeader
        title="ToB 销售绩效"
        subtitle="选择期间、大区和代表，按开票与回款口径核对绩效。"
        extra={
          <Space wrap>
            <Tag color="blue">数据期间 {resolvedMonth}</Tag>
            <Tag color="purple">数据范围：{scopeText}</Tag>
          </Space>
        }
      />

      <Card className="!mb-3 !rounded-2xl !border-slate-200" styles={{ body: { padding: 12 } }}>
        <Space wrap size={[10, 8]}>
          <span className="text-xs text-slate-500">统计期间</span>
          <Select
            style={{ width: 112 }}
            value={resolvedYear}
            options={yearOptions}
            onChange={(y) => setPeriod(`${y}-${resolvedMonthNo}`)}
          />
          <Select
            style={{ width: 100 }}
            value={resolvedMonthNo}
            options={monthOptions}
            onChange={(m) => setPeriod(`${resolvedYear}-${m}`)}
          />
          <Button
            size="small"
            disabled={period === undefined && !regionFilter && !repFilter}
            onClick={() => {
              setPeriod(undefined);
              setRegionFilter(undefined);
              setRepFilter(undefined);
            }}
          >
            重置到当前月
          </Button>
          <span className="ml-2 text-xs text-slate-500">区域 / 人员</span>
          <Select
            allowClear
            showSearch
            placeholder="全部大区"
            style={{ width: 140 }}
            value={regionFilter}
            options={regionOptions}
            onChange={(v) => {
              setRegionFilter(v);
              setRepFilter(undefined);
            }}
          />
          <Select
            allowClear
            showSearch
            optionFilterProp="label"
            placeholder="全部销售代表"
            style={{ width: 190 }}
            value={repFilter}
            options={repOptions}
            onChange={(v) => setRepFilter(v)}
          />
          <Button icon={<ReloadOutlined />} size="small" loading={loading} onClick={() => setReloadKey((k) => k + 1)}>
            刷新
          </Button>
        </Space>
        <div className="mt-2 text-sm text-slate-600" role="status">{regionFilter || "全部大区"} · {repFilter || "全部代表"} · 匹配 {filteredRows.length} / {allRows.length} 条</div>
        {data?.demoFallback && (
          <div className="mt-2 text-xs text-orange-500">当前月无数据，后端回退展示 {data.month} 的绩效数据。</div>
        )}
      </Card>

      <div className="report-page-kpis">
        <MetricCard
          label="销售额"
          value={fmtMoney(kpi.salesAmount)}
          tone="green"
          hint={`${kpi.repCount ?? 0} 名销售代表${regionFilter || repFilter ? '（筛选后）' : ''}`}
        />
        <MetricCard label="目标" value={fmtMoney(kpi.targetAmount)} hint={`达成率 ${fmtPct(kpi.achievementRate)}`} />
        <MetricCard
          label="达成率"
          value={fmtPct(kpi.achievementRate)}
          tone={num(kpi.achievementRate) >= 100 ? 'green' : 'amber'}
          hint="销售额 ÷ 目标"
        />
        <MetricCard
          label="毛利率"
          value={fmtPct(kpi.grossMargin)}
          tone="amber"
          hint={`毛利 ${fmtMoney(kpi.grossProfit)}`}
        />
        <MetricCard
          label="回款率"
          value={fmtPct(kpi.collectionRate)}
          tone="blue"
          hint={`已回款 ${fmtMoney(kpi.collected)}`}
        />
        <MetricCard
          label="退货"
          value={kpi.returnAmount !== undefined ? fmtMoney(kpi.returnAmount) : '—'}
          tone={kpi.returnAmount ? 'red' : 'green'}
          hint={kpi.returnRate !== undefined ? `退货率 ${fmtPct(kpi.returnRate)}` : '后端未返回退货字段'}
        />
        <MetricCard
          label="应发奖金"
          value={fmtMoney(kpi.bonusAmount)}
          tone="violet"
          hint={`平均评分 ${kpi.avgScore ?? '—'}`}
        />
        <MetricCard
          label="已发奖金"
          value={kpi.paidBonus !== undefined ? fmtMoney(kpi.paidBonus) : '—'}
          tone="green"
          hint={
            kpi.trialCount > 0
              ? `试算/未生成 ${kpi.trialCount} 人 · 已生成 ${kpi.finalCount} 人`
              : `已生成快照 ${kpi.finalCount} 人 · 审批后推送工资`
          }
        />
      </div>

      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <div className="mb-3 flex flex-wrap items-start justify-between gap-3">
          <div className="grid flex-1 gap-2 text-xs text-slate-600 md:grid-cols-2">
            <div>
              <span className="mr-2 font-semibold text-slate-700">绩效评分权重</span>
              {data?.scheme?.name && <Tag color="blue">{data.scheme.name}</Tag>}
              <div className="mt-1 leading-6">
                销售 {scheme.sales_weight ?? '—'}% · 回款 {scheme.collection_weight ?? '—'}% · 毛利{' '}
                {scheme.profit_weight ?? '—'}% · 合规 {scheme.compliance_weight ?? '—'}%
              </div>
            </div>
            <div>
              <span className="mr-2 font-semibold text-slate-700">奖金规则</span>
              {data?.rule?.name && <Tag color="purple">{data.rule.name}</Tag>}
              <div className="mt-1 leading-6">
                回款率门槛 {rule.collection_threshold ?? '—'}% · 毛利率门槛 {rule.gross_margin_floor ?? '—'}% · 基础费率{' '}
                {baseRateText} · 评级系数 S 1.20 / A 1.10 / B 1.00 / C 0.80 / D 0.50
              </div>
            </div>
          </div>
          <Button icon={<QuestionCircleOutlined />} onClick={() => setFormulaOpen(true)}>
            公式说明
          </Button>
        </div>

        {hasRows && kpi.trialCount > 0 && (
          <Alert
            type="warning"
            showIcon
            className="!mb-3"
            message={`当前存在试算数据：${kpi.trialCount} 名销售代表本月奖金尚未生成月度快照（试算值，非最终）；${kpi.finalCount} 人已读取已生成快照。`}
          />
        )}
        {hasRows && kpi.trialCount === 0 && data && (
          <Alert
            type="success"
            showIcon
            className="!mb-3"
            message={`本月已生成月度奖金快照（最终值 ${kpi.finalCount} 人）；评级取目标期间及之前最新已批准评级。`}
          />
        )}

        <TaskTabs
          items={[
            { key: 'reps', label: '销售员明细', children: repTab },
            { key: 'regions', label: '大区汇总', children: regionTab },
            { key: 'products', label: '产品明细', children: productTab },
            { key: 'clawbacks', label: `跨期追回台账${clawbacks.length ? `（${clawbacks.length}）` : ''}`, children: clawbackTab },
          ]}
        />
      </Card>

      {formulaModal}
    </div>
  );
}
