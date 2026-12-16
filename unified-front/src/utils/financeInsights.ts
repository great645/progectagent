/**
 * 财务总览 / ToB 销售绩效前端适配与派生口径。
 *
 * 后端 FinanceService.overview 正在增强 byResponsibilityCenter / arSummary / apSummary /
 * payrollSummary / tobPerformance 等字段；本文件对新字段做兼容归一化，并在字段缺失时
 * 用现有字段（应收、账龄、应付列表、payroll overview、/sales-perf/overview 等）做降级派生，
 * 保证任一字段未落地时页面不报错、不编造数据（缺失即显示“—”或空态）。
 */

export type AnyRecord = Record<string, any>;

export function hasValue(v: unknown): boolean {
  return v !== null && v !== undefined && v !== '';
}

export function num(v: unknown): number {
  if (!hasValue(v)) return 0;
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
}

export function round2(v: number): number {
  return Math.round(v * 100) / 100;
}

export function pctPart(a: number, b: number): number | undefined {
  if (!Number.isFinite(a) || !Number.isFinite(b) || b === 0) return undefined;
  return round2((a / b) * 100);
}

/** 取对象中第一个“有值”的字段（不把 0 当空值）。 */
export function pick(obj: AnyRecord | null | undefined, keys: string[]): any {
  if (!obj || typeof obj !== 'object') return undefined;
  for (const k of keys) {
    if (hasValue(obj[k])) return obj[k];
  }
  return undefined;
}

export function pickNum(obj: AnyRecord | null | undefined, keys: string[]): number | undefined {
  const v = pick(obj, keys);
  if (!hasValue(v)) return undefined;
  const n = Number(v);
  return Number.isFinite(n) ? n : undefined;
}

/** 数组或包含 rows/items/list/records/data/details 的对象都尽量转成行数组。 */
export function asRows(v: any): AnyRecord[] {
  if (Array.isArray(v)) return v.filter((x) => x && typeof x === 'object') as AnyRecord[];
  if (!v || typeof v !== 'object') return [];
  for (const k of ['rows', 'items', 'list', 'records', 'details', 'data', 'centers']) {
    if (Array.isArray(v[k])) return asRows(v[k]);
  }
  return [];
}

export function sumBy<T>(rows: T[], getter: (row: T) => number | undefined): number {
  return rows.reduce((acc, row) => acc + (getter(row) ?? 0), 0);
}

/* ------------------------------------------------------------------ */
/* 责任中心（成本/利润中心）                                            */
/* ------------------------------------------------------------------ */

export interface ResponsibilityCenterRow {
  key: string | number;
  code: string;
  name: string;
  type: string;
  manager: string;
  revenue?: number;
  cost?: number;
  grossProfit?: number;
  grossMargin?: number;
  expense?: number;
  receivable?: number;
  payable?: number;
  budgetAmount?: number;
  budgetActual?: number;
  executionRate?: number;
  [k: string]: any;
}

