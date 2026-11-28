import { useEffect, useState } from 'react';
import { App, Col, Row, Spin, Table, Tag } from 'antd';
import { enterpriseApi } from '@/api/enterpriseApi';
import EChartsRenderer from '@/components/EChartsRenderer';
import { MetricCard, PageHeader, Panel, money, percent } from '@/components/enterprise/EnterpriseUI';

export default function SupplyChainDashboardPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    enterpriseApi.supplyOverview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('供应链中心加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;
  if (!data) return null;

  const m = data.metrics || {};
  const warehouse = data.warehouseDistribution || [];
  const expiry = data.expiryBuckets || [];

  return (
    <div>
      <PageHeader
        title="供应链中心"
        subtitle="华康制药 · 库存、批次效期、采购订单与供应商绩效"
        extra={<Tag color="green">供应链视角</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={24} sm={12} lg={6}><MetricCard label="库存价值" value={money(m.inventoryValue)} hint="按批次成本汇总" tone="green" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="近效期批次" value={`${m.nearExpiryCount ?? 0} 批`} hint={`价值 ${money(m.nearExpiryValue)}`} tone="amber" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="低库存药品" value={`${m.lowStockCount ?? 0} 个`} hint="低于 3000 支/盒" tone="red" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="在途采购 / 供应商评分" value={`${m.openPurchaseOrders ?? 0} 单 / ${m.supplierRating ?? '-'}`} hint="未完成采购订单" tone="violet" /></Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={12}>
          <Panel title="仓库库存价值">
            <EChartsRenderer
              height={300}
              option={{
                tooltip: { trigger: 'item' },
                series: [{
                  type: 'pie', radius: ['42%', '68%'],
                  data: warehouse.map((x: any) => ({ name: x.warehouse, value: x.value })),
                }],
              }}
            />
          </Panel>
        </Col>
        <Col xs={24} lg={12}>
          <Panel title="效期分布">
            <EChartsRenderer
              height={300}
              option={{
                tooltip: { trigger: 'axis' },
                xAxis: { type: 'category', data: expiry.map((x: any) => x.bucket) },
                yAxis: { type: 'value' },
                series: [{ type: 'bar', data: expiry.map((x: any) => x.value), itemStyle: { color: '#F59E0B' } }],
              }}
            />
          </Panel>
        </Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={10}>
          <Panel title="低库存预警" extra={<Tag color="red">补货</Tag>}>
            <Table
              size="small"
              rowKey="drugId"
              pagination={false}
              dataSource={data.lowStock || []}
              columns={[
                { title: '药品', dataIndex: 'drugName', ellipsis: true },
                { title: '可用库存', dataIndex: 'quantity', width: 100 },
                { title: '安全线', dataIndex: 'threshold', width: 90 },
              ]}
            />
          </Panel>
        </Col>
        <Col xs={24} lg={14}>
          <Panel title="最近采购订单">
            <Table
              size="small"
              rowKey="poNo"
              pagination={false}
              dataSource={data.recentPurchaseOrders || []}
              columns={[
                { title: '采购单', dataIndex: 'poNo', width: 130 },
                { title: '供应商', dataIndex: 'supplier', ellipsis: true },
                { title: '药品', dataIndex: 'drugName', ellipsis: true },
                { title: '数量', dataIndex: 'quantity', width: 80 },
                { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'RECEIVED' ? 'green' : v === 'PARTIAL' ? 'orange' : 'blue'}>{v}</Tag> },
              ]}
            />
          </Panel>
        </Col>
      </Row>

      <Panel title="供应商绩效" className="mt-4">
        <Table
          size="small"
          rowKey="name"
          pagination={false}
          dataSource={data.suppliers || []}
          columns={[
            { title: '供应商', dataIndex: 'name' },
            { title: '类型', dataIndex: 'type', width: 130 },
            { title: '评分', dataIndex: 'rating', width: 100, render: (v: any) => <Tag color="green">{v ?? '-'}</Tag> },
            { title: '状态', dataIndex: 'status', width: 100 },
          ]}
        />
      </Panel>
    </div>
  );
}
