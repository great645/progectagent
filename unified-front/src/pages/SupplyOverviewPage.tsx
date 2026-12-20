import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { App, Button, Card, Col, Row, Tag } from 'antd';
import { supplyApi } from '@/api/supplyApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const LINKS = [
  { key: '/supply-chain/inventory', title: '库存与效期', desc: '库存批次、可用/锁定库存、FEFO 出库、库存预警' },
  { key: '/supply-chain/procurement', title: '采购与验收', desc: '采购订单、原料入库、首营资质、供应商绩效' },
  { key: '/supply-chain/production', title: '生产与质量', desc: '生产工单、报工、质检与批次追溯' },
  { key: '/supply-chain/planning', title: '计划与召回', desc: '补货建议、召回任务与受影响客户' },
];

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export default function SupplyOverviewPage() {
  const { message } = App.useApp();
  const navigate = useNavigate();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    supplyApi.overview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('供应链总览加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  const counts = data?.counts || {};
  return (
    <div>
      <PageHeader
        title="供应链总览"
        subtitle="先核对库存预警与待办召回，再选择业务进入明细。"
        extra={<Tag color="blue">GMP / GSP 约束</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="库存价值" value={money(data?.inventoryValue)} tone="green" />
        <MetricCard label="近效期批次" value={data?.nearExpiryCount ?? 0} tone="amber" />
        <MetricCard label="库存预警" value={counts.openAlerts ?? 0} tone="red" hint="待处理" />
        <MetricCard label="未结采购单" value={data?.openPoCount ?? 0} tone="amber" />
        <MetricCard label="原料品种" value={counts.materials ?? 0} />
        <MetricCard label="生产报工" value={counts.reports ?? 0} hint={`工单 ${counts.productionOrders ?? 0}`} tone="violet" />
        <MetricCard label="质量追溯批次" value={counts.traceBatches ?? 0} tone="green" />
        <MetricCard label="待办召回" value={(data?.recalls || []).filter((r: any) => r.status !== 'CLOSED').length} tone="red" />
      </div>
      <Card className="!mt-4" title="业务办理" loading={loading}>
        {LINKS.map(item => <div key={item.key} className="flex flex-wrap items-center gap-3 py-3 border-b last:border-none">
          <Button type="link" onClick={() => navigate(item.key)}>{item.title} →</Button>
          <span className="text-slate-600">{item.desc}</span>
        </div>)}
      </Card>
    </div>
  );
}