export function buildResponsibilityCenters(data: AnyRecord | null | undefined): ResponsibilityCenterRow[] {
  const raw =
    data?.byResponsibilityCenter ??
    data?.responsibilityCenters ??
    data?.responsibilityCenterRows ??
    data?.costProfitCenters;
  const rows = asRows(raw);
  return rows.map((r, i) => {
    const revenue = pickNum(r, ['revenue', 'income', 'revenueAmount', 'salesAmount', 'sales']);
    const cost = pickNum(r, ['cost', 'costAmount', 'cogs']);
    let grossProfit = pickNum(r, ['grossProfit', 'gross_profit', 'profit', 'grossProfitAmount']);
    if (grossProfit === undefined && revenue !== undefined && cost !== undefined) {
      grossProfit = round2(revenue - cost);
    }
    let grossMargin = pickNum(r, ['grossMargin', 'gross_margin', 'grossProfitRate']);
    if (grossMargin === undefined && revenue !== undefined && revenue !== 0 && grossProfit !== undefined) {
      grossMargin = pctPart(grossProfit, revenue);
    }
    return {
      key: pick(r, ['id', 'code', 'centerCode', 'departmentCode']) ?? i,
      code: String(
        pick(r, ['code', 'centerCode', 'center_code', 'departmentCode', 'department_code', 'deptCode']) ?? '—',
      ),
      name: String(
        pick(r, [
          'name',
          'centerName',
          'center_name',
          'departmentName',
          'department_name',
          'responsibilityCenterName',
        ]) ?? '—',
      ),
      type: String(
        pick(r, ['type', 'centerType', 'center_type', 'responsibilityType', 'kind', 'centerLevel']) ?? '—',
      ),
      manager: String(
        pick(r, ['manager', 'managerName', 'manager_name', 'owner', 'leader', 'responsibleName']) ?? '—',
      ),
      revenue,
      cost,
      grossProfit,
      grossMargin,
      expense: pickNum(r, ['expense', 'expenseTotal', 'expenseAmount', 'expense_total']),
      receivable: pickNum(r, ['receivable', 'receivableAmount', 'ar', 'arAmount', 'arBalance']),
      payable: pickNum(r, ['payable', 'payableAmount', 'ap', 'apAmount', 'apBalance']),
      budgetAmount: pickNum(r, ['budgetAmount', 'budget', 'budget_amount']),
      budgetActual: pickNum(r, ['budgetActual', 'actualBudget', 'actualAmount', 'actual', 'budget_actual']),
      executionRate: pickNum(r, [
        'executionRate',
        'actualBudgetExecution',
        'budgetExecutionRate',
        'execution_rate',
        'budgetExecution',
      ]),
      departmentCode: pick(r, ['departmentCode', 'department_code']),
      departmentName: pick(r, ['departmentName', 'department_name', 'department']),
      status: pick(r, ['status']),
      invoiceCount: pickNum(r, ['invoiceCount', 'invoice_count']),
      creditNote: pickNum(r, ['creditNote', 'credit_note']),
    };
  });
}

/* ------------------------------------------------------------------ */
/* 应收 / 应付 汇总                                                     */
/* ------------------------------------------------------------------ */

export interface ArSummary {
  receivable?: number;
  overdue?: number;
  collected?: number;
  collectionRate?: number;
  invoiceCount?: number;
  aging: AnyRecord[];
  fromBackend: boolean;
}

export function buildArSummary(data: AnyRecord | null | undefined): ArSummary {
  const raw = data?.arSummary ?? data?.receivablesSummary ?? data?.ar ?? {};
  const backendAging = asRows(raw?.aging ?? raw?.agingBuckets ?? raw?.buckets);
  const aging = backendAging.length ? backendAging : asRows(data?.aging);
  const agingTotal = sumBy(aging, (r) => num(pick(r, ['amount', 'openAmount', 'balance'])));
  const fromBackend = !!(
    data?.arSummary ||
    data?.receivablesSummary ||
    (data?.ar && typeof data.ar === 'object')
  );
  return {
    receivable:
      pickNum(raw, [
        'receivable',
        'totalReceivable',
        'total_receivable',
        'arBalance',
        'openAmount',
        'balance',
        'total',
      ]) ??
      pickNum(data, ['receivable']) ??
      (aging.length ? agingTotal : undefined),
    overdue: pickNum(raw, ['overdue', 'overdueAmount', 'overdue_amount', 'overdueReceivable']) ?? pickNum(data, ['overdue']),
    collected:
      pickNum(raw, [
        'collected',
        'collectedAmount',
        'monthCollected',
        'received',
        'paidAmount',
        'collectionAmount',
      ]) ??
      pickNum(data, ['collected']),
    collectionRate: pickNum(raw, ['collectionRate', 'collection_rate']) ?? pickNum(data, ['collectionRate']),
    invoiceCount:
      pickNum(raw, ['invoiceCount', 'invoice_count', 'count']) ?? pickNum(data, ['invoiceCount']),
    aging,
    fromBackend,
  };
}

export function normalizeAgingRow(r: AnyRecord): { bucket: string; cnt?: number; amount?: number } {
  return {
    bucket: String(pick(r, ['bucket', 'label', 'range', 'name']) ?? '—'),
    cnt: pickNum(r, ['cnt', 'count', 'invoiceCount', 'invoice_count']),
    amount: pickNum(r, ['amount', 'openAmount', 'open_amount', 'balance']),
  };
}

export interface ApSummary {
  totalAmount: number;
  unpaid: number;
  paid: number;
  overdue: number;
  count: number;
  unpaidCount: number;
  overdueCount: number;
  rows: AnyRecord[];
  fromBackend: boolean;
}

