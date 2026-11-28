import { useCallback, useEffect, useState } from 'react';
import { App, Button, Col, Popconfirm, Row, Spin, Table, Tag } from 'antd';
import { enterpriseApi } from '@/api/enterpriseApi';
import EChartsRenderer from '@/components/EChartsRenderer';
import { MetricCard, PageHeader, Panel, RiskTag, money, percent } from '@/components/enterprise/EnterpriseUI';

export default function ManagementDashboardPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(() => {
    setLoading(true);
    enterpriseApi.managementOverview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('管理驾驶舱加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => {
    load();
  }, [load]);

  const decide = async (id: number, decision: 'APPROVED' | 'REJECTED') => {
    try {
      await enterpriseApi.decideApproval(id, decision);
      message.success(decision === 'APPROVED' ? '已批准' : '已驳回');
      load();
    } catch {
      message.error('审批操作失败');
    }
  };

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;
  if (!data) return null;

  const m = data.metrics || {};
  const trend = data.financeTrend || [];
  const warehouse = data.warehouseDistribution || [];
  const approvals = data.approvals || [];

  return (
    <div>
      <PageHeader
        title="管理驾驶舱"
        subtitle="华康制药 · 财务、销售、供应链三域经营总览与风险决策"
        extra={<Tag color="violet">管理层视角</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={24} sm={12} lg={6}><MetricCard label="累计开票收入" value={money(m.revenue)} hint="2026 年财务口径" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="应收账款" value={money(m.receivable)} hint={`逾期 ${money(m.overdueAmount)}`} tone="amber" /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="5 月销售额 / 目标" value={`${money(m.maySales)} / ${money(m.mayTarget)}`} hint={`达成率 ${percent(m.achievement)}`} tone={Number(m.achievement) < 90 ? 'red' : 'green'} /></Col>
        <Col xs={24} sm={12} lg={6}><MetricCard label="库存价值 / 近效期" value={`${money(m.inventoryValue)} / ${m.nearExpiryCount ?? 0}`} hint="近效期批次数" tone="violet" /></Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={15}>
          <Panel title="三域经营趋势">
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
          <Panel title="库存价值分布">
            <EChartsRenderer
              height={320}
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
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={10}>
          <Panel title="经营风险清单" extra={<Tag color="red">{data.risks?.length ?? 0} 项</Tag>}>
            <div className="space-y-3">
              {(data.risks || []).map((r: any, i: number) => (
                <div key={i} className="rounded-xl border border-slate-100 bg-slate-50 p-3">
                  <div className="flex items-center gap-2">
                    <RiskTag level={r.level} />
                    <span className="font-medium text-slate-700">{r.title}</span>
                  </div>
                  <div className="text-xs text-slate-500 mt-1">{r.detail}</div>
                </div>
              ))}
            </div>
          </Panel>
        </Col>
        <Col xs={24} lg={14}>
          <Panel title="待处理审批" extra={<Tag color="orange">{m.pendingApprovals ?? 0} 项待处理</Tag>}>
            <Table
              size="small"
              rowKey="approvalNo"
              pagination={false}
              dataSource={approvals}
              columns={[
                { title: '审批单', dataIndex: 'approvalNo', width: 130 },
                { title: '事项', dataIndex: 'title', ellipsis: true },
                { title: '类型', dataIndex: 'type', width: 130 },
                { title: '金额', dataIndex: 'amount', width: 110, render: (v: any) => money(v) },
                { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'PENDING' ? 'orange' : 'green'}>{v === 'PENDING' ? '待审批' : '已审批'}</Tag> },
                {
                  title: '操作',
                  width: 130,
                  render: (_: any, row: any) => row.status === 'PENDING' ? (
                    <div className="flex gap-1">
                      <Popconfirm title="批准该事项？" onConfirm={() => decide(row.id, 'APPROVED')}>
                        <Button size="small" type="link">批准</Button>
                      </Popconfirm>
                      <Popconfirm title="驳回该事项？" onConfirm={() => decide(row.id, 'REJECTED')}>
                        <Button size="small" type="link" danger>驳回</Button>
                      </Popconfirm>
                    </div>
                  ) : '—',
                },
              ]}
            />
          </Panel>
        </Col>
      </Row>
    </div>
  );
}
