import { useCallback, useEffect, useState } from 'react';
import {
  App,
  Button,
  Card,
  Descriptions,
  Form,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
} from 'antd';
import { PlusOutlined, ReloadOutlined, SyncOutlined } from '@ant-design/icons';
import { financeReconciliationApi } from '@/api/financeReconciliationApi';
import { salesTobApi } from '@/api/salesTobApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';

const PAYABLE_STATUS: Record<string, { color: string; label: string }> = {
  OPEN: { color: 'orange', label: '未付款' },
  PARTIAL: { color: 'blue', label: '部分付款' },
  PAID: { color: 'green', label: '已结清' },
};

const MATCH_STATUS: Record<string, { color: string; label: string }> = {
  PENDING_INVOICE: { color: 'default', label: '待发票' },
  MATCHED: { color: 'green', label: '匹配一致' },
  MISMATCH: { color: 'red', label: '匹配差异' },
  MATCHED_OVERRIDE: { color: 'purple', label: '人工确认' },
};

const COVERAGE_STATUS: Record<string, { color: string; label: string }> = {
  PASS: { color: 'green', label: 'PASS 覆盖完整' },
  WARN: { color: 'orange', label: 'WARN 部分覆盖' },
  FAIL: { color: 'red', label: 'FAIL 未覆盖' },
};

