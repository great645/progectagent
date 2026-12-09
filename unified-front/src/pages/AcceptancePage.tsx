import { useEffect, useState } from 'react';
import { App, Card, Col, Row, Table, Tag } from 'antd';
import { acceptanceApi } from '@/api/acceptanceApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const STATUS: Record<string, { color: string; label: string }> = {
  PASS: { color: 'green', label: '通过' },
  WARN: { color: 'orange', label: '注意' },
  FAIL: { color: 'red', label: '失败' },
};

export default function AcceptancePage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    acceptanceApi.overview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('验收数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  return (
    <div>
      <PageHeader
        title="全局验收"
        subtitle="财务—销售—供应链—终端—组织跨模块断言；不是页面展示，而是可执行的一致性检查"
        extra={<Tag color={data?.overall === 'PASS' ? 'green' : data?.overall === 'WARN' ? 'orange' : 'red'}>{data?.overall || '检查中'}</Tag>}
      />
      <Row gutter={[14, 14]}>
        <Col xs={12} lg={6}><MetricCard label="检查项" value={data?.summary?.total ?? 0} /></Col>
        <Col xs={12} lg={6}><MetricCard label="通过" value={data?.summary?.pass ?? 0} tone="green" /></Col>
        <Col xs={12} lg={6}><MetricCard label="注意" value={data?.summary?.warn ?? 0} tone="amber" /></Col>
        <Col xs={12} lg={6}><MetricCard label="失败" value={data?.summary?.fail ?? 0} tone="red" /></Col>
      </Row>
      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <Table
          size="small"
          rowKey="key"
          loading={loading}
          dataSource={data?.checks || []}
          pagination={false}
          columns={[
            { title: '检查项', dataIndex: 'label', width: 240 },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={STATUS[v]?.color || 'default'}>{STATUS[v]?.label || v}</Tag> },
            { title: '结果', dataIndex: 'value', width: 220 },
            { title: '说明', dataIndex: 'detail' },
          ]}
        />
        <div className="text-xs text-slate-400 mt-3">
          WARN 表示演示数据存在已知边界（如发票批次成本未全量覆盖、过期资质样例），不代表系统不可演示；FAIL 必须修复后才能验收。
        </div>
      </Card>
    </div>
  );
}