export function buildApSummary(
  data: AnyRecord | null | undefined,
  fullPayables?: AnyRecord[] | null,
  todayStr?: string,
): ApSummary {
  const raw = data?.apSummary ?? data?.payablesSummary ?? {};
  const rawRows = asRows(raw?.rows ?? raw?.items ?? raw?.list);
  const fullRows = asRows(fullPayables);
  const fallbackRows = fullRows.length ? fullRows : asRows(data?.apPayables);
  const sourceRows = rawRows.length ? rawRows : fallbackRows;
  const today = todayStr || new Date().toISOString().slice(0, 10);

  const rows = sourceRows.map((r) => {
    const amount = num(pick(r, ['amount', 'totalAmount', 'payableAmount']));
    const status = String(pick(r, ['status']) ?? '').toUpperCase();
    const paidRaw = num(pick(r, ['paid_amount', 'paidAmount', 'paid']));
    const paid = status === 'PAID' ? amount : Math.min(paidRaw, amount);
    const unpaid = Math.max(amount - paid, 0);
    const dueDate = String(pick(r, ['due_date', 'dueDate', 'due_at']) ?? '').slice(0, 10);
    const isOverdue = unpaid > 0 && !!dueDate && dueDate < today;
    return {
      ...r,
      amount,
      paid_amount: paid,
      open_amount: unpaid,
      due_date: dueDate || r.due_date,
      status,
      isOverdue,
    };
  });

  const derived = {
    totalAmount: sumBy(rows, (r) => r.amount),
    paid: sumBy(rows, (r) => r.paid_amount),
    unpaid: sumBy(rows, (r) => r.open_amount),
    overdue: sumBy(rows, (r) => (r.isOverdue ? r.open_amount : 0)),
    count: rows.length,
    unpaidCount: rows.filter((r) => r.open_amount > 0).length,
    overdueCount: rows.filter((r) => r.isOverdue).length,
  };

  const fromBackend = !!(data?.apSummary || data?.payablesSummary);
  return {
    totalAmount:
      pickNum(raw, ['totalAmount', 'total', 'payableTotal', 'payable_amount_total', 'amount']) ??
      derived.totalAmount,
    unpaid:
      pickNum(raw, [
        'unpaid',
        'unpaidAmount',
        'unpaid_amount',
        'openAmount',
        'open_amount',
        'payableUnpaid',
        'openPayable',
      ]) ?? derived.unpaid,
    paid:
      pickNum(raw, ['paid', 'paidAmount', 'paid_amount', 'settledAmount', 'settled']) ?? derived.paid,
    overdue:
      pickNum(raw, ['overdue', 'overdueAmount', 'overdue_amount', 'overduePayable']) ?? derived.overdue,
    count: pickNum(raw, ['count', 'totalCount', 'payableCount', 'total_count']) ?? derived.count,
    unpaidCount:
      pickNum(raw, ['unpaidCount', 'openCount', 'unpaid_count', 'open_count']) ?? derived.unpaidCount,
    overdueCount:
      pickNum(raw, ['overdueCount', 'overdue_count', 'overdueInvoiceCount']) ?? derived.overdueCount,
    rows,
    fromBackend,
  };
}

/* ------------------------------------------------------------------ */
/* 工资与支付计划                                                       */
/* ------------------------------------------------------------------ */

export interface PayrollSummaryView {
  pendingAdjustmentCount: number;
  pendingAdjustmentAmount: number;
  pendingFinanceCount: number;
  pendingManagementCount: number;
  approvedCount: number;
  approvedUnpaid: number;
  approvedUnpaidCount: number;
  paidAmount: number;
  inTransitAmount: number;
  batchCount: number;
  adjustments: AnyRecord[];
  batches: AnyRecord[];
  plans: AnyRecord[];
  fromBackend: boolean;
}

export const PENDING_ADJUSTMENT_STATUSES = ['DRAFT', 'PENDING', 'PENDING_FINANCE', 'PENDING_MANAGEMENT'];