function money(v: any) {
  if (v === null || v === undefined || v === '') return '—';
  return `¥${Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

function time(v: any) {
  return v ? String(v).replace('T', ' ').slice(0, 19) : '—';
}

function apiError(err: any, fallback: string) {
  return err?.response?.data?.message || err?.response?.data?.error || err?.message || fallback;
}

export default function FinanceReconciliationPage() {
  const { message } = App.useApp();
  const role = (useAuthStore((s) => s.user?.role) || '').toUpperCase();
  const canWrite = role === 'FINANCE' || role === 'ADMIN';

  // ------------------------------------------------------------------ AP
  const [payables, setPayables] = useState<any[]>([]);
  const [payableLoading, setPayableLoading] = useState(false);
  const [statusFilter, setStatusFilter] = useState<string | undefined>(undefined);
  const [matchStatusFilter, setMatchStatusFilter] = useState<string | undefined>(undefined);
  const [matchingTarget, setMatchingTarget] = useState<any>(null);
  const [matchForm] = Form.useForm();
  const [matchSaving, setMatchSaving] = useState(false);
  const [overrideTarget, setOverrideTarget] = useState<any>(null);
  const [overrideReason, setOverrideReason] = useState('');
  const [overrideSaving, setOverrideSaving] = useState(false);
  const [settleTarget, setSettleTarget] = useState<any>(null);
  const [settleForm] = Form.useForm();
  const [settleSaving, setSettleSaving] = useState(false);
  const [syncSaving, setSyncSaving] = useState(false);

  const loadPayables = useCallback(() => {
    setPayableLoading(true);
    financeReconciliationApi
      .payables({
        status: statusFilter || undefined,
        matchStatus: matchStatusFilter || undefined,
      })
      .then((res) => setPayables(res.data.data || []))
      .catch((err) => message.error(apiError(err, '应付数据加载失败')))
      .finally(() => setPayableLoading(false));
  }, [statusFilter, matchStatusFilter, message]);

  useEffect(() => { loadPayables(); }, [loadPayables]);

  const syncAp = async () => {
    try {
      setSyncSaving(true);
      const res = await financeReconciliationApi.syncFromGrn();
      const d = res.data.data || {};
      message.success(
        `已同步已放行 GRN：${d.grnCount ?? 0} 张，新建应付 ${d.created ?? 0} 条，跳过已存在 ${d.skippedExisting ?? 0} 条`,
      );
      loadPayables();
    } catch (err: any) {
      message.error(apiError(err, '同步应付失败'));
    } finally {
      setSyncSaving(false);
    }
  };

  const openMatch = (record: any) => {
    matchForm.resetFields();
    matchForm.setFieldsValue({
      invoiceNo: record.invoice_no || '',
      invoiceAmount: Number(record.amount || 0),
      invoiceQty: record.grn_qty ?? undefined,
      invoiceDate: record.invoice_date ? String(record.invoice_date).slice(0, 10) : '',
    });
    setMatchingTarget(record);
  };

  const submitMatch = async () => {
    if (!matchingTarget) return;
    try {
      const v = await matchForm.validateFields();
      setMatchSaving(true);
      const res = await financeReconciliationApi.matchPayable(matchingTarget.id, {
        invoiceNo: v.invoiceNo,
        invoiceAmount: v.invoiceAmount,
        invoiceQty: v.invoiceQty ?? undefined,
        invoiceDate: v.invoiceDate || undefined,
      });
      const d = res.data.data || {};
      message.success(
        d.matchStatus === 'MATCHED'
          ? '三单匹配一致'
          : `三单匹配完成：${MATCH_STATUS[d.matchStatus]?.label || d.matchStatus || '已保存'}${d.matchNote ? `（${d.matchNote}）` : ''}`,
      );
      setMatchingTarget(null);
      loadPayables();
    } catch (err: any) {
      if (err?.errorFields) return;
      message.error(apiError(err, '三单匹配失败'));
    } finally {
      setMatchSaving(false);
    }
  };

  const submitOverride = async () => {
    if (!overrideTarget) return;
    if (!overrideReason.trim()) {
      message.warning('人工确认原因不能为空');
      return;
    }
    try {
      setOverrideSaving(true);
      await financeReconciliationApi.overrideMatch(overrideTarget.id, overrideReason.trim());
      message.success('已人工确认匹配差异');
      setOverrideTarget(null);
      setOverrideReason('');
      loadPayables();
    } catch (err: any) {
      message.error(apiError(err, '人工确认失败'));
    } finally {
      setOverrideSaving(false);
    }
  };

  const openSettle = (record: any) => {
    const remaining = Number(record.amount || 0) - Number(record.paid_amount || 0);
    settleForm.resetFields();
    settleForm.setFieldsValue({
      amount: remaining > 0 ? Number(remaining.toFixed(2)) : undefined,
      paymentDate: '',
      method: 'BANK',
      reference: '',
    });
    setSettleTarget(record);
  };

  const submitSettle = async () => {
    if (!settleTarget) return;
    try {
      const v = await settleForm.validateFields();
      setSettleSaving(true);
      const res = await financeReconciliationApi.settlePayable(settleTarget.id, {
        amount: v.amount,
        paymentDate: v.paymentDate || undefined,
        method: v.method,
        reference: v.reference || undefined,
      });
      const d = res.data.data || {};
      message.success(
        `付款已核销${d.paymentNo ? `：${d.paymentNo}` : ''}，应付状态 ${d.status || ''}`,
      );
      setSettleTarget(null);
      loadPayables();
    } catch (err: any) {
      if (err?.errorFields) return;
      message.error(apiError(err, '付款核销失败'));
    } finally {
      setSettleSaving(false);
    }
  };

  // ------------------------------------------------------------------ 批次发票关联
  const [coverage, setCoverage] = useState<any>(null);
  const [coverageLoading, setCoverageLoading] = useState(false);
  const [batchSyncSaving, setBatchSyncSaving] = useState(false);
  const [linkDeliveryId, setLinkDeliveryId] = useState<number | null>(null);
  const [linkInvoiceId, setLinkInvoiceId] = useState<number | null>(null);
  const [linkSaving, setLinkSaving] = useState(false);

  const loadCoverage = useCallback(() => {
    setCoverageLoading(true);
    financeReconciliationApi
      .coverage()
      .then((res) => setCoverage(res.data.data || null))
      .catch((err) => message.error(apiError(err, '批次覆盖率加载失败')))
      .finally(() => setCoverageLoading(false));
  }, [message]);

  useEffect(() => { loadCoverage(); }, [loadCoverage]);

  const syncBatch = async () => {
    try {
      setBatchSyncSaving(true);
      const res = await financeReconciliationApi.syncBatchLinks();
      const d = res.data.data || {};
      message.success(
        `批次关联回补完成：反向补齐 ${d.reverseLinked ?? 0} 条，自动关联 ${d.autoLinked ?? 0} 条，跳过 ${d.skipped ?? 0} 条`,
      );
      if (d.coverage) setCoverage(d.coverage);
      else loadCoverage();
    } catch (err: any) {
      message.error(apiError(err, '批次关联回补失败'));
    } finally {
      setBatchSyncSaving(false);
    }
  };

  const submitLink = async () => {
    if (!linkDeliveryId || !linkInvoiceId) {
      message.warning('请填写出库单 ID 和发票 ID');
      return;
    }
    try {
      setLinkSaving(true);
      const res = await financeReconciliationApi.linkBatch(linkDeliveryId, linkInvoiceId);
      const d = res.data.data || {};
      message.success(
        d.existing
          ? `出库单 ${d.deliveryId} 与发票 ${d.invoiceNo || d.invoiceId} 已关联（幂等）`
          : `已关联出库单 ${d.deliveryId} 与发票 ${d.invoiceNo || d.invoiceId}，批次成本 ${money(d.costAmount)}`,
      );
      setLinkDeliveryId(null);
      setLinkInvoiceId(null);
      loadCoverage();
    } catch (err: any) {
      message.error(apiError(err, '出库单-发票关联失败'));
    } finally {
      setLinkSaving(false);
    }
  };

  // ------------------------------------------------------------------ 退货红冲
  const [returnRows, setReturnRows] = useState<any[]>([]);
  const [creditNotes, setCreditNotes] = useState<any[]>([]);
  const [returnLoading, setReturnLoading] = useState(false);
  const [reversalTarget, setReversalTarget] = useState<any>(null);
  const [reversalForm] = Form.useForm();
  const [reversalSaving, setReversalSaving] = useState(false);

  const loadReturns = useCallback(() => {
    setReturnLoading(true);
    Promise.all([
      salesTobApi.listReturns(),
      financeReconciliationApi.creditNotes(),
    ])
      .then(([retRes, cnRes]) => {
        setReturnRows(retRes.data.data?.items || []);
        setCreditNotes(cnRes.data.data || []);
      })
      .catch((err) => message.error(apiError(err, '退货/红冲数据加载失败')))
      .finally(() => setReturnLoading(false));
  }, [message]);

  useEffect(() => { loadReturns(); }, [loadReturns]);

  const openReversal = (record: any) => {
    reversalForm.resetFields();
    reversalForm.setFieldsValue({
      financeStatus: 'REVERSED',
      refundAmount: record.refund_amount ? Number(record.refund_amount) : undefined,
      creditDate: '',
      reason: record.reason || '',
    });
    setReversalTarget(record);
  };

  const submitReversal = async () => {
    if (!reversalTarget) return;
    try {
      const v = await reversalForm.validateFields();
      setReversalSaving(true);
      const res = await financeReconciliationApi.reverseReturn(reversalTarget.id, {
        financeStatus: v.financeStatus,
        refundAmount: v.refundAmount,
        creditDate: v.creditDate || undefined,
        reason: v.reason || undefined,
      });
      const d = res.data.data || {};
      message.success(
        `${d.idempotent ? '已存在红字贷项（幂等）' : '退货红冲完成'}${d.creditNoteNo ? `：${d.creditNoteNo}` : ''}，金额 ${money(d.amount)}`,
      );
      setReversalTarget(null);
      loadReturns();
      loadPayables();
    } catch (err: any) {
      if (err?.errorFields) return;
      message.error(apiError(err, '退货红冲失败'));
    } finally {
      setReversalSaving(false);
    }
  };

  const refreshAll = () => {
    loadPayables();
    loadCoverage();
    loadReturns();
  };

  const payableColumns = [
    { title: '应付单号', dataIndex: 'payable_no', width: 150 },
    { title: '供应商', dataIndex: 'supplier_name', width: 130, ellipsis: true, render: (v: string) => v || '—' },
    { title: '采购单', dataIndex: 'po_no', width: 130, render: (v: string) => v || '—' },
    { title: '入库单', dataIndex: 'receipt_no', width: 130, render: (v: string) => v || '—' },
    { title: 'GRN 数量', dataIndex: 'grn_qty', width: 90, align: 'right' as const },
    { title: '应付金额', dataIndex: 'amount', width: 110, align: 'right' as const, render: money },
    { title: '已付金额', dataIndex: 'paid_amount', width: 110, align: 'right' as const, render: money },
    { title: '到期日', dataIndex: 'due_date', width: 110, render: (v: any) => (v ? String(v).slice(0, 10) : '—') },
    {
      title: '付款状态',
      dataIndex: 'status',
      width: 100,
      render: (v: string) => <Tag color={PAYABLE_STATUS[v]?.color}>{PAYABLE_STATUS[v]?.label || v}</Tag>,
    },
    {
      title: '三单匹配',
      dataIndex: 'match_status',
      width: 110,
      render: (v: string) => <Tag color={MATCH_STATUS[v || 'PENDING_INVOICE']?.color}>{MATCH_STATUS[v || 'PENDING_INVOICE']?.label || v || '待发票'}</Tag>,
    },
    { title: '采购发票号', dataIndex: 'invoice_no', width: 150, render: (v: string) => v || '—' },
    { title: '发票金额', dataIndex: 'invoice_amount', width: 110, align: 'right' as const, render: money },
    { title: '匹配说明', dataIndex: 'match_note', width: 200, ellipsis: true, render: (v: string) => v || '—' },
    {
      title: '操作',
      width: 220,
      fixed: 'right' as const,
      render: (_v: any, r: any) => {
        if (!canWrite) return <span className="text-slate-400">只读</span>;
        const paid = Number(r.paid_amount || 0);
        const amount = Number(r.amount || 0);
        return (
          <Space size={4} wrap>
            {r.status !== 'PAID' && paid === 0 && (
              <Button size="small" onClick={() => openMatch(r)}>三单匹配</Button>
            )}
            {r.match_status === 'MISMATCH' && (
              <Button
                size="small"
                type="primary"
                onClick={() => {
                  setOverrideReason('');
                  setOverrideTarget(r);
                }}
              >
                特批
              </Button>
            )}
            {r.status !== 'PAID'
              && ['MATCHED', 'MATCHED_OVERRIDE'].includes(r.match_status)
              && paid < amount && (
                <Button size="small" type="primary" onClick={() => openSettle(r)}>付款</Button>
              )}
          </Space>
        );
      },
    },
  ];

  const coverageDescriptions = coverage ? (
    <Descriptions column={2} size="small" bordered>
      <Descriptions.Item label="覆盖校验">
        <Tag color={COVERAGE_STATUS[coverage.status]?.color}>
          {COVERAGE_STATUS[coverage.status]?.label || coverage.status || '—'}
        </Tag>
      </Descriptions.Item>
      <Descriptions.Item label="出库单覆盖">
        {coverage.linkedDeliveries ?? 0} / {coverage.totalDeliveries ?? 0}
      </Descriptions.Item>
      <Descriptions.Item label="批次相关发票覆盖">
        {coverage.linkedBatchInvoices ?? 0} / {coverage.batchInvoices ?? 0}
      </Descriptions.Item>
      <Descriptions.Item label="全部发票数">{coverage.totalInvoices ?? 0}</Descriptions.Item>
    </Descriptions>
  ) : (
    <div className="py-4 text-center text-slate-400">暂无覆盖率数据</div>
  );

  const returnColumns = [
    { title: '退货单号', dataIndex: 'return_no', width: 200 },
    { title: '订单号', dataIndex: 'order_no', width: 170, render: (v: string) => v || '—' },
    { title: '客户/终端', dataIndex: 'terminal', width: 130, ellipsis: true, render: (v: string) => v || '—' },
    { title: '数量', dataIndex: 'quantity', width: 70, align: 'right' as const },
    { title: '退款金额', dataIndex: 'refund_amount', width: 110, align: 'right' as const, render: money },
    { title: '退货状态', dataIndex: 'status', width: 100, render: (v: string) => <Tag color="blue">{v || '—'}</Tag> },
    {
      title: '财务状态',
      dataIndex: 'finance_status',
      width: 110,
      render: (v: string) => (
        <Tag color={v === 'REVERSED' ? 'green' : v === 'RECOVERED' ? 'purple' : v === 'WRITTEN_OFF' ? 'default' : 'orange'}>
          {v || 'PENDING'}
        </Tag>
      ),
    },
    { title: '财务凭证', dataIndex: 'finance_reference', width: 150, render: (v: string) => v || '—' },
    {
      title: '操作',
      width: 120,
      render: (_v: any, r: any) => {
        if (!canWrite) return <span className="text-slate-400">只读</span>;
        const hasCredit = creditNotes.some(
          (c) => Number(c.return_order_id) === Number(r.id),
        );
        if (hasCredit) return <span className="text-slate-400">已红冲</span>;
        if (!['RESTOCKED', 'DESTROYED', 'CLOSED'].includes(String(r.status || '').toUpperCase())) {
          return <span className="text-slate-400">待处置</span>;
        }
        return <Button size="small" danger onClick={() => openReversal(r)}>退货红冲</Button>;
      },
    },
  ];

  const creditColumns = [
    { title: '贷项通知单', dataIndex: 'credit_note_no', width: 180 },
    { title: '退货单', dataIndex: 'return_no', width: 180, render: (v: string) => v || '—' },
    { title: '发票号', dataIndex: 'invoice_no', width: 150, render: (v: string) => v || '—' },
    { title: '金额', dataIndex: 'amount', width: 110, align: 'right' as const, render: money },
    { title: '红冲日期', dataIndex: 'credit_date', width: 110, render: (v: any) => (v ? String(v).slice(0, 10) : '—') },
    { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'ISSUED' ? 'green' : 'default'}>{v || '—'}</Tag> },
    { title: '原因', dataIndex: 'reason', ellipsis: true, render: (v: string) => v || '—' },
    { title: '创建时间', dataIndex: 'created_at', width: 170, render: time },
  ];

  const openTotal = payables
    .filter((p) => p.status !== 'PAID')
    .reduce((sum, p) => sum + Math.max(0, Number(p.amount || 0) - Number(p.paid_amount || 0)), 0);

  return (
    <div>
      <PageHeader
        title="应付与对账"
        subtitle="供应链 GRN→应付、三单匹配与人工特批、付款核销；出库-发票批次关联覆盖率；退货财务红冲/奖金追回"
        extra={<Tag color={canWrite ? 'blue' : 'default'}>{canWrite ? '财务可操作' : '只读视图'}</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="应付单数" value={payables.length} tone="blue" />
        <MetricCard label="未付金额" value={money(openTotal)} tone="amber" />
        <MetricCard
          label="批次覆盖状态"
          value={<Tag color={COVERAGE_STATUS[coverage?.status]?.color}>{coverage?.status || '—'}</Tag>}
          hint={`${coverage?.linkedDeliveries ?? 0}/${coverage?.totalDeliveries ?? 0} 出库单`}
          tone={coverage?.status === 'PASS' ? 'green' : coverage?.status === 'FAIL' ? 'red' : 'violet'}
        />
        <MetricCard label="红字贷项" value={creditNotes.length} tone="red" />
      </div>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <Tabs
          items={[
            {
              key: 'ap',
              label: '应付与三单匹配',
              children: (
                <>
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                    <Space wrap>
                      <Select
                        allowClear
                        placeholder="付款状态"
                        style={{ width: 140 }}
                        value={statusFilter}
                        onChange={setStatusFilter}
                        options={Object.entries(PAYABLE_STATUS).map(([value, s]) => ({ value, label: s.label }))}
                      />
                      <Select
                        allowClear
                        placeholder="匹配状态"
                        style={{ width: 160 }}
                        value={matchStatusFilter}
                        onChange={setMatchStatusFilter}
                        options={Object.entries(MATCH_STATUS).map(([value, s]) => ({ value, label: s.label }))}
                      />
                      <Button icon={<ReloadOutlined />} onClick={loadPayables}>刷新</Button>
                    </Space>
                    {canWrite && (
                      <Button
                        type="primary"
                        icon={<SyncOutlined />}
                        loading={syncSaving}
                        onClick={syncAp}
                      >
                        同步 GRN 生成应付
                      </Button>
                    )}
                  </div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={payableLoading}
                    dataSource={payables}
                    columns={payableColumns}
                    scroll={{ x: 1800 }}
                    pagination={{ pageSize: 10, showSizeChanger: false }}
                    locale={{ emptyText: '暂无应付单，可点击“同步 GRN 生成应付”' }}
                  />
                </>
              ),
            },
            {
              key: 'batch',
              label: '批次发票关联',
              children: (
                <>
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                    <span className="text-sm text-slate-600">
                      出库单与财务发票双向关联；关联时按出库批次成本回写发票成本
                    </span>
                    <Space>
                      <Button icon={<ReloadOutlined />} onClick={loadCoverage} loading={coverageLoading}>
                        刷新覆盖率
                      </Button>
                      {canWrite && (
                        <Button
                          type="primary"
                          icon={<SyncOutlined />}
                          loading={batchSyncSaving}
                          onClick={syncBatch}
                        >
                          一键回补关联
                        </Button>
                      )}
                    </Space>
                  </div>
                  <Card size="small" loading={coverageLoading && !coverage} className="mb-3">
                    {coverageDescriptions}
                  </Card>
                  {canWrite && (
                    <Card size="small" title="手动关联出库单与发票" className="mb-3">
                      <Space wrap>
                        <InputNumber
                          min={1}
                          placeholder="出库单 ID"
                          value={linkDeliveryId}
                          onChange={(v) => setLinkDeliveryId(v as number | null)}
                          style={{ width: 180 }}
                        />
                        <InputNumber
                          min={1}
                          placeholder="发票 ID"
                          value={linkInvoiceId}
                          onChange={(v) => setLinkInvoiceId(v as number | null)}
                          style={{ width: 180 }}
                        />
                        <Button type="primary" loading={linkSaving} onClick={submitLink}>
                          关联
                        </Button>
                      </Space>
                    </Card>
                  )}
                </>
              ),
            },
            {
              key: 'returns',
              label: '退货红冲',
              children: (
                <>
                  <div className="flex justify-end mb-3">
                    <Button icon={<ReloadOutlined />} onClick={loadReturns} loading={returnLoading}>
                      刷新
                    </Button>
                  </div>
                  <div className="text-sm font-semibold text-slate-700 mb-2">待红冲退货单</div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={returnLoading}
                    dataSource={returnRows}
                    columns={returnColumns}
                    scroll={{ x: 1400 }}
                    pagination={{ pageSize: 8, showSizeChanger: false }}
                    locale={{ emptyText: '暂无退货单' }}
                  />
                  <div className="text-sm font-semibold text-slate-700 mt-4 mb-2">红字贷项通知单</div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={returnLoading}
                    dataSource={creditNotes}
                    columns={creditColumns}
                    scroll={{ x: 1200 }}
                    pagination={{ pageSize: 8, showSizeChanger: false }}
                    locale={{ emptyText: '暂无红字贷项' }}
                  />
                </>
              ),
            },
          ]}
        />
      </Card>

      {/* 三单匹配 */}
      <Modal
        title="采购发票三单匹配"
        open={!!matchingTarget}
        onCancel={() => setMatchingTarget(null)}
        onOk={submitMatch}
        confirmLoading={matchSaving}
      >
        <div className="mb-2 text-sm text-slate-600">
          应付单：{matchingTarget?.payable_no}，GRN 金额：{money(matchingTarget?.amount)}
        </div>
        <Form form={matchForm} layout="vertical">
          <Form.Item name="invoiceNo" label="采购发票号" rules={[{ required: true, message: '请填写采购发票号' }]}>
            <Input placeholder="例如 PINV-001" />
          </Form.Item>
          <Space className="w-full">
            <Form.Item name="invoiceAmount" label="发票金额" rules={[{ required: true, message: '请填写发票金额' }]}>
              <InputNumber min={0.01} precision={2} className="w-full" addonBefore="¥" />
            </Form.Item>
            <Form.Item name="invoiceQty" label="发票数量">
              <InputNumber min={0} precision={4} className="w-full" />
            </Form.Item>
          </Space>
          <Form.Item name="invoiceDate" label="发票日期">
            <Input placeholder="YYYY-MM-DD（留空默认今天）" />
          </Form.Item>
        </Form>
      </Modal>

      {/* 特批 */}
      <Modal
        title="匹配差异人工特批"
        open={!!overrideTarget}
        onCancel={() => setOverrideTarget(null)}
        onOk={submitOverride}
        confirmLoading={overrideSaving}
        okButtonProps={{ danger: true }}
      >
        <div className="mb-2 text-sm text-slate-600">
          应付单：{overrideTarget?.payable_no}，当前匹配：{overrideTarget?.match_status}
          {overrideTarget?.match_note ? `（${overrideTarget.match_note}）` : ''}
        </div>
        <Input.TextArea
          rows={3}
          placeholder="人工确认原因（必填）"
          value={overrideReason}
          onChange={(e) => setOverrideReason(e.target.value)}
        />
      </Modal>

      {/* 付款核销 */}
      <Modal
        title="应付付款核销"
        open={!!settleTarget}
        onCancel={() => setSettleTarget(null)}
        onOk={submitSettle}
        confirmLoading={settleSaving}
      >
        <div className="mb-2 text-sm text-slate-600">
          应付单：{settleTarget?.payable_no}，应付 {money(settleTarget?.amount)}，已付 {money(settleTarget?.paid_amount)}
        </div>
        <Form form={settleForm} layout="vertical">
          <Form.Item name="amount" label="付款金额" rules={[{ required: true, message: '请填写付款金额' }]}>
            <InputNumber min={0.01} precision={2} className="w-full" addonBefore="¥" />
          </Form.Item>
          <Space className="w-full">
            <Form.Item name="paymentDate" label="付款日期">
              <Input placeholder="YYYY-MM-DD（留空今天）" />
            </Form.Item>
            <Form.Item name="method" label="付款方式" initialValue="BANK">
              <Select
                options={[
                  { label: '银行转账', value: 'BANK' },
                  { label: '现金', value: 'CASH' },
                  { label: '汇票', value: 'TRANSFER' },
                  { label: '支票', value: 'CHECK' },
                ]}
              />
            </Form.Item>
          </Space>
          <Form.Item name="reference" label="付款参考号">
            <Input />
          </Form.Item>
        </Form>
      </Modal>

      {/* 退货红冲 */}
      <Modal
        title="退货财务红冲"
        open={!!reversalTarget}
        onCancel={() => setReversalTarget(null)}
        onOk={submitReversal}
        confirmLoading={reversalSaving}
        okButtonProps={{ danger: true }}
      >
        <div className="mb-2 text-sm text-slate-600">
          退货单：{reversalTarget?.return_no}，订单：{reversalTarget?.order_no || '—'}
        </div>
        <Form form={reversalForm} layout="vertical">
          <Form.Item name="financeStatus" label="财务处理状态" rules={[{ required: true }]}>
            <Select
              options={[
                { label: 'REVERSED 红冲', value: 'REVERSED' },
                { label: 'RECOVERED 已追回', value: 'RECOVERED' },
                { label: 'WRITTEN_OFF 坏账核销', value: 'WRITTEN_OFF' },
              ]}
            />
          </Form.Item>
          <Form.Item name="refundAmount" label="红冲金额" rules={[{ required: true, message: '请填写红冲金额' }]}>
            <InputNumber min={0.01} precision={2} className="w-full" addonBefore="¥" />
          </Form.Item>
          <Form.Item name="creditDate" label="红冲日期">
            <Input placeholder="YYYY-MM-DD（留空默认今天）" />
          </Form.Item>
          <Form.Item name="reason" label="红冲原因">
            <Input.TextArea rows={2} />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}
