import { Empty, Progress, Table, Switch } from 'antd';
import { useState, useEffect, useCallback } from 'react';
import { Button, Spin, App } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { statsApi } from '@/api';
import type { TokenStats } from '@/types';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

export default function DashboardPage() {
  const [stats, setStats] = useState<TokenStats | null>(null);
  const [loading, setLoading] = useState(false);
  const [precise, setPrecise] = useState(false);
  const { message } = App.useApp();

  const fetchStats = useCallback(async () => {
    setLoading(true);
    try {
      const res = await statsApi.getTokenStats();
      if (res.data.code === 200) setStats(res.data.data);
    } catch (err: any) {
      message.error(err.response?.data?.message || '获取统计数据失败');
    }
    setLoading(false);
  }, [message]);

  useEffect(() => {
    fetchStats();
  }, [fetchStats]);

  const rows = stats ? [
    { label: '向量化', kind: 'Embedding', value: stats.embeddingTokens },
    { label: '上下文', kind: 'Context', value: stats.contextTokens },
    { label: '生成', kind: 'Generation', value: stats.generationTokens },
  ] : [];
  return <>
    <PageHeader title="用量监控" subtitle="按处理阶段查看 Token 消耗。成本按当前用量估算。"
      extra={<Button icon={<ReloadOutlined />} onClick={fetchStats} loading={loading}>刷新</Button>} />
    {stats ? <>
      <div className="report-page-kpis">
        <MetricCard label="预估总成本" value={'¥' + stats.estimatedCostCny.toFixed(2)} tone="green" />
        <MetricCard label="总 Token" value={stats.totalTokens.toLocaleString()} />
        <MetricCard label="每千 Token 平均成本" value={stats.totalTokens ? '¥' + (stats.estimatedCostCny * 1000 / stats.totalTokens).toFixed(4) : '—'} />
      </div>
      <section className="glass-card p-4 mt-4">
        <div className="filter-row"><strong>各阶段用量</strong>
          <Switch checked={precise} onChange={setPrecise} checkedChildren="完整数值" unCheckedChildren="简写数值" /></div>
        <Table rowKey="kind" size="small" pagination={false} loading={loading} dataSource={rows}
          columns={[
            { title: '处理阶段', render: (_, row) => row.label + ' · ' + row.kind },
            { title: 'Token 数', align: 'right', render: (_, row) => precise ? row.value.toLocaleString() : Intl.NumberFormat('zh-CN', { notation: 'compact', maximumFractionDigits: 2 }).format(row.value) },
            { title: '占总量', width: '50%', render: (_, row) => <Progress strokeColor="#1559cb" percent={stats.totalTokens ? Number((row.value / stats.totalTokens * 100).toFixed(1)) : 0} /> },
          ]} />
      </section>
    </> : loading ? <Spin /> : <Empty description="暂无用量数据，请刷新重试" />}
  </>;
}