export function buildPayrollSummary(
  data: AnyRecord | null | undefined,
  payrollOverview?: AnyRecord | null,
): PayrollSummaryView {
  const raw = data?.payrollSummary ?? data?.salarySummary ?? {};
  const overviewAdjustments = asRows(payrollOverview?.adjustments);
  const adjustments = overviewAdjustments.length ? overviewAdjustments : asRows(data?.payrollAdjustments);
  const batches = asRows(payrollOverview?.batches);
  const plans = asRows(data?.paymentPlans);
  const pSummary = payrollOverview?.summary ?? {};
  const candidates = asRows(payrollOverview?.candidates);
  const pbs = raw?.paymentBatchSummary ?? {};
  const summaryBatches = asRows(raw?.paymentBatches).map((b) => ({
    ...b,
    batch_no: b.batch_no ?? b.batchNo,
    period_month: b.period_month ?? b.periodMonth ?? raw?.month,
    total_amount: b.total_amount ?? b.totalAmount,
    line_count: b.line_count ?? b.lineCount,
    status: b.status,
  }));

  const pendingRows = adjustments.filter((r) =>
    PENDING_ADJUSTMENT_STATUSES.includes(String(r.status || '').toUpperCase()),
  );
  const derivedPendingFinance = pendingRows.filter((r) =>
    ['DRAFT', 'PENDING', 'PENDING_FINANCE'].includes(String(r.status || '').toUpperCase()),
  ).length;
  const derivedPendingManagement = pendingRows.filter(
    (r) => String(r.status || '').toUpperCase() === 'PENDING_MANAGEMENT',
  ).length;
  const derivedPendingCount = pendingRows.length;
  const derivedPendingAmount = sumBy(pendingRows, (r) =>
    Math.abs(num(pick(r, ['signed_amount', 'signedAmount', 'amount']))),
  );
  const batchStatus = (b: AnyRecord) => String(pick(b, ['status']) ?? '').toUpperCase();
  const derivedPaid = sumBy(
    batches.filter((b) => ['PAID', 'COMPLETED'].includes(batchStatus(b))),
    (b) => num(pick(b, ['total_amount', 'totalAmount', 'amount'])),
  );
  const derivedInTransit = sumBy(
    batches.filter((b) => ['DRAFT', 'PENDING_FINANCE', 'APPROVED', 'DISPATCHED', 'SUBMITTED'].includes(batchStatus(b))),
    (b) => num(pick(b, ['total_amount', 'totalAmount', 'amount'])),
  );

  const fromBackend = !!data?.payrollSummary;
  return {
    pendingAdjustmentCount:
      pickNum(raw, [
        'pendingAdjustmentCount',
        'pendingApprovalCount',
        'pendingAdjustment',
        'adjustmentPending',
        'pendingCount',
        'pendingAuditCount',
      ]) ??
      pickNum(pSummary, ['adjustmentPending']) ??
      derivedPendingCount,
    pendingAdjustmentAmount:
      pickNum(raw, [
        'pendingAdjustmentAmount',
        'pendingAmount',
        'pendingAdjustmentTotal',
        'pendingAuditAmount',
      ]) ?? derivedPendingAmount,
    pendingFinanceCount:
      pickNum(raw, ['pendingFinanceCount', 'pending_finance_count']) ?? derivedPendingFinance,
    pendingManagementCount:
      pickNum(raw, ['pendingManagementCount', 'pending_management_count']) ?? derivedPendingManagement,
    approvedCount: pickNum(raw, ['approvedCount', 'approved_count']) ?? 0,
    approvedUnpaid:
      pickNum(raw, ['approvedUnpaid', 'approvedUnpaidAmount', 'approvedUnpaidTotal', 'toPay', 'pendingPayAmount']) ??
      pickNum(pSummary, ['approvedUnpaid']) ??
      sumBy(candidates, (c) => num(c.amount)),
    approvedUnpaidCount:
      pickNum(raw, ['approvedUnpaidCount', 'candidateCount', 'payeeCount', 'approvedCount']) ??
      pickNum(pSummary, ['candidateCount']) ??
      candidates.length,
    paidAmount:
      pickNum(raw, ['paidAmount', 'paid', 'paidTotal', 'dispatchedPaidAmount', 'issuedAmount']) ??
      pickNum(pbs, ['paidAmount', 'paid_amount']) ??
      derivedPaid,
    inTransitAmount:
      pickNum(raw, ['inTransitAmount', 'pendingBatchAmount', 'inTransitTotal']) ??
      pickNum(pbs, ['inTransitAmount', 'in_transit_amount']) ??
      pickNum(pSummary, ['inTransitAmount']) ??
      derivedInTransit,
    batchCount:
      pickNum(raw, ['batchCount', 'batchesCount', 'paymentBatchCount']) ??
      pickNum(pbs, ['count', 'batchCount']) ??
      (batches.length || summaryBatches.length),
    adjustments,
    batches: batches.length ? batches : summaryBatches,
    plans,
    fromBackend,
  };
}

