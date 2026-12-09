import { useEffect, useState } from 'react';
import { App, Card, Col, Row, Table, Tag } from 'antd';
import { salesPerfApi } from '@/api/financeApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export default function SalesPerformancePage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    salesPerfApi.overview('2026-11')
      .then((res) => setData(res.data.data))
      .catch(() => message.error('销售绩效加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  return (
    <div>
      <PageHeader
        title="ToB 销售绩效"
        subtitle="销售额、回款、毛利、评分与奖金：以财务开票和回款为准，不依赖销售自报"
        extra={<Tag color="blue">2026-11</Tag>}
      />
      <Row gutter={[14, 14]}>
        <Col xs={12} lg={4}><MetricCard label="销售额" value={money(data?.summary?.salesAmount)} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="目标" value={money(data?.summary?.targetAmount)} /></Col>
        <Col xs={12} lg={4}><MetricCard label="达成率" value={`${data?.summary?.achievementRate ?? 0}%`} tone="amber" /></Col>
        <Col xs={12} lg={4}><MetricCard label="应发奖金" value={money(data?.summary?.bonusAmount)} tone="violet" /></Col>
        <Col xs={12} lg={4}><MetricCard label="销售人数" value={data?.summary?.repCount ?? 0} /></Col>
        <Col xs={12} lg={4}><MetricCard label="评级 A 以上" value={(data?.rows || []).filter((r: any) => r.grade === 'S' || r.grade === 'A').length} tone="green" /></Col>
      </Row>

      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <Row gutter={[12, 12]} className="mb-3 text-xs text-slate-500">
          <Col span={12}>绩效方案：销售额 {data?.scheme?.sales_weight}% · 回款 {data?.scheme?.collection_weight}% · 毛利 {data?.scheme?.profit_weight}% · 合规 {data?.scheme?.compliance_weight}%</Col>
          <Col span={12}>奖金规则：回款率门槛 {data?.rule?.collection_threshold}% · 毛利率门槛 {data?.rule?.gross_margin_floor}% · 基础费率 {data?.rule?.base_rate}</Col>
        </Row>
        <Table
          size="small"
          rowKey="repId"
          loading={loading}
          dataSource={data?.rows || []}
          pagination={false}
          columns={[
            { title: '销售代表', dataIndex: 'repName', width: 100 },
            { title: '大区', dataIndex: 'regionName', width: 90 },
            { title: '销售额', dataIndex: 'salesAmount', width: 110, align: 'right', render: money },
            { title: '目标', dataIndex: 'targetAmount', width: 110, align: 'right', render: money },
            { title: '达成率', dataIndex: 'achievementRate', width: 90, align: 'right', render: (v: any) => `${v}%` },
            { title: '毛利率', dataIndex: 'grossMargin', width: 90, align: 'right', render: (v: any) => `${v}%` },
            { title: '回款率', dataIndex: 'collectionRate', width: 90, align: 'right', render: (v: any) => `${v}%` },
            { title: '评分', dataIndex: 'score', width: 80, align: 'right' },
            { title: '评级', dataIndex: 'grade', width: 70, render: (v: string) => <Tag color={v === 'S' ? 'purple' : v === 'A' ? 'green' : v === 'B' ? 'blue' : v === 'C' ? 'orange' : 'red'}>{v}</Tag> },
            { title: '奖金', dataIndex: 'bonusAmount', width: 100, align: 'right', render: money },
          ]}
        />
        <div className="text-xs text-slate-400 mt-3">
          说明：奖金为试算值，审批后进入财务工资发放调整单和支付计划；跨期退货/窜货追回台账在 P1 补全。
        </div>
      
      <Card className="!mt-4 !rounded-2xl !border-slate-200" title="跨期奖金追回台账" styles={{ body: { padding: 14 } }}>
        <Table
          size="small"
          rowKey="id"
          dataSource={data?.clawbacks || []}
          pagination={false}
          locale={{ emptyText: '暂无跨期追回' }}
          columns={[
            { title: '销售代表ID', dataIndex: 'rep_id', width: 100 },
            { title: '原始月份', dataIndex: 'origin_period', width: 120 },
            { title: '追回金额', dataIndex: 'clawback_amount', width: 110, align: 'right', render: money },
            { title: '原因', dataIndex: 'reason' },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color="orange">{v}</Tag> },
          ]}
        />
      </Card>
      </Card>
    </div>
  );
}
