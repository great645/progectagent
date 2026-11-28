import { useEffect, useState } from 'react';
import { App, Col, Row, Spin, Table, Tag } from 'antd';
import { enterpriseApi } from '@/api/enterpriseApi';
import EChartsRenderer from '@/components/EChartsRenderer';
import { MetricCard, PageHeader, Panel, money, percent } from '@/components/enterprise/EnterpriseUI';

export default function FinanceDashboardPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    enterpriseApi.financeOverview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('财务中心加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;
  if (!data) return null;

  const m = data.metrics || {};
  const trend = data.trend || [];
  const aging = data.aging || [];
  const expense = data.expenseByCategory || [];

  return (
    <div>
      <PageHeader
        title="财务中心"
        subtitle="开票、回款、应收账款账龄、费用与预算执行"
        extra={<Tag color="blue">财务视角</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={24} sm={12} lg={6}><MetricCard label="开票收入" value={money(m.revenue)} hint="2026 年累计" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="已回款" value={money(m.collected)} hint={`回款率 ${percent(m.collectionRate)}`} tone="green" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="应收账款" value={money(m.receivable)} hint={`逾期 ${m.overdueCount ?? 0} 张 / ${money(m.overdueAmount)}`} tone="amber" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="5 月预算执行" value={percent(m.budgetExecution)} hint={`费用 ${money(m.expense)} / 预算 ${money(m.budget)}`} tone="violet" /></Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={15}>
          <Panel title="收入、回款与费用趋势">
            <EChartsRenderer
              height={320}
              option={{
                tooltip: { trigger: 'axis' },
                legend: { data: ['开票收入', '已回款', '费用'] },
                xAxis: { type: 'category', data: trend.map((x: any) => x.month) },
                yAxis: { type: 'value' },
                series: [
                  { name: '开票收入', type: 'bar', data: trend.map((x: any) => x.revenue) },
                  { name: '已回款', type: 'bar', data: trend.map((x: any) => x.collected) },
                  { name: '费用', type: 'line', smooth: true, data: trend.map((x: any) => x.expense) },
                ],
              }}
            />
          </Panel>
        </Col>
        <Col xs={24} lg={9}>
          <Panel title="费用结构">
            <EChartsRenderer
              height={320}
              option={{
                tooltip: { trigger: 'item' },
                series: [{
                  type: 'pie', radius: ['40%', '68%'],
                  data: expense.map((x: any) => ({ name: x.category, value: x.amount })),
                }],
              }}
            />
          </Panel>
        </Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={9}>
          <Panel title="应收账款账龄">
            <EChartsRenderer
              height={260}
              option={{
                tooltip: { trigger: 'axis' },
                xAxis: { type: 'category', data: aging.map((x: any) => x.bucket) },
                yAxis: { type: 'value' },
                series: [{ type: 'bar', data: aging.map((x: any) => x.amount), itemStyle: { color: '#F59E0B' } }],
              }}
            />
          </Panel>
        </Col>
        <Col xs={24} lg={15}>
          <Panel title="最近发票">
            <Table
              size="small"
              rowKey="invoiceNo"
              pagination={false}
              dataSource={data.recentInvoices || []}
              columns={[
                { title: '发票号', dataIndex: 'invoiceNo', width: 130 },
                { title: '客户', dataIndex: 'customer', ellipsis: true },
                { title: '药品', dataIndex: 'drugName', ellipsis: true },
                { title: '金额', dataIndex: 'amount', width: 100, render: (v: any) => money(v) },
                { title: '已回款', dataIndex: 'paidAmount', width: 100, render: (v: any) => money(v) },
                { title: '到期日', dataIndex: 'dueDate', width: 110 },
                { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'PAID' ? 'green' : v === 'OVERDUE' ? 'red' : 'orange'}>{v}</Tag> },
              ]}
            />
          </Panel>
        </Col>
      </Row>

      <Panel title="最近费用" className="mt-4">
        <Table
          size="small"
          rowKey="expenseNo"
          pagination={false}
          dataSource={data.recentExpenses || []}
          columns={[
            { title: '费用单', dataIndex: 'expenseNo', width: 130 },
            { title: '部门', dataIndex: 'departmentCode', width: 90 },
            { title: '类别', dataIndex: 'category', width: 120 },
            { title: '金额', dataIndex: 'amount', width: 110, render: (v: any) => money(v) },
            { title: '日期', dataIndex: 'expenseDate', width: 120 },
            { title: '状态', dataIndex: 'status', width: 100, render: (v: string) => <Tag color={v === 'APPROVED' ? 'green' : 'orange'}>{v}</Tag> },
            { title: '提交人', dataIndex: 'submittedBy' },
          ]}
        />
      </Panel>
    </div>
  );
}