/* ------------------------------------------------------------------ */
/* ToB 销售绩效（财务摘要 + 销售绩效页行归一化）                          */
/* ------------------------------------------------------------------ */

export interface PerfRow {
  key: string | number;
  repId?: string | number;
  repName: string;
  regionName: string;
  targetAmount?: number;
  salesAmount?: number;
  costAmount?: number;
  grossProfit?: number;
  achievementRate?: number;
  grossMargin?: number;
  collected?: number;
  collectionRate?: number;
  invoiceCount?: number;
  returnAmount?: number;
  returnRate?: number;
  score?: number;
  grade?: string;
  scoreGrade?: string;
  gradeSource?: string;
  bonusGrade?: string;
  bonusAmount?: number;
  netAmount?: number;
  paidBonus?: number;
  bonusStatus?: string;
  bonusSource?: string;
  bonusFinal?: boolean;
  bonusStatusLabel?: string;
  customerAttribution?: string;
  clawbackAmount?: number;
  raw: AnyRecord;
}

function textOfCustomers(v: any): string | undefined {
  if (!hasValue(v)) return undefined;
  if (Array.isArray(v)) {
    const names = v
      .map((x) => (x && typeof x === 'object' ? x.name ?? x.customerName ?? x.label : x))
      .filter((x) => hasValue(x))
      .map(String);
    return names.length ? names.join('、') : undefined;
  }
  if (typeof v === 'object') return v.name ?? v.customerName ?? undefined;
  return String(v);
}

