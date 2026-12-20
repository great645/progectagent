import { useSearchParams } from 'react-router-dom';
import { useRef } from 'react';
import { useDecision } from '@/components/enterprise/Decision';
import TaskTabs from '@/components/enterprise/TaskTabs';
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
  Tag,
} from 'antd';
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { salesTobApi } from '@/api/salesTobApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';

const ORDER_STATUS: Record<string, { color: string; label: string }> = {
  PENDING: { color: 'orange', label: '待确认' },
  CONFIRMED: { color: 'blue', label: '已确认' },
  COMPLETED: { color: 'green', label: '已完成' },
  CANCELLED: { color: 'default', label: '已取消' },
  REFUNDED: { color: 'purple', label: '已退货' },
};

const CUSTOMER_TYPES = [
  { label: '终端', value: 'TERMINAL' },
  { label: '经销商', value: 'DISTRIBUTOR' },
  { label: '医院', value: 'HOSPITAL' },
  { label: '其他', value: 'OTHER' },
];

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

function newIdempotencyKey() {
  try {
    const uuid = (globalThis.crypto as any)?.randomUUID?.();
    if (uuid) return uuid;
  } catch {
    // fallback below
  }
  return `tob-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

function useOrderSearch(open: boolean, kind: 'customer' | 'product') {
  const [query, search] = useState('');
  const [options, setOptions] = useState<any[]>([]);
  const [status, setStatus] = useState('');
  useEffect(() => {
    if (!open) { search(''); setOptions([]); return; }
    let active = true;
    setStatus('查询中');
    setOptions([]);
    const timer = window.setTimeout(async () => {
      try {
        const rows = kind === 'customer'
          ? (await salesTobApi.listCustomers({ keyword: query.trim(), size: 60 })).data.data.items
          : (await salesTobApi.orderProducts(query)).data.data;
        if (active) {
          setOptions(rows.map((r: any) => ({ value: r.id, price: r.unit_price,
            label: [r.name, r.code || r.sku_code, r.unit_price != null ? money(r.unit_price) : null].filter(Boolean).join(' · '),
            disabled: !!r.credit_hold || (r.status && r.status !== 'ACTIVE') })));
          setStatus(kind === 'customer' ? '未找到客户，请核对名称和客户归属' : '未找到在售产品，请核对名称或编码');
        }
      } catch { if (active) setStatus('查询失败，请重新输入关键词'); }
    }, 240);
    return () => { active = false; clearTimeout(timer); };
  }, [kind, open, query]);
  return { options, onSearch: search, loading: status === '查询中', notFoundContent: status };
}

export default function SalesTobPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const role = (useAuthStore((s) => s.user?.role) || '').toUpperCase();

  const canCreateCustomer = ['ADMIN', 'MANAGEMENT', 'SALES_MANAGER', 'SALES_DIRECTOR'].includes(role);
  const canEditCustomer = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SALES_MANAGER', 'SALES_DIRECTOR'].includes(role);
  const canCredit = ['ADMIN', 'MANAGEMENT', 'FINANCE'].includes(role);
  const canCreateOrder = ['ADMIN', 'MANAGEMENT', 'SALES_REP', 'SALES_MANAGER', 'SALES_DIRECTOR'].includes(role);
  const canCancelOrder = canCreateOrder || role === 'FINANCE';
  const canReturn = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SALES_MANAGER', 'SALES_DIRECTOR'].includes(role);

  // ------------------------------------------------------------------ 客户
  const [customers, setCustomers] = useState<any[]>([]);
  const [customerTotal, setCustomerTotal] = useState(0);
  const [customerPage, setCustomerPage] = useState(1);
  const [customerSize, setCustomerSize] = useState(10);
  const [customerKeywordInput, setCustomerKeywordInput] = useState('');
  const [customerKeyword, setCustomerKeyword] = useState('');
  const [customerLoading, setCustomerLoading] = useState(false);
  const [customerOpen, setCustomerOpen] = useState(false);
  const [editingCustomer, setEditingCustomer] = useState<any>(null);
  const [customerSaving, setCustomerSaving] = useState(false);
  const [customerForm] = Form.useForm();

  const [freezeTarget, setFreezeTarget] = useState<any>(null);
  const [freezeReason, setFreezeReason] = useState('');
  const [creditOpen, setCreditOpen] = useState(false);
  const [creditData, setCreditData] = useState<any>(null);
  const [creditLoading, setCreditLoading] = useState(false);

  const customerVersion = useRef(0);
  const loadCustomers = useCallback(() => {
    const version = ++customerVersion.current;
    setCustomerLoading(true);
    salesTobApi
      .listCustomers({
        page: customerPage - 1,
        size: customerSize,
        keyword: customerKeyword || undefined,
      })
      .then((res) => {
        if (version !== customerVersion.current) return;
        setCustomers(res.data.data?.items || []);
        setCustomerTotal(Number(res.data.data?.total || 0));
      })
      .catch(err => {
        if (version !== customerVersion.current) return;
        setCustomers([]); setCustomerTotal(0);
        message.error(apiError(err, '客户数据加载失败'));
      })
      .finally(() => { if (version === customerVersion.current) setCustomerLoading(false); });
  }, [customerPage, customerSize, customerKeyword, message]);

  useEffect(() => { loadCustomers(); }, [loadCustomers]);

  useEffect(() => {
    if (!customerOpen) return;
    if (editingCustomer) {
      customerForm.setFieldsValue({
        code: editingCustomer.code,
        name: editingCustomer.name,
        type: editingCustomer.type || 'TERMINAL',
        region: editingCustomer.region,
        contact: editingCustomer.contact,
        phone: editingCustomer.phone,
        status: editingCustomer.status,
        creditLimit: editingCustomer.credit_limit ?? editingCustomer.creditLimit,
        paymentTermsDays:
          editingCustomer.payment_terms_days ?? editingCustomer.paymentTermsDays ?? 30,
      });
    } else {
      customerForm.resetFields();
      customerForm.setFieldsValue({ type: 'TERMINAL', paymentTermsDays: 30 });
    }
  }, [customerOpen, editingCustomer, customerForm]);

  const searchCustomers = () => {
    setCustomerPage(1);
    setCustomerKeyword(customerKeywordInput.trim());
  };

  const saveCustomer = async () => {
    try {
      const v = await customerForm.validateFields();
      setCustomerSaving(true);
      const body: any = {
        code: v.code,
        name: v.name,
        type: v.type,
        region: v.region || null,
        contact: v.contact || null,
        phone: v.phone || null,
        paymentTermsDays: v.paymentTermsDays,
      };
      if (editingCustomer && v.status) body.status = v.status;
      if (canCredit) {
        if (v.creditLimit !== undefined && v.creditLimit !== null) body.creditLimit = v.creditLimit;
      }
      if (editingCustomer) {
        await salesTobApi.updateCustomer(editingCustomer.id, body);
        message.success('客户已更新');
      } else {
        await salesTobApi.createCustomer(body);
        message.success('客户已创建');
      }
      setCustomerOpen(false);
      setEditingCustomer(null);
      loadCustomers();
    } catch (err: any) {
      if (err?.errorFields) return;
      message.error(apiError(err, '客户保存失败'));
    } finally {
      setCustomerSaving(false);
    }
  };

  const toggleFreeze = async (record: any) => {
    if (record.credit_hold) {
      try {
        await salesTobApi.setCreditHold(record.id, false);
        message.success('客户信用已解冻');
        loadCustomers();
      } catch (err: any) {
        message.error(apiError(err, '解冻失败'));
      }
      return;
    }
    setFreezeReason('');
    setFreezeTarget(record);
  };

  const submitFreeze = async () => {
    if (!freezeTarget) return;
    if (!freezeReason.trim()) {
      message.warning('冻结客户必须填写原因');
      return;
    }
    try {
      await salesTobApi.setCreditHold(freezeTarget.id, true, freezeReason.trim());
      message.success('客户信用已冻结');
      setFreezeTarget(null);
      loadCustomers();
    } catch (err: any) {
      message.error(apiError(err, '冻结失败'));
    }
  };

  const checkCredit = async (record: any) => {
    setCreditData(null);
    setCreditOpen(true);
    setCreditLoading(true);
    try {
      const res = await salesTobApi.credit(record.id);
      setCreditData(res.data.data);
    } catch (err: any) {
      message.error(apiError(err, '信用检查失败'));
    } finally {
      setCreditLoading(false);
    }
  };

  // ------------------------------------------------------------------ 订单
  const [orders, setOrders] = useState<any[]>([]);
  const [orderTotal, setOrderTotal] = useState(0);
  const [orderPage, setOrderPage] = useState(1);
  const [orderSize, setOrderSize] = useState(10);
  const [orderStatusFilter, setOrderStatusFilter] = useState<string | undefined>(undefined);
  const [orderLoading, setOrderLoading] = useState(false);
  const [orderOpen, setOrderOpen] = useState(false);
  const [orderSaving, setOrderSaving] = useState(false);
  const [orderForm] = Form.useForm();
  const [idempotencyKey, setIdempotencyKey] = useState('');
  const [transitionTarget, setTransitionTarget] = useState<{ order: any; status: string } | null>(null);
  const [transitionNote, setTransitionNote] = useState('');
  const [transitionSaving, setTransitionSaving] = useState(false);
  const [returnTarget, setReturnTarget] = useState<any>(null);
  const [returnSaving, setReturnSaving] = useState(false);
  const [returnForm] = Form.useForm();

  const orderVersion = useRef(0);
  const loadOrders = useCallback(() => {
    const version = ++orderVersion.current;
    setOrderLoading(true);
    salesTobApi
      .listOrders({
        page: orderPage - 1,
        size: orderSize,
        status: orderStatusFilter || undefined,
      })
      .then((res) => {
        if (version !== orderVersion.current) return;
        setOrders(res.data.data?.items || []);
        setOrderTotal(Number(res.data.data?.total || 0));
      })
      .catch(err => {
        if (version !== orderVersion.current) return;
        setOrders([]); setOrderTotal(0);
        message.error(apiError(err, '订单数据加载失败'));
      })
      .finally(() => { if (version === orderVersion.current) setOrderLoading(false); });
  }, [orderPage, orderSize, orderStatusFilter, message]);

  useEffect(() => { loadOrders(); }, [loadOrders]);

  const [, changeTab] = useSearchParams();
  const customerSearch = useOrderSearch(orderOpen, 'customer');
  const productSearch = useOrderSearch(orderOpen, 'product');
  const customerId = Form.useWatch('customerId', orderForm);
  const [orderCredit, setOrderCredit] = useState<any>(null);
  const [price, setPrice] = useState<number>();
  const [prefill, setPrefill] = useState<any>();
  useEffect(() => {
    setOrderCredit(null);
    if (!customerId || !orderOpen) return;
    let active = true;
    salesTobApi.credit(customerId).then(res => { if (active) setOrderCredit({ ...res.data.data, customerId }); })
      .catch(() => { if (active) setOrderCredit({ failed: true, customerId }); });
    return () => { active = false; };
  }, [customerId, orderOpen]);

  const openCreateOrder = (customer?: any) => {
    setPrefill(customer);
    setPrice(undefined);
    setOrderCredit(null);
    orderForm.resetFields();
    orderForm.setFieldsValue({ quantity: 1, customerId: customer?.id });
    setIdempotencyKey(newIdempotencyKey());
    setOrderOpen(true);
  };

  const saveOrder = async () => {
    try {
      const v = await orderForm.validateFields();
      setOrderSaving(true);
      const key = idempotencyKey || newIdempotencyKey();
      const body: any = {
        customerId: v.customerId,
        productId: v.productId,
        quantity: v.quantity,
        idempotencyKey: key,
      };
      if (v.unitPrice !== undefined && v.unitPrice !== null) body.unitPrice = v.unitPrice;
      if (v.repId !== undefined && v.repId !== null) body.repId = v.repId;
      if (v.regionId !== undefined && v.regionId !== null) body.regionId = v.regionId;
      if (v.orderNo) body.orderNo = v.orderNo;
      const res = await salesTobApi.createOrder(body, key);
      const created = res.data.data || {};
      message.success(
        created.idempotent
          ? `检测到重复提交，已返回原订单 ${created.order_no || created.orderNo || created.id || ''}`
          : `订单已创建${created.orderNo ? `：${created.orderNo}` : ''}`,
      );
      setOrderOpen(false);
      setOrderStatusFilter(undefined);
      setOrderPage(1);
      changeTab({ tab: 'orders' });
      loadOrders();
    } catch (err: any) {
      if (err?.errorFields) return;
      message.error(apiError(err, '订单创建失败'));
    } finally {
      setOrderSaving(false);
    }
  };

  const submitTransition = async () => {
    if (!transitionTarget) return;
    try {
      setTransitionSaving(true);
      await salesTobApi.transitionOrder(
        transitionTarget.order.id,
        transitionTarget.status,
        transitionNote || undefined,
      );
      message.success(
        transitionTarget.status === 'CONFIRMED'
          ? '订单已确认'
          : transitionTarget.status === 'COMPLETED'
            ? '订单已完成，已联动开票与出库'
            : '订单已取消',
      );
      setTransitionTarget(null);
      setTransitionNote('');
      loadOrders();
    } catch (err: any) {
      message.error(apiError(err, '订单状态流转失败'));
    } finally {
      setTransitionSaving(false);
    }
  };

  const openReturn = (record: any) => {
    returnForm.resetFields();
    returnForm.setFieldsValue({ quantity: record.quantity, reason: '销售退货' });
    setReturnTarget(record);
  };

  const submitReturn = async () => {
    if (!returnTarget) return;
    try {
      const v = await returnForm.validateFields();
      setReturnSaving(true);
      const res = await salesTobApi.returnOrder(returnTarget.id, {
        quantity: v.quantity,
        reason: v.reason,
      });
      const data = res.data.data || {};
      message.success(
        `退货已生成${data.returnNo ? `：${data.returnNo}` : ''}${data.refundAmount ? `，退款 ${money(data.refundAmount)}` : ''}`,
      );
      setReturnTarget(null);
      loadOrders();
      loadReturns();
    } catch (err: any) {
      if (err?.errorFields) return;
      message.error(apiError(err, '退货失败'));
    } finally {
      setReturnSaving(false);
    }
  };

  // ------------------------------------------------------------------ 退货
  const [returns, setReturns] = useState<any[]>([]);
  const [returnLoading, setReturnLoading] = useState(false);

  const loadReturns = useCallback(() => {
    setReturnLoading(true);
    salesTobApi
      .listReturns()
      .then((res) => setReturns(res.data.data?.items || []))
      .catch((err) => message.error(apiError(err, '退货记录加载失败')))
      .finally(() => setReturnLoading(false));
  }, [message]);

  useEffect(() => { loadReturns(); }, [loadReturns]);

  const refreshAll = () => {
    loadCustomers();
    loadOrders();
    loadReturns();
  };

  const canRowTransition = (record: any, target: string) => {
    if (target === 'CANCELLED') return canCancelOrder && ['PENDING', 'CONFIRMED'].includes(record.status);
    return canCreateOrder && (
      (target === 'CONFIRMED' && record.status === 'PENDING') ||
      (target === 'COMPLETED' && record.status === 'CONFIRMED')
    );
  };

  const customerColumns = [
    { title: '客户编码', dataIndex: 'code', width: 120 },
    { title: '客户名称', dataIndex: 'name', ellipsis: true },
    {
      title: '类型',
      dataIndex: 'type',
      width: 90,
      render: (v: string) => CUSTOMER_TYPES.find((t) => t.value === v)?.label || v || '—',
    },
    { title: '大区', dataIndex: 'region', width: 100, render: (v: string) => v || '—' },
    { title: '信用额度', dataIndex: 'credit_limit', width: 120, align: 'right' as const, render: money },
    { title: '账期(天)', dataIndex: 'payment_terms_days', width: 90, align: 'right' as const },
    { title: '联系人', dataIndex: 'contact', width: 100, render: (v: string) => v || '—' },
    { title: '电话', dataIndex: 'phone', width: 130, render: (v: string) => v || '—' },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: (v: string) => <Tag color={v === 'ACTIVE' ? 'green' : 'default'}>{v || '—'}</Tag>,
    },
    {
      title: '信用冻结',
      dataIndex: 'credit_hold',
      width: 110,
      render: (v: any, r: any) =>
        v ? (
          <Tag color="red" title={r.credit_hold_reason || ''}>已冻结</Tag>
        ) : (
          <Tag color="green">正常</Tag>
        ),
    },
    {
      title: '操作',
      width: 260,
      fixed: 'right' as const,
      render: (_v: any, r: any) => (
        <Space size={4} wrap>
          <Button size="small" onClick={() => checkCredit(r)}>信用检查</Button>
          {canCreateOrder && !r.credit_hold && r.status === 'ACTIVE' &&
            <Button type="link" size="small" onClick={() => openCreateOrder(r)}>为此客户下单</Button>}
          {canEditCustomer && (
            <Button
              size="small"
              onClick={() => {
                setEditingCustomer(r);
                setCustomerOpen(true);
              }}
            >
              编辑
            </Button>
          )}
          {canCredit && (
            <Button size="small" danger={!r.credit_hold} onClick={() => r.credit_hold ? confirm('解除信用冻结', r.name + ' · ' + r.code, () => toggleFreeze(r)) : toggleFreeze(r)}>
              {r.credit_hold ? '解冻' : '冻结'}
            </Button>
          )}
        </Space>
      ),
    },
  ];

  const orderColumns = [
    { title: '订单号', dataIndex: 'order_no', width: 180 },
    { title: '客户', dataIndex: 'customer_name', width: 140, ellipsis: true, render: (v: string) => v || '—' },
    { title: '产品', dataIndex: 'product_name', width: 140, ellipsis: true, render: (v: string) => v || '—' },
    { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' as const },
    { title: '单价', dataIndex: 'unit_price', width: 100, align: 'right' as const, render: money },
    { title: '金额', dataIndex: 'amount', width: 110, align: 'right' as const, render: money },
    { title: '毛利', dataIndex: 'profit', width: 100, align: 'right' as const, render: money },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (v: string) => <Tag color={ORDER_STATUS[v]?.color}>{ORDER_STATUS[v]?.label || v}</Tag>,
    },
    { title: '订单日期', dataIndex: 'order_date', width: 110, render: (v: any) => (v ? String(v).slice(0, 10) : '—') },
    { title: '发票', dataIndex: 'invoice_no', width: 150, render: (v: string, r: any) => v ? `${v}${r.invoice_status ? `（${r.invoice_status}）` : ''}` : '—' },
    {
      title: '防重复提交编号',
      dataIndex: 'idempotency_key',
      width: 150,
      ellipsis: true,
      render: (v: string) => v || '—',
    },
    {
      title: '操作',
      width: 230,
      fixed: 'right' as const,
      render: (_v: any, r: any) => (
        <Space size={4} wrap>
          {canRowTransition(r, 'CONFIRMED') && (
            <Button size="small" type="primary" onClick={() => { setTransitionNote(''); setTransitionTarget({ order: r, status: 'CONFIRMED' }); }}>
              确认
            </Button>
          )}
          {canRowTransition(r, 'COMPLETED') && (
            <Button size="small" type="primary" onClick={() => { setTransitionNote(''); setTransitionTarget({ order: r, status: 'COMPLETED' }); }}>
              完成
            </Button>
          )}
          {canRowTransition(r, 'CANCELLED') && (
            <Button size="small" danger onClick={() => { setTransitionNote(''); setTransitionTarget({ order: r, status: 'CANCELLED' }); }}>
              取消
            </Button>
          )}
          {canReturn && r.status === 'COMPLETED' && (
            <Button size="small" danger onClick={() => openReturn(r)}>退货</Button>
          )}
        </Space>
      ),
    },
  ];

  const returnColumns = [
    { title: '退货单号', dataIndex: 'return_no', width: 200 },
    { title: '订单号', dataIndex: 'order_no', width: 170, render: (v: string) => v || '—' },
    { title: '客户/终端', dataIndex: 'terminal', width: 140, ellipsis: true, render: (v: string) => v || '—' },
    { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' as const },
    { title: '退款金额', dataIndex: 'refund_amount', width: 110, align: 'right' as const, render: money },
    { title: '退货状态', dataIndex: 'status', width: 110, render: (v: string) => <Tag color="blue">{v || '—'}</Tag> },
    {
      title: '财务状态',
      dataIndex: 'finance_status',
      width: 120,
      render: (v: string) => <Tag color={v === 'REVERSED' ? 'green' : v === 'RECOVERED' ? 'purple' : v === 'WRITTEN_OFF' ? 'default' : 'orange'}>{v || '—'}</Tag>,
    },
    { title: '财务凭证', dataIndex: 'finance_reference', width: 160, render: (v: string) => v || '—' },
    { title: '原因', dataIndex: 'reason', ellipsis: true, render: (v: string) => v || '—' },
    { title: '创建时间', dataIndex: 'created_at', width: 170, render: time },
  ];

  const pendingOrders = orders.filter((o) => ['PENDING', 'CONFIRMED'].includes(o.status)).length;

  return (
    <div>
      <PageHeader
        title="客户与订单"
        subtitle="先查询客户与信用，再进入销售订单办理下单、确认或退货。"
        extra={<Tag color="cyan">ToB 销售闭环</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="客户总数" value={customerTotal} tone="blue" />
        <MetricCard label="订单总数" value={orderTotal} tone="violet" />
        <MetricCard label="本页待处理订单" value={pendingOrders} tone="amber" />
        <MetricCard label="退货记录" value={returns.length} tone="red" />
      </div>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <TaskTabs
          items={[
            {
              key: 'customers',
              label: '客户与信用',
              children: (
                <>
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                    <Space>
                      <Input
                        allowClear
                        prefix={<SearchOutlined />}
                        placeholder="客户编码/名称"
                        value={customerKeywordInput}
                        onChange={(e) => setCustomerKeywordInput(e.target.value)}
                        onPressEnter={searchCustomers}
                        style={{ width: 240 }}
                      />
                      <Button onClick={searchCustomers}>查询</Button>
                      <Button disabled={!customerKeyword && !customerKeywordInput}
                        onClick={() => { setCustomerKeywordInput(''); setCustomerKeyword(''); setCustomerPage(1); }}>重置</Button>
                      <Button icon={<ReloadOutlined />} onClick={refreshAll}>刷新</Button>
                    </Space>
                    {canCreateCustomer && (
                      <Button
                        type="primary"
                        icon={<PlusOutlined />}
                        onClick={() => {
                          setEditingCustomer(null);
                          setCustomerOpen(true);
                        }}
                      >
                        新增客户
                      </Button>
                    )}
                  </div>
                  <div className="filter-row" role="status">
                    {customerKeyword ? '已查询 “' + customerKeyword + '”' : '全部客户'} · {customerTotal} 条
                    {customerKeywordInput.trim() !== customerKeyword && <Tag color="orange">关键词已修改，按回车查询</Tag>}
                  </div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={customerLoading}
                    dataSource={customers}
                    scroll={{ x: 1400 }}
                    columns={customerColumns}
                    pagination={{
                      current: customerPage,
                      pageSize: customerSize,
                      total: customerTotal,
                      showSizeChanger: true,
                      showTotal: (t) => `共 ${t} 条`,
                      onChange: (p, s) => {
                        setCustomerPage(p);
                        setCustomerSize(s);
                      },
                    }}
                  />
                </>
              ),
            },
            {
              key: 'orders',
              label: '销售订单',
              children: (
                <>
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                    <Space>
                      <Select
                        allowClear
                        placeholder="订单状态"
                        style={{ width: 160 }}
                        value={orderStatusFilter}
                        onChange={(v) => {
                          setOrderPage(1);
                          setOrderStatusFilter(v);
                        }}
                        options={Object.entries(ORDER_STATUS).map(([value, s]) => ({ value, label: s.label }))}
                      />
                      <Button icon={<ReloadOutlined />} onClick={loadOrders}>刷新</Button>
                    </Space>
                    {canCreateOrder && (
                      <Button type="primary" icon={<PlusOutlined />} onClick={() => openCreateOrder()}>
                        创建订单
                      </Button>
                    )}
                  </div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={orderLoading}
                    dataSource={orders}
                    scroll={{ x: 1600 }}
                    columns={orderColumns}
                    pagination={{
                      current: orderPage,
                      pageSize: orderSize,
                      total: orderTotal,
                      showSizeChanger: true,
                      showTotal: (t) => `共 ${t} 条`,
                      onChange: (p, s) => {
                        setOrderPage(p);
                        setOrderSize(s);
                      },
                    }}
                  />
                </>
              ),
            },
            {
              key: 'returns',
              label: '退货记录',
              children: (
                <>
                  <div className="flex justify-end mb-3">
                    <Button icon={<ReloadOutlined />} onClick={loadReturns}>刷新</Button>
                  </div>
                  <Table
                    size="small"
                    rowKey="id"
                    loading={returnLoading}
                    dataSource={returns}
                    scroll={{ x: 1400 }}
                    columns={returnColumns}
                    pagination={{ pageSize: 10, showSizeChanger: false }}
                    locale={{ emptyText: '暂无退货记录' }}
                  />
                </>
              ),
            },
          ]}
        />
      </Card>

      {/* 新增/编辑客户 */}
      <Modal
        title={editingCustomer ? '编辑客户' : '新增客户'}
        open={customerOpen}
        onCancel={() => { setCustomerOpen(false); setEditingCustomer(null); }}
        onOk={saveCustomer}
        confirmLoading={customerSaving}
        destroyOnClose
      >
        <Form form={customerForm} layout="vertical" className="pt-2">
          <Form.Item name="code" label="客户编码" rules={[{ required: true, message: '请填写客户编码' }]}>
            <Input placeholder="例如 CUST-001" />
          </Form.Item>
          <Form.Item name="name" label="客户名称" rules={[{ required: true, message: '请填写客户名称' }]}>
            <Input />
          </Form.Item>
          <Form.Item name="type" label="客户类型" initialValue="TERMINAL">
            <Select options={CUSTOMER_TYPES} />
          </Form.Item>
          <Form.Item name="region" label="大区">
            <Input placeholder="例如 华东区（销售经理留空默认本大区）" />
          </Form.Item>
          <Space className="w-full" styles={{ item: { flex: 1 } }}>
            <Form.Item name="contact" label="联系人" className="flex-1">
              <Input />
            </Form.Item>
            <Form.Item name="phone" label="电话" className="flex-1">
              <Input />
            </Form.Item>
          </Space>
          <Form.Item name="paymentTermsDays" label="账期（天）">
            <InputNumber min={0} max={365} className="w-full" />
          </Form.Item>
          {canCredit && (
            <Form.Item name="creditLimit" label="信用额度（元）">
              <InputNumber min={0} precision={2} className="w-full" />
            </Form.Item>
          )}
          {editingCustomer && (
            <Form.Item name="status" label="客户状态">
              <Select
                allowClear
                options={[
                  { label: 'ACTIVE 正常', value: 'ACTIVE' },
                  { label: 'INACTIVE 停用', value: 'INACTIVE' },
                ]}
              />
            </Form.Item>
          )}
        </Form>
      </Modal>

      {/* 冻结信用 */}
      <Modal
        title="冻结客户信用"
        open={!!freezeTarget}
        onCancel={() => setFreezeTarget(null)}
        onOk={submitFreeze}
        okButtonProps={{ danger: true }}
      >
        <div className="mb-2 text-sm text-slate-600">
          客户：{freezeTarget?.name}（{freezeTarget?.code}）
        </div>
        <Input.TextArea
          rows={3}
          placeholder="冻结原因（必填）"
          value={freezeReason}
          onChange={(e) => setFreezeReason(e.target.value)}
        />
      </Modal>

      {/* 信用检查 */}
      <Modal
        title="客户信用检查"
        open={creditOpen}
        onCancel={() => setCreditOpen(false)}
        footer={<Button onClick={() => setCreditOpen(false)}>关闭</Button>}
        loading={creditLoading}
      >
        {creditData ? (
          <Descriptions column={1} size="small" bordered>
            <Descriptions.Item label="客户">{creditData.customerName}（{creditData.customerCode}）</Descriptions.Item>
            <Descriptions.Item label="信用额度">{money(creditData.creditLimit)}</Descriptions.Item>
            <Descriptions.Item label="已占用额度">{money(creditData.usedCredit)}</Descriptions.Item>
            <Descriptions.Item label="可用额度">{money(creditData.availableCredit)}</Descriptions.Item>
            <Descriptions.Item label="是否冻结">
              {creditData.frozen ? <Tag color="red">已冻结</Tag> : <Tag color="green">正常</Tag>}
              {creditData.creditHoldReason ? ` ${creditData.creditHoldReason}` : ''}
            </Descriptions.Item>
            <Descriptions.Item label="超额度">
              {creditData.overLimit ? <Tag color="red">已超额</Tag> : <Tag color="green">未超额</Tag>}
            </Descriptions.Item>
            <Descriptions.Item label="可下单">
              {creditData.canCreateOrder ? <Tag color="green">可下单</Tag> : <Tag color="red">不可下单</Tag>}
            </Descriptions.Item>
          </Descriptions>
        ) : (
          <div className="py-6 text-center text-slate-400">加载中...</div>
        )}
      </Modal>

      {/* 创建订单 */}
      <Modal
        title="创建销售订单"
        open={orderOpen}
        onCancel={() => !orderSaving && setOrderOpen(false)}
        forceRender
        okText="创建待确认订单"
        okButtonProps={{ disabled: !!customerId && (orderCredit?.customerId !== customerId || !orderCredit?.canCreateOrder) }}
        onOk={saveOrder}
        confirmLoading={orderSaving}
        width={560}
      >
        <Form form={orderForm} layout="vertical" className="pt-2">
          <Form.Item name="customerId" label="客户" rules={[{ required: true, message: '请选择客户' }]}>
            <Select showSearch filterOption={false} placeholder="输入客户名或客户编码" {...customerSearch}
              options={prefill && !customerSearch.options.some(o => o.value === prefill.id) ?
                [{ value: prefill.id, label: prefill.name + ' · ' + prefill.code }, ...customerSearch.options] : customerSearch.options} />
          </Form.Item>
          {customerId && <p role="status" className="mb-3">{orderCredit?.customerId !== customerId ? '正在核对信用…' :
            orderCredit.failed ? '信用查询失败，请重新选择客户' : orderCredit.canCreateOrder ?
              '可下单 · 可用额度 ' + money(orderCredit.availableCredit) + '，确认订单时重新核验' :
              '暂不可下单，请联系财务核对冻结状态或信用额度'}</p>}
          <Form.Item name="productId" label="在售产品" rules={[{ required: true, message: '请选择在售产品' }]}>
            <Select showSearch filterOption={false} placeholder="输入产品名或 SKU 编码" {...productSearch}
              onChange={id => { setPrice(productSearch.options.find(o => o.value === id)?.price); orderForm.setFieldValue('unitPrice', undefined); }} />
          </Form.Item>
          {price != null && <p className="mb-3">目录价 {money(price)}</p>}
          <Space className="w-full" styles={{ item: { flex: 1 } }}>
            <Form.Item name="quantity" label="数量" rules={[{ required: true, message: '请填写数量' }]} className="flex-1">
              <InputNumber min={1} precision={0} className="w-full" />
            </Form.Item>
            <Form.Item name="unitPrice" label="单价（留空取目录价）" className="flex-1">
              <InputNumber min={0} precision={2} className="w-full" />
            </Form.Item>
          </Space>
          <Space className="w-full" styles={{ item: { flex: 1 } }}>
            <Form.Item name="orderNo" label="订单号（可选）" className="flex-1">
              <Input placeholder="留空自动生成" />
            </Form.Item>
          </Space>
          {role !== 'SALES_REP' && <details>
            <summary>代他人建单（默认本人及所属大区）</summary>
            <Form.Item name="repId" label="销售代表 ID（可选）"><InputNumber min={1} className="w-full" /></Form.Item>
            {role !== 'SALES_MANAGER' && <Form.Item name="regionId" label="大区 ID（可选）"><InputNumber min={1} className="w-full" /></Form.Item>}
          </details>}
          <p>创建后到「销售订单」核对待确认单，本步不会出库。</p>
          <div className="text-xs text-slate-500 break-all">防重复提交编号：{idempotencyKey}</div>
        </Form>
      </Modal>

      {/* 状态流转 */}
      <Modal
        title={
          transitionTarget?.status === 'CONFIRMED'
            ? '确认订单'
            : transitionTarget?.status === 'COMPLETED'
              ? '完成订单'
              : '取消订单'
        }
        open={!!transitionTarget}
        onCancel={() => setTransitionTarget(null)}
        onOk={submitTransition}
        confirmLoading={transitionSaving}
        okButtonProps={{ danger: transitionTarget?.status === 'CANCELLED' }}
      >
        <div className="mb-2 text-sm text-slate-600">
          订单：{transitionTarget?.order?.order_no}，操作：
          {transitionTarget?.status === 'CONFIRMED'
            ? '确认（校验信用/库存）'
            : transitionTarget?.status === 'COMPLETED'
              ? '完成（联动开票与出库）'
              : '取消'}
        </div>
        <Input.TextArea
          rows={2}
          placeholder="流转备注（可选）"
          value={transitionNote}
          onChange={(e) => setTransitionNote(e.target.value)}
        />
      </Modal>

      {/* 退货 */}
      <Modal
        title="订单退货"
        open={!!returnTarget}
        onCancel={() => setReturnTarget(null)}
        onOk={submitReturn}
        confirmLoading={returnSaving}
        okButtonProps={{ danger: true }}
      >
        <div className="mb-2 text-sm text-slate-600">
          订单：{returnTarget?.order_no}，数量上限：{returnTarget?.quantity}
        </div>
        <Form form={returnForm} layout="vertical">
          <Form.Item name="quantity" label="退货数量" rules={[{ required: true, message: '请填写退货数量' }]}>
            <InputNumber min={1} max={returnTarget?.quantity || 1} precision={0} className="w-full" />
          </Form.Item>
          <Form.Item name="reason" label="退货原因" rules={[{ required: true, message: '请填写退货原因' }]}>
            <Input.TextArea rows={3} />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}
