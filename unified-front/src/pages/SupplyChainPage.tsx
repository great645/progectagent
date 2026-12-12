import { useCallback, useEffect, useState } from 'react';
import { App, Alert, Button, Card, Col, Descriptions, Input, Progress, Row, Space, Table, Tabs, Tag } from 'antd';
import { SearchOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { supplyApi } from '@/api/supplyApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

const ALERT_STATUS: Record<string, { color: string; label: string }> = {
  OPEN: { color: 'red', label: '待处理' },
  CLOSED: { color: 'green', label: '已关闭' },
};

export default function SupplyChainPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [orderId, setOrderId] = useState<number>(1471);
  const [allocating, setAllocating] = useState(false);
  const [batchNo, setBatchNo] = useState('B20260101');
  const [trace, setTrace] = useState<any>(null);
  const [traceLoading, setTraceLoading] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    supplyApi.overview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('供应链数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  const loadTrace = useCallback((batch: string) => {
    if (!batch.trim()) return;
    setTraceLoading(true);
    supplyApi.trace(batch.trim())
      .then((res) => setTrace(res.data.data))
      .catch(() => message.error('质量追溯加载失败'))
      .finally(() => setTraceLoading(false));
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
    } catch {
      message.error('FEFO 出库失败');
    } finally {
      setAllocating(false);
    }
  };

  const ack = async (id: number) => {
    try {
      await supplyApi.acknowledgeAlert(id);
      message.success('预警已关闭');
      load();
    } catch {
      message.error('关闭预警失败');
    }
  };

  const counts = data?.counts || {};

  return (
    <div>
      <PageHeader
        title="供应链协同"
        subtitle="覆盖上游原材料、供应商、入库验收、生产报工、出库、质量追溯与库存预警"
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
        <div className="flex flex-wrap items-center gap-2 mb-3">
          <span className="text-sm text-slate-600">FEFO 出库演示：销售订单</span>
          <Input value={orderId} onChange={(e) => setOrderId(Number(e.target.value || 1))} style={{ width: 110 }} />
          <Button type="primary" icon={<ThunderboltOutlined />} loading={allocating} onClick={allocate}>
            按最早效期分配
          </Button>
          <span className="text-xs text-slate-400">仅统计合格、未过期、可用库存；一个出库单固定一个仓库。</span>
        </div>

        <Tabs
          items={[
            {
              key: 'inventory',
              label: '库存批次',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  loading={loading}
                  dataSource={data?.inventory || []}
                  pagination={{ pageSize: 8, showSizeChanger: false }}
                  columns={[
                    { title: '产品', dataIndex: 'product_name', ellipsis: true },
                    { title: '仓库', dataIndex: 'warehouse_name', width: 110 },
                    { title: '批号', dataIndex: 'batch_no', width: 120 },
                    { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                    { title: '成本', dataIndex: 'unit_cost', width: 80, align: 'right', render: money },
                    { title: '效期', dataIndex: 'expiry_date', width: 110 },
                    { title: '温区', dataIndex: 'zone_type', width: 90, render: (v: string) => <Tag>{v || 'NORMAL'}</Tag> },
                    { title: '质量状态', dataIndex: 'quality_status', width: 100, render: (v: string) => <Tag color={v === 'AVAILABLE' ? 'green' : 'orange'}>{v}</Tag> },
                    { title: '效期状态', dataIndex: 'expiry_state', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'NEAR_EXPIRY' ? 'orange' : 'green'}>{v}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'materials',
              label: '原料与入库',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="report-section-title">原料主数据</div>
                    <Table
                      className="mt-2"
                      size="small"
                      rowKey="id"
                      dataSource={data?.materials || []}
                      pagination={false}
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
                    <Table
                      className="mt-2"
                      size="small"
                      rowKey="id"
                      dataSource={data?.inboundReceipts || []}
                      pagination={false}
                      columns={[
                        { title: '入库单', dataIndex: 'receipt_no', width: 140 },
                        { title: '供应商', dataIndex: 'supplier_name', ellipsis: true },
                        { title: '数量', dataIndex: 'total_qty', width: 80, align: 'right' },
                        { title: '质量', dataIndex: 'quality_status', width: 100, render: (v: string) => <Tag color={v === 'RELEASED' ? 'green' : 'orange'}>{v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'production',
              label: '生产报工',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="report-section-title">生产工单</div>
                    <Table
                      className="mt-2"
                      size="small"
                      rowKey="id"
                      dataSource={data?.productionOrders || []}
                      pagination={false}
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
                    <Table
                      className="mt-2"
                      size="small"
                      rowKey="id"
                      dataSource={data?.productionReports || []}
                      pagination={false}
                      columns={[
                        { title: '生产批号', dataIndex: 'batch_no', width: 120 },
                        { title: '物料批', dataIndex: 'material_batch_no', width: 140 },
                        { title: '报工数量', dataIndex: 'report_qty', width: 90, align: 'right' },
                        { title: '质量', dataIndex: 'quality_status', width: 90, render: (v: string) => <Tag color={v === 'RELEASED' ? 'green' : 'orange'}>{v}</Tag> },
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
                    <Input
                      value={batchNo}
                      onChange={(e) => setBatchNo(e.target.value)}
                      placeholder="输入生产批号，如 B20260101"
                      style={{ width: 300 }}
                      onPressEnter={() => loadTrace(batchNo)}
                    />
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
                          {(trace.inspections || []).map((x: any) => <Tag key={x.id} color={x.result === 'PASS' ? 'green' : 'orange'}>{x.inspection_no} · {x.result}</Tag>)}
                        </Descriptions.Item>
                      </Descriptions>
                      <Row gutter={[14, 14]} className="mt-3">
                        <Col span={12}>
                          <div className="report-section-title">成品去向</div>
                          <Table
                            className="mt-2"
                            size="small"
                            rowKey="batch_no"
                            dataSource={trace.outbounds || []}
                            pagination={false}
                            columns={[
                              { title: '出库单', dataIndex: 'delivery_no', width: 140 },
                              { title: '销售订单', dataIndex: 'sales_order_no', width: 140 },
                              { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                            ]}
                          />
                        </Col>
                        <Col span={12}>
                          <div className="report-section-title">追溯链路</div>
                          <Table
                            className="mt-2"
                            size="small"
                            rowKey="id"
                            dataSource={trace.trace || []}
                            pagination={false}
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
              key: 'alerts',
              label: '库存预警',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.inventoryAlerts || []}
                  pagination={false}
                  columns={[
                    { title: '预警单', dataIndex: 'alert_no', width: 140 },
                    { title: '类型', dataIndex: 'alert_type', width: 170 },
                    { title: '严重度', dataIndex: 'severity', width: 90, render: (v: string) => <Tag color={v === 'HIGH' ? 'red' : 'orange'}>{v}</Tag> },
                    { title: '对象', width: 200, render: (_v, r: any) => r.product_name || r.material_name || r.batch_no || '—' },
                    { title: '说明', dataIndex: 'message' },
                    { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={ALERT_STATUS[v]?.color}>{ALERT_STATUS[v]?.label || v}</Tag> },
                    { title: '操作', width: 80, render: (_v, r: any) => r.status === 'OPEN' ? <Button size="small" onClick={() => ack(r.id)}>关闭</Button> : null },
                  ]}
                />
              ),
            },
            {
              key: 'qualification',
              label: '首营资质',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.qualifications || []}
                  pagination={false}
                  columns={[
                    { title: '供应商', dataIndex: 'supplier_name' },
                    { title: '证照类型', dataIndex: 'license_type', width: 140 },
                    { title: '证号', dataIndex: 'license_no', width: 150 },
                    { title: '效期', dataIndex: 'expiry_date', width: 110 },
                    { title: '状态', dataIndex: 'derived_status', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'EXPIRING' ? 'orange' : 'green'}>{v}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'purchase',
              label: '采购订单',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.purchaseOrders || []}
                  pagination={{ pageSize: 8 }}
                  columns={[
                    { title: '采购单', dataIndex: 'po_no', width: 130 },
                    { title: '供应商', dataIndex: 'supplier_name' },
                    { title: '产品', dataIndex: 'product_name' },
                    { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                    { title: '已收', dataIndex: 'received_qty', width: 80, align: 'right' },
                    { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag>{v}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'replenishment',
              label: '补货建议',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.replenishment || []}
                  pagination={false}
                  columns={[
                    { title: '产品', dataIndex: 'product_name' },
                    { title: '仓库', dataIndex: 'warehouse_name', width: 120 },
                    { title: '当前库存', dataIndex: 'current_qty', width: 100, align: 'right' },
                    { title: '建议补货', dataIndex: 'suggested_qty', width: 100, align: 'right' },
                    { title: '依据', dataIndex: 'basis' },
                  ]}
                />
              ),
            },
            {
              key: 'recall',
              label: '召回任务',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.recalls || []}
                  pagination={false}
                  columns={[
                    { title: '召回单', dataIndex: 'recall_no', width: 150 },
                    { title: '产品', dataIndex: 'product_name' },
                    { title: '批号', dataIndex: 'batch_no', width: 130 },
                    { title: '原因', dataIndex: 'reason' },
                    { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color="orange">{v}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'eval',
              label: '供应商绩效',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.supplierEvals || []}
                  pagination={false}
                  columns={[
                    { title: '供应商', dataIndex: 'supplier_name' },
                    { title: 'OTD', dataIndex: 'otd_rate', width: 80, align: 'right' },
                    { title: 'OTIF', dataIndex: 'otif_rate', width: 80, align: 'right' },
                    { title: '质量合格', dataIndex: 'quality_pass_rate', width: 100, align: 'right' },
                    { title: '评分', dataIndex: 'score', width: 80, align: 'right' },
                    { title: '等级', dataIndex: 'grade', width: 70, render: (v: string) => <Tag color={v === 'A' ? 'green' : v === 'B' ? 'blue' : 'orange'}>{v}</Tag> },
                  ]}
                />
              ),
            },
          ]}
        />
      </Card>
    </div>
  );
}
