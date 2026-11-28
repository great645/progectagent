import { useEffect, useState } from 'react';
import { App, Col, Row, Spin, Table, Tag } from 'antd';
import { enterpriseApi } from '@/api/enterpriseApi';
import EChartsRenderer from '@/components/EChartsRenderer';
import { MetricCard, PageHeader, Panel, money, percent } from '@/components/enterprise/EnterpriseUI';

export default function SalesDashboardPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    enterpriseApi.salesOverview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('销售中心加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;
  if (!data) return null;

  const m = data.metrics || {};
  const trend = data.trend || [];
  const regions = data.regionDistribution || [];
  const products = data.topProducts || [];

  return (
    <div>
      <PageHeader
        title="销售中心"
        subtitle="华康制药 · 药品销售、医院/经销商、目标达成与产品结构"
        extra={<Tag color="cyan">{data.scope || '销售视角'}</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={24} sm={12} lg={6}><MetricCard label="销售额" value={money(m.sales)} hint="2026-01-01 ~ 2026-05-31" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="订单量 / 客单价" value={`${m.orders ?? 0} / ${money(m.avgOrderValue)}`} hint="完成订单" tone="green" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="毛利率 / 退货率" value={`${percent(m.grossMargin)} / ${percent(m.refundRate)}`} hint="退货率按已完成+退货" tone="violet" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="目标达成率" value={m.achievement == null ? '—' : percent(m.achievement)} hint={`目标 ${money(m.target)}`} tone={Number(m.achievement) < 90 ? 'red' : 'green'} /></Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={15}>
          <Panel title="月度销售趋势">
            <EChartsRenderer
              height={320}
              option={{
                tooltip: { trigger: 'axis' },
                xAxis: { type: 'category', data: trend.map((x: any) => x.month) },
                yAxis: { type: 'value' },
                series: [{
                  type: 'line', smooth: true, areaStyle: { opacity: 0.12 },
                  data: trend.map((x: any) => x.amount),
                }],
              }}
            />
          </Panel>
        </Col>
        <Col xs={24} lg={9}>
          <Panel title="大区销售分布">
            <EChartsRenderer
              height={320}
              option={{
                tooltip: { trigger: 'axis' },
                xAxis: { type: 'value' },
                yAxis: { type: 'category', data: regions.map((x: any) => x.region) },
                series: [{ type: 'bar', data: regions.map((x: any) => x.amount), itemStyle: { color: '#06B6D4' } }],
              }}
            />
          </Panel>
        </Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={12}>
          <Panel title="Top 产品">
            <EChartsRenderer
              height={300}
              option={{
                tooltip: { trigger: 'axis' },
                xAxis: { type: 'category', data: products.map((x: any) => x.name), axisLabel: { rotate: 25 } },
                yAxis: { type: 'value' },
                series: [{ type: 'bar', data: products.map((x: any) => x.amount), itemStyle: { color: '#4F46E5' } }],
              }}
            />
          </Panel>
        </Col>
        <Col xs={24} lg={12}>
          <Panel title="销售员业绩">
            <Table
              size="small"
              rowKey="name"
              pagination={false}
              dataSource={data.topReps || []}
              columns={[
                { title: '销售员', dataIndex: 'name' },
                { title: '销售额', dataIndex: 'amount', render: (v: any) => money(v) },
              ]}
            />
          </Panel>
        </Col>
      </Row>

      <Panel title="最近订单" className="mt-4">
        <Table
          size="small"
          rowKey="orderNo"
          pagination={false}
          dataSource={data.recentOrders || []}
          columns={[
            { title: '订单号', dataIndex: 'orderNo', width: 140 },
            { title: '日期', dataIndex: 'date', width: 110 },
            { title: '客户', dataIndex: 'customer', ellipsis: true },
            { title: '药品', dataIndex: 'drugName', ellipsis: true },
            { title: '销售员', dataIndex: 'repName', width: 100 },
            { title: '金额', dataIndex: 'amount', width: 110, render: (v: any) => money(v) },
            { title: '状态', dataIndex: 'status', width: 100, render: (v: string) => <Tag color={v === 'COMPLETED' ? 'green' : 'orange'}>{v}</Tag> },
          ]}
        />
      </Panel>
    </div>
  );
}
