import { useCallback, useEffect, useState } from 'react';
import { App, Alert, Button, Card, Col, Descriptions, Input, Progress, Row, Space, Table, Tabs, Tag } from 'antd';
import { SearchOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { supplyApi } from '@/api/supplyApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const ZONE_LABEL: Record<string, string> = { NORMAL: '常温', COLD: '冷藏', NEAR_EXPIRY: '近效期区' };
const QUALITY_LABEL: Record<string, string> = { AVAILABLE: '可用', NEAR_EXPIRY: '近效期', HOLD: '隔离', QUARANTINE: '待检' };
const EXPIRY_LABEL: Record<string, string> = { EXPIRED: '已过期', NEAR_EXPIRY: '近效期', EXPIRING: '临期', OK: '正常' };
const ALERT_TYPE: Record<string, string> = { NEAR_EXPIRY: '近效期', QUALITY_HOLD: '质量隔离', LOW_STOCK: '低库存', EXPIRED_QUALIFICATION: '资质过期' };
const ALERT_STATUS: Record<string, string> = { OPEN: '待处理', CLOSED: '已关闭' };

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export type SupplyMode = 'inventory' | 'procurement' | 'production' | 'planning';

const MODE_META: Record<SupplyMode, { title: string; subtitle: string; tabs: string[] }> = {
  inventory: {
    title: '库存与效期',
    subtitle: '库存批次、可用/锁定库存、效期与质量状态、FEFO 出库及库存预警',
    tabs: ['stock'],
  },
  procurement: {
    title: '采购与验收',
    subtitle: '原料主数据、采购订单、入库验收、供应商首营资质与供应商绩效',
    tabs: ['materials', 'suppliers'],
  },
  production: {
    title: '生产与质量',
    subtitle: '生产工单、报工记录、质量检验与批次正反向追溯',
    tabs: ['production', 'trace'],
  },
  planning: {
    title: '计划与召回',
    subtitle: '补货建议、召回任务与受影响批次/客户处置',
    tabs: ['planning'],
  },
};

export default function SupplyChainPage({ mode = 'inventory' }: { mode?: SupplyMode }) {
  const { message } = App.useApp();
  const meta = MODE_META[mode] || MODE_META.inventory;
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [orderId, setOrderId] = useState(1471);
  const [allocating, setAllocating] = useState(false);
  const [batchNo, setBatchNo] = useState('B20260101');
  const [trace, setTrace] = useState<any>(null);
  const [traceLoading, setTraceLoading] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    supplyApi.overview().then((res) => setData(res.data.data))
      .catch(() => message.error('供应链数据加载失败')).finally(() => setLoading(false));
  }, [message]);

  const loadTrace = useCallback((batch: string) => {
    if (!batch.trim()) return;
    setTraceLoading(true);
    supplyApi.trace(batch.trim()).then((res) => setTrace(res.data.data))
      .catch(() => message.error('质量追溯加载失败')).finally(() => setTraceLoading(false));
  }, [message]);

  useEffect(() => { load(); loadTrace('B20260101'); }, [load, loadTrace]);

  const allocate = async () => {
    setAllocating(true);
    try {
      const res = await supplyApi.allocateFefo(orderId);
      const d = res.data.data;
      if (d.error) message.warning(`${d.error}：需要 ${d.need}，可用 ${d.available}`);
      else message.success(d.alreadyAllocated ? `订单已有出库单 ${d.deliveryNo}` : `已生成出库单 ${d.deliveryNo}`);
      load();
    } catch { message.error('FEFO 出库失败'); } finally { setAllocating(false); }
  };

  const ack = async (id: number) => {
    try { await supplyApi.acknowledgeAlert(id); message.success('预警已关闭'); load(); }
    catch { message.error('关闭预警失败'); }
  };

  const counts = data?.counts || {};

  return (
    <div>
      <PageHeader
        title={meta.title}
        subtitle={meta.subtitle}
        extra={<Tag color="blue">GMP / GSP 约束</Tag>}
      />

      <div className="report-page-kpis">
        <MetricCard label="库存价值" value={money(data?.inventoryValue)} tone="green" />
        <MetricCard label="原料品种" value={counts.materials ?? 0} hint="原料药/辅料/包材" />
        <MetricCard label="入库验收" value={counts.receipts ?? 0} tone="blue" />
        <MetricCard label="生产报工" value={counts.reports ?? 0} hint={`工单 ${counts.productionOrders ?? 0}`} tone="violet" />
        <MetricCard label="近效期批次" value={data?.nearExpiryCount ?? 0} tone="amber" />
        <MetricCard label="库存预警" value={counts.openAlerts ?? 0} tone="red" hint="待处理" />
        <MetricCard label="未结采购单" value={data?.openPoCount ?? 0} tone="amber" />
        <MetricCard label="质量追溯批次" value={counts.traceBatches ?? 0} tone="green" />
      </div>

      <Card className="!mt-4" styles={{ body: { padding: 14 } }}>
        {mode === 'inventory' && <div className="flex flex-wrap items-center gap-2 mb-3">
          <span className="text-sm text-slate-600">FEFO 出库演示：销售订单</span>
          <Input value={orderId} onChange={(e) => setOrderId(Number(e.target.value || 1))} style={{ width: 110 }} />
          <Button type="primary" icon={<ThunderboltOutlined />} loading={allocating} onClick={allocate}>按最早效期分配</Button>
          <span className="text-xs text-slate-400">仅统计合格、未过期、可用库存；一个出库单固定一个仓库。</span>
        </div>}

        <Tabs
          items={[
            {
              key: 'stock',
              label: '库存与预警',
              children: (
                <>
                  <div className="report-section-title">库存批次</div>
                  <Table
                    className="mt-2" size="small" rowKey="id" loading={loading}
                    dataSource={data?.inventory || []} pagination={{ pageSize: 8, showSizeChanger: false }}
                    columns={[
                      { title: '产品', dataIndex: 'product_name', ellipsis: true },
                      { title: '仓库', dataIndex: 'warehouse_name', width: 110 },
                      { title: '批号', dataIndex: 'batch_no', width: 120 },
                      { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                      { title: '成本', dataIndex: 'unit_cost', width: 80, align: 'right', render: money },
                      { title: '效期', dataIndex: 'expiry_date', width: 110 },
                      { title: '温区', dataIndex: 'zone_type', width: 90, render: (v: string) => <Tag>{ZONE_LABEL[v] || v || '常温'}</Tag> },
                      { title: '质量状态', dataIndex: 'quality_status', width: 100, render: (v: string) => <Tag color={v === 'AVAILABLE' ? 'green' : 'orange'}>{QUALITY_LABEL[v] || v}</Tag> },
                      { title: '效期状态', dataIndex: 'expiry_state', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'NEAR_EXPIRY' ? 'orange' : 'green'}>{EXPIRY_LABEL[v] || v}</Tag> },
                    ]}
                  />
                  <div className="report-section-title mt-4">库存预警</div>
                  <Table
                    className="mt-2" size="small" rowKey="id"
                    dataSource={data?.inventoryAlerts || []} pagination={false}
                    columns={[
                      { title: '预警单', dataIndex: 'alert_no', width: 140 },
                      { title: '类型', dataIndex: 'alert_type', width: 110, render: (v: string) => <Tag>{ALERT_TYPE[v] || v}</Tag> },
                      { title: '严重度', dataIndex: 'severity', width: 90, render: (v: string) => <Tag color={v === 'HIGH' ? 'red' : 'orange'}>{v === 'HIGH' ? '高' : v === 'MEDIUM' ? '中' : '低'}</Tag> },
                      { title: '对象', width: 180, render: (_v, r: any) => r.product_name || r.material_name || r.batch_no || '—' },
                      { title: '说明', dataIndex: 'message' },
                      { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'OPEN' ? 'red' : 'green'}>{ALERT_STATUS[v] || v}</Tag> },
                      { title: '操作', width: 80, render: (_v, r: any) => r.status === 'OPEN' ? <Button size="small" onClick={() => ack(r.id)}>关闭</Button> : null },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'materials',
              label: '原料与入库',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="report-section-title">原料主数据</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.materials || []} pagination={false}
                      columns={[
                        { title: '编码', dataIndex: 'code', width: 90 },
                        { title: '原料', dataIndex: 'name', ellipsis: true },
                        { title: '类别', dataIndex: 'category', width: 90 },
                        { title: '安全库存', dataIndex: 'safety_stock', width: 90, align: 'right' },
                        { title: '入库量', dataIndex: 'inbound_qty', width: 80, align: 'right' },
                      ]}
                    />
                  </Col>
                  <Col span={12}>
                    <div className="report-section-title">入库验收单</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.inboundReceipts || []} pagination={false}
                      columns={[
                        { title: '入库单', dataIndex: 'receipt_no', width: 140 },
                        { title: '供应商', dataIndex: 'supplier_name', ellipsis: true },
                        { title: '数量', dataIndex: 'total_qty', width: 80, align: 'right' },
                        { title: '质量', dataIndex: 'quality_status', width: 100, render: (v: string) => <Tag color={v === 'RELEASED' ? 'green' : 'orange'}>{v === 'RELEASED' ? '已放行' : v === 'QUARANTINE' ? '待检' : v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'production',
              label: '生产与报工',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="report-section-title">生产工单</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.productionOrders || []} pagination={false}
                      columns={[
                        { title: '工单', dataIndex: 'order_no', width: 130 },
                        { title: '产品', dataIndex: 'product_name', ellipsis: true },
                        { title: '计划/报工', width: 120, render: (_v, r: any) => `${r.reported_qty}/${r.planned_qty}` },
                        { title: '进度', width: 100, render: (_v, r: any) => <Progress size="small" percent={Number(r.progress || 0)} /> },
                      ]}
                    />
                  </Col>
                  <Col span={12}>
                    <div className="report-section-title">生产报工记录</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.productionReports || []} pagination={false}
                      columns={[
                        { title: '生产批号', dataIndex: 'batch_no', width: 120 },
                        { title: '物料批', dataIndex: 'material_batch_no', width: 140 },
                        { title: '报工数量', dataIndex: 'report_qty', width: 90, align: 'right' },
                        { title: '质量', dataIndex: 'quality_status', width: 90, render: (v: string) => <Tag color={v === 'RELEASED' ? 'green' : 'orange'}>{v === 'RELEASED' ? '已放行' : v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'trace',
              label: '质量追溯',
              children: (
                <div>
                  <Space className="mb-3">
                    <Input value={batchNo} onChange={(e) => setBatchNo(e.target.value)} placeholder="输入生产批号，如 B20260101" style={{ width: 300 }} onPressEnter={() => loadTrace(batchNo)} />
                    <Button icon={<SearchOutlined />} loading={traceLoading} onClick={() => loadTrace(batchNo)}>追溯</Button>
                  </Space>
                  {!trace?.found ? (
                    <Alert type="warning" showIcon message="未找到该批次的追溯记录" description="请确认批号，或检查生产报工、入库验收和出库记录。" />
                  ) : (
                    <>
                      <Descriptions size="small" column={3} bordered>
                        <Descriptions.Item label="批号">{trace.batchNo}</Descriptions.Item>
                        <Descriptions.Item label="生产工单">{trace.productionReports?.[0]?.order_no || '—'}</Descriptions.Item>
                        <Descriptions.Item label="物料批">{trace.productionReports?.[0]?.material_batch_no || '—'}</Descriptions.Item>
                        <Descriptions.Item label="质量检验" span={3}>
                          {(trace.inspections || []).map((x: any) => <Tag key={x.id} color={x.result === 'PASS' ? 'green' : 'orange'}>{x.inspection_no} · {x.result === 'PASS' ? '合格' : x.result === 'HOLD' ? '待定' : x.result}</Tag>)}
                        </Descriptions.Item>
                      </Descriptions>
                      <Row gutter={[14, 14]} className="mt-3">
                        <Col span={12}>
                          <div className="report-section-title">成品去向</div>
                          <Table className="mt-2" size="small" rowKey="batch_no" dataSource={trace.outbounds || []} pagination={false}
                            columns={[
                              { title: '出库单', dataIndex: 'delivery_no', width: 140 },
                              { title: '销售订单', dataIndex: 'sales_order_no', width: 140 },
                              { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                            ]}
                          />
                        </Col>
                        <Col span={12}>
                          <div className="report-section-title">追溯链路</div>
                          <Table className="mt-2" size="small" rowKey="id" dataSource={trace.trace || []} pagination={false}
                            columns={[
                              { title: '销售订单', dataIndex: 'sales_order_no', width: 140 },
                              { title: '终端', dataIndex: 'terminal' },
                              { title: '出库单', dataIndex: 'delivery_no', width: 140 },
                            ]}
                          />
                        </Col>
                      </Row>
                    </>
                  )}
                </div>
              ),
            },
            {
              key: 'suppliers',
              label: '采购与供应商',
              children: (
                <>
                  <div className="report-section-title">采购订单</div>
                  <Table className="mt-2" size="small" rowKey="id" dataSource={data?.purchaseOrders || []} pagination={{ pageSize: 6 }}
                    columns={[
                      { title: '采购单', dataIndex: 'po_no', width: 130 },
                      { title: '供应商', dataIndex: 'supplier_name' },
                      { title: '产品', dataIndex: 'product_name' },
                      { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                      { title: '已收', dataIndex: 'received_qty', width: 80, align: 'right' },
                      { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag>{v}</Tag> },
                    ]}
                  />
                  <Row gutter={[14, 14]} className="mt-4">
                    <Col span={14}>
                      <div className="report-section-title">首营资质</div>
                      <Table className="mt-2" size="small" rowKey="id" dataSource={data?.qualifications || []} pagination={false}
                        columns={[
                          { title: '供应商', dataIndex: 'supplier_name' },
                          { title: '证照类型', dataIndex: 'license_type', width: 140 },
                          { title: '效期', dataIndex: 'expiry_date', width: 110 },
                          { title: '状态', dataIndex: 'derived_status', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'EXPIRING' ? 'orange' : 'green'}>{v === 'EXPIRED' ? '已过期' : v === 'EXPIRING' ? '临期' : '有效'}</Tag> },
                        ]}
                      />
                    </Col>
                    <Col span={10}>
                      <div className="report-section-title">供应商绩效</div>
                      <Table className="mt-2" size="small" rowKey="id" dataSource={data?.supplierEvals || []} pagination={false}
                        columns={[
                          { title: '供应商', dataIndex: 'supplier_name' },
                          { title: '评分', dataIndex: 'score', width: 70, align: 'right' },
                          { title: '等级', dataIndex: 'grade', width: 70, render: (v: string) => <Tag color={v === 'A' ? 'green' : v === 'B' ? 'blue' : 'orange'}>{v}</Tag> },
                        ]}
                      />
                    </Col>
                  </Row>
                </>
              ),
            },
            {
              key: 'planning',
              label: '补货与召回',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="report-section-title">补货建议</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.replenishment || []} pagination={false}
                      columns={[
                        { title: '产品', dataIndex: 'product_name' },
                        { title: '当前库存', dataIndex: 'current_qty', width: 100, align: 'right' },
                        { title: '建议补货', dataIndex: 'suggested_qty', width: 100, align: 'right' },
                      ]}
                    />
                  </Col>
                  <Col span={12}>
                    <div className="report-section-title">召回任务</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.recalls || []} pagination={false}
                      columns={[
                        { title: '召回单', dataIndex: 'recall_no', width: 140 },
                        { title: '产品', dataIndex: 'product_name' },
                        { title: '批号', dataIndex: 'batch_no', width: 120 },
                        { title: '状态', dataIndex: 'status', width: 80, render: (v: string) => <Tag color="orange">{v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
          ].filter((t) => meta.tabs.includes(t.key))}
        />
      </Card>
    </div>
  );
}