export function normalizePerfRow(r: AnyRecord, i = 0): PerfRow {
  const salesAmount = pickNum(r, ['salesAmount', 'sales_amount', 'sales', 'revenue']);
  const costAmount = pickNum(r, ['costAmount', 'cost_amount', 'cost']);
  let grossProfit = pickNum(r, ['grossProfit', 'gross_profit']);
  let grossMargin = pickNum(r, ['grossMargin', 'gross_margin']);
  if (grossProfit === undefined && salesAmount !== undefined && costAmount !== undefined) {
    grossProfit = round2(salesAmount - costAmount);
  }
  if (grossMargin === undefined && salesAmount !== undefined && salesAmount !== 0 && grossProfit !== undefined) {
    grossMargin = pctPart(grossProfit, salesAmount);
  }
  const collected = pickNum(r, ['collected', 'collectedAmount', 'paidAmount', 'paid_amount']);
  let collectionRate = pickNum(r, ['collectionRate', 'collection_rate']);
  if (collectionRate === undefined && collected !== undefined && salesAmount) {
    collectionRate = pctPart(collected, salesAmount);
  }
  const targetAmount = pickNum(r, ['targetAmount', 'target_amount', 'target']);
  let achievementRate = pickNum(r, ['achievementRate', 'achievement_rate']);
  if (achievementRate === undefined && targetAmount && salesAmount !== undefined) {
    achievementRate = pctPart(salesAmount, targetAmount);
  }
  const bonusStatus = pick(r, ['bonusStatus', 'bonus_status']);
  const bonusSource = pick(r, ['bonusSource', 'bonus_source']);
  const bonusFinal = r.bonusFinal ?? r.bonus_final;
  const bonusAmount = pickNum(r, ['bonusAmount', 'bonus_amount', 'bonus']);
  const paidBonus =
    pickNum(r, ['paidBonus', 'paidBonusAmount', 'bonusPaid', 'paid_bonus', 'paidAmount']) ??
    (String(bonusStatus || '').toUpperCase() === 'PAID' ? bonusAmount : undefined);
  const returnAmount = pickNum(r, [
    'returnAmount',
    'return_amount',
    'returns',
    'salesReturnAmount',
    'returnGoodsAmount',
  ]);
  let returnRate = pickNum(r, ['returnRate', 'return_rate']);
  if (returnRate === undefined && returnAmount !== undefined && salesAmount) {
    returnRate = pctPart(returnAmount, salesAmount);
  }

  const customerCount = pickNum(r, ['customerCount', 'customer_count']);
  const customerRaw = pick(
    r,
    ['customerNames', 'customerNamesText', 'customers', 'customerAttribution', 'customer_attribution', 'customerName'],
  );
  let customerAttribution = textOfCustomers(customerRaw);
  if (!customerAttribution && customerCount !== undefined) customerAttribution = `${customerCount} 家客户`;

  const bonusStatusText = String(bonusStatus || '').toUpperCase();
  const bonusSourceText = String(bonusSource || '').toUpperCase();
  const isTrial =
    bonusSourceText === 'TRIAL' || bonusFinal === false || bonusStatusText === 'NOT_GENERATED';
  let bonusStatusLabel: string;
  if (isTrial) bonusStatusLabel = '试算 · 未生成';
  else {
    const map: Record<string, string> = {
      CALCULATED: '已生成快照',
      PENDING_PAYROLL: '已推工资待发',
      PAID: '已发放',
      DISPATCHED: '已投送发放',
      APPROVED: '已批准',
    };
    bonusStatusLabel = map[bonusStatusText] || bonusStatusText || (bonusFinal ? '已生成快照' : '—');
  }

  const repId = pick(r, ['repId', 'rep_id', 'userId', 'id']);
  return {
    key: repId ?? i,
    repId,
    repName: String(pick(r, ['repName', 'rep_name', 'name', 'salesRepName', 'displayName']) ?? '—'),
    regionName: String(pick(r, ['regionName', 'region_name', 'region']) ?? '未分配大区'),
    targetAmount,
    salesAmount,
    costAmount,
    grossProfit,
    achievementRate,
    grossMargin,
    collected,
    collectionRate,
    invoiceCount: pickNum(r, ['invoiceCount', 'invoice_count']),
    returnAmount,
    returnRate,
    score: pickNum(r, ['score', 'totalScore']),
    grade: pick(r, ['grade', 'bonusGrade']) ? String(pick(r, ['grade', 'bonusGrade'])) : undefined,
    scoreGrade: pick(r, ['scoreGrade', 'score_grade']) ? String(pick(r, ['scoreGrade', 'score_grade'])) : undefined,
    gradeSource: pick(r, ['gradeSource', 'grade_source']),
    bonusGrade: pick(r, ['bonusGrade', 'bonus_grade']) ? String(pick(r, ['bonusGrade', 'bonus_grade'])) : undefined,
    bonusAmount,
    netAmount: pickNum(r, ['netAmount', 'net_amount']),
    paidBonus,
    bonusStatus: bonusStatus ? String(bonusStatus) : undefined,
    bonusSource: bonusSource ? String(bonusSource) : undefined,
    bonusFinal: typeof bonusFinal === 'boolean' ? bonusFinal : undefined,
    bonusStatusLabel,
    customerAttribution,
    clawbackAmount: pickNum(r, ['clawbackAmount', 'clawback_amount']),
    raw: r,
  };
}

export interface SalesAggregate {
  salesAmount: number;
  targetAmount: number;
  achievementRate?: number;
  grossProfit?: number;
  grossMargin?: number;
  collected?: number;
  collectionRate?: number;
  returnAmount?: number;
  returnRate?: number;
  bonusAmount: number;
  paidBonus?: number;
  clawbackAmount: number;
  repCount: number;
  avgScore?: number;
  finalCount: number;
  trialCount: number;
}

