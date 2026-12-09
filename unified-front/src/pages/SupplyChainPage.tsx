import { useCallback, useEffect, useState } from 'react';
import { App, Button, Card, Col, InputNumber, Row, Table, Tabs, Tag } from 'antd';
import { ThunderboltOutlined } from '@ant-design/icons';
import { supplyApi } from '@/api/supplyApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export default function SupplyChainPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [orderId, setOrderId] = useState<number>(1471);
  const [allocating, setAllocating] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    supplyApi.overview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('供应链数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const allocate = async () => {
    setAllocating(true);
    try {
      const res = await supplyApi.allocateFefo(orderId);
      const d = res.data.data;
      if (d.error) message.warning(`${d.error}：需要 ${d.need}，可用 ${d.available}`);
      else message.success(d.alreadyAllocated ? `订单 ${d.orderNo || orderId} 已有出库单 ${d.deliveryNo}` : `已生成出库单 ${d.deliveryNo}`);
      load();
    } catch {
      message.error('FEFO 出库失败');
    } finally {
      setAllocating(false);
    }
  };

  return (
    <div>
      <PageHeader
        title="供应链协同"
        subtitle="供应商首营、采购收货、批次效期、FEFO 出库、近效期、补货与召回"
        extra={<Tag color="blue">GSP 约束</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={4}><MetricCard label="库存价值" value={money(data?.inventoryValue)} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="近效期批次" value={data?.nearExpiryCount ?? 0} tone="amber" /></Col>
        <Col xs={12} lg={4}><MetricCard label="低库存产品" value={data?.lowStockCount ?? 0} tone="red" /></Col>
        <Col xs={12} lg={4}><MetricCard label="未结采购单" value={data?.openPoCount ?? 0} tone="violet" /></Col>
        <Col xs={12} lg={4}><MetricCard label="过期资质" value={data?.expiredQualificationCount ?? 0} tone="red" /></Col>
        <Col xs={12} lg={4}><MetricCard label="供应商均分" value={Number(data?.supplierAvgScore || 0).toFixed(1)} tone="green" /></Col>
      </Row>

      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <div className="flex flex-wrap items-center gap-2 mb-3">
          <span className="text-sm text-slate-600">FEFO 出库演示：销售订单</span>
          <InputNumber min={1} value={orderId} onChange={(v) => setOrderId(Number(v || 1))} />
          <Button type="primary" icon={<ThunderboltOutlined />} loading={allocating} onClick={allocate}>
            按最早效期分配
          </Button>
          <span className="text-xs text-slate-400">跳过 FEFO 需审批（P1）；P0 验证最早效期优先与库存扣减。</span>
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
                    { title: '效期状态', dataIndex: 'expiry_state', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'NEAR_EXPIRY' ? 'orange' : v === 'EXPIRING' ? 'gold' : 'green'}>{v}</Tag> },
                    { title: '库存价值', dataIndex: 'stock_value', width: 110, align: 'right', render: money },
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
                    { title: '收货状态', dataIndex: 'grn_status', width: 100 },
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
                    { title: '状态', dataIndex: 'status', width: 100 },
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
                    { title: '影响客户', dataIndex: 'affected_customers', width: 100, align: 'right' },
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