export function aggregateSalesRows(rows: PerfRow[]): SalesAggregate {
  const salesAmount = sumBy(rows, (r) => r.salesAmount);
  const targetAmount = sumBy(rows, (r) => r.targetAmount);
  const achievementRate = pctPart(salesAmount, targetAmount);

  const withCost = rows.filter((r) => r.salesAmount !== undefined && r.costAmount !== undefined);
  let grossMargin: number | undefined;
  let grossProfit: number | undefined;
  if (withCost.length) {
    grossProfit = round2(
      sumBy(withCost, (r) => r.salesAmount!) - sumBy(withCost, (r) => r.costAmount!),
    );
    grossMargin = pctPart(grossProfit, sumBy(withCost, (r) => r.salesAmount!));
  } else {
    const withMargin = rows.filter((r) => r.grossMargin !== undefined);
    if (withMargin.length) {
      const weightedSales = sumBy(withMargin, (r) => r.salesAmount);
      grossMargin = weightedSales
        ? round2(sumBy(withMargin, (r) => (r.grossMargin ?? 0) * (r.salesAmount ?? 0)) / weightedSales)
        : round2(sumBy(withMargin, (r) => r.grossMargin ?? 0) / withMargin.length);
    }
  }

  const withCollected = rows.filter((r) => r.collected !== undefined);
  const collected = withCollected.length ? sumBy(withCollected, (r) => r.collected) : undefined;
  const collectionRate =
    collected !== undefined && salesAmount > 0 ? pctPart(collected, salesAmount) : undefined;

  const withReturn = rows.filter((r) => r.returnAmount !== undefined);
  const returnAmount = withReturn.length ? sumBy(withReturn, (r) => r.returnAmount) : undefined;
  const returnRate =
    returnAmount !== undefined && salesAmount > 0 ? pctPart(returnAmount, salesAmount) : undefined;

  const withPaid = rows.filter((r) => r.paidBonus !== undefined);
  const paidBonus = withPaid.length ? sumBy(withPaid, (r) => r.paidBonus) : undefined;

  const withScore = rows.filter((r) => r.score !== undefined);
  const avgScore = withScore.length
    ? round2(sumBy(withScore, (r) => r.score) / withScore.length)
    : undefined;

  const finalCount = rows.filter(
    (r) => r.bonusSource !== 'TRIAL' && r.bonusFinal !== false && r.bonusStatus !== 'NOT_GENERATED',
  ).length;
  const trialCount = rows.length - finalCount;

  return {
    salesAmount,
    targetAmount,
    achievementRate,
    grossProfit,
    grossMargin,
    collected,
    collectionRate,
    returnAmount,
    returnRate,
    bonusAmount: sumBy(rows, (r) => r.bonusAmount),
    paidBonus,
    clawbackAmount: sumBy(rows, (r) => r.clawbackAmount),
    repCount: rows.length,
    avgScore,
    finalCount,
    trialCount,
  };
}

export interface TobSummary {
  salesAmount?: number;
  targetAmount?: number;
  achievementRate?: number;
  grossMargin?: number;
  grossProfit?: number;
  collectionRate?: number;
  returnAmount?: number;
  returnRate?: number;
  returnCount?: number;
  repCount?: number;
  bonusAmount?: number;
  netBonusAmount?: number;
  clawbackAmount?: number;
  paidBonus?: number;
  pendingBonus?: number;
  finalCount?: number;
  trialCount?: number;
  rows: PerfRow[];
  source: 'overview' | 'sales-perf' | null;
}

export function buildTobSummary(
  data: AnyRecord | null | undefined,
  salesPerf?: AnyRecord | null,
): TobSummary {
  const raw = data?.tobPerformance ?? data?.tobSalesPerformance ?? data?.salesPerformance;
  const hasRaw = !!raw && typeof raw === 'object';
  const api = salesPerf && typeof salesPerf === 'object' ? salesPerf : null;
  const rawSummary =
    raw && typeof raw.summary === 'object' && raw.summary ? (raw.summary as AnyRecord) : hasRaw ? (raw as AnyRecord) : null;
  const apiSummary =
    api && typeof api.summary === 'object' && api.summary ? (api.summary as AnyRecord) : null;
  const apiRows = asRows(api?.rows);
  const rawRows = asRows(
    raw?.rows ?? raw?.byRegion ?? raw?.regions ?? raw?.reps ?? raw?.items ?? raw?.list,
  );
  const sourceRows = rawRows.length ? rawRows : apiRows;
  const rows = sourceRows.map((r, i) => normalizePerfRow(r, i));

  const merged = aggregateSalesRows(rows);
  const sources = [rawSummary, raw, apiSummary].filter(
    (o): o is AnyRecord => !!o && typeof o === 'object' && !Array.isArray(o),
  );
  const metric = (keys: string[]): number | undefined => {
    for (const s of sources) {
      const n = pickNum(s, keys);
      if (n !== undefined) return n;
    }
    return undefined;
  };

  const withRows = rows.length > 0;
  const salesAmount = metric(['salesAmount', 'sales', 'revenue', 'salesTotal', 'sales_amount']) ?? (withRows ? merged.salesAmount : undefined);
  const targetAmount = metric(['targetAmount', 'target', 'targetRevenue', 'target_amount', 'targetTotal']) ?? (withRows ? merged.targetAmount : undefined);
  let achievementRate = metric(['achievementRate', 'achievement', 'achievement_rate', 'completionRate']);
  if (achievementRate === undefined && salesAmount !== undefined && targetAmount) {
    achievementRate = pctPart(salesAmount, targetAmount);
  }
  const grossMargin = metric(['grossMargin', 'gross_margin', 'grossProfitRate']) ?? (withRows ? merged.grossMargin : undefined);
  const grossProfit = metric(['grossProfit', 'gross_profit', 'grossProfitAmount']) ?? (withRows ? merged.grossProfit : undefined);
  const collectionRate = metric(['collectionRate', 'collection_rate', 'collectionRatePct']) ?? (withRows ? merged.collectionRate : undefined);
  // 新后端 tobPerformance.returns 为对象 { creditNoteCount, creditNoteTotal }，兼容旧扁平字段
  const returnsObj =
    raw?.returns && typeof raw.returns === 'object' ? (raw.returns as AnyRecord) : undefined;
  const returnAmount =
    pickNum(returnsObj, ['creditNoteTotal', 'amount', 'returnAmount']) ??
    metric(['returnAmount', 'returnTotal', 'return_amount', 'salesReturnAmount', 'creditNoteTotal']) ??
    (withRows ? merged.returnAmount : undefined);
  const returnCount = pickNum(returnsObj, ['creditNoteCount', 'count']);
  let returnRate = metric(['returnRate', 'return_rate']) ?? (withRows ? merged.returnRate : undefined);
  if (returnRate === undefined && returnAmount !== undefined && salesAmount) {
    returnRate = pctPart(returnAmount, salesAmount);
  }
  const repCount = metric(['repCount', 'rep_count', 'salesRepCount', 'repTotal']) ?? (withRows ? merged.repCount : undefined);
  const bonusAmount = metric(['bonusAmount', 'bonus', 'totalBonus', 'bonusTotal', 'bonus_amount']) ?? (withRows ? merged.bonusAmount : undefined);
  const netBonusAmount = metric(['netBonusAmount', 'net_bonus_amount']);
  const clawbackAmount =
    metric(['clawbackAmount', 'clawback_amount']) ??
    pickNum(raw?.clawbackLedger, ['amount']) ??
    (withRows ? merged.clawbackAmount : undefined);
  const paidBonus = metric(['paidBonus', 'paidBonusAmount', 'bonusPaid', 'issuedBonus', 'paid_bonus']) ?? (withRows ? merged.paidBonus : undefined);
  const pendingBonus = metric(['pendingBonus', 'pendingBonusAmount', 'unpaidBonus', 'toPayBonus', 'pending_bonus']);
  const finalCount = metric(['finalCount', 'finalBonusCount', 'persistedCount']) ?? (withRows ? merged.finalCount : undefined);
  const trialCount = metric(['trialCount', 'trialBonusCount', 'trialCountTotal']) ?? (withRows ? merged.trialCount : undefined);

  return {
    salesAmount,
    targetAmount,
    achievementRate,
    grossMargin,
    grossProfit,
    collectionRate,
    returnAmount,
    returnRate,
    returnCount,
    repCount,
    bonusAmount,
    netBonusAmount,
    clawbackAmount,
    paidBonus,
    pendingBonus,
    finalCount,
    trialCount,
    rows,
    source: hasRaw ? 'overview' : api ? 'sales-perf' : null,
  };
}

/* ------------------------------------------------------------------ */
/* 期间选项                                                             */
/* ------------------------------------------------------------------ */

/** 生成从当前月往前 count 个月（含当前月）的 YYYY-MM 列表。 */
export function recentMonths(currentMonth: string, count = 12): string[] {
  const [y, m] = currentMonth.split('-').map(Number);
  if (!y || !m) return [currentMonth];
  const out: string[] = [];
  for (let i = 0; i < count; i += 1) {
    const total = y * 12 + (m - 1) - i;
    const yy = Math.floor(total / 12);
    const mm = (total % 12) + 1;
    out.push(`${yy}-${String(mm).padStart(2, '0')}`);
  }
  return out;
}
