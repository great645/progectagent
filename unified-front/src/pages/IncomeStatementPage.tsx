import { useEffect, useState } from 'react';
import { App, Card, Col, Row, Table, Tag } from 'antd';
import { incomeStatementApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  return `¥${Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

export default function IncomeStatementPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);

  useEffect(() => {
    incomeStatementApi.overview(2026)
      .then((res) => setData(res.data.data))
      .catch(() => message.error('收支总表加载失败'));
  }, [message]);

  return (
    <div>
      <PageHeader
        title="收支总表"
        subtitle="本年所有收入、工资奖金、药品/原材料成本、研发成本、纳税与含/不含研发净利润"
        extra={<Tag color="blue">2026 年度</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="营业收入" value={money(data?.revenue)} tone="green" />
        <MetricCard label="药品/原材料成本" value={money(data?.cogs)} tone="amber" />
        <MetricCard label="工资成本" value={money(data?.salaryCost)} />
        <MetricCard label="奖金成本" value={money(data?.bonusCost)} tone="violet" />
        <MetricCard label="药品研发成本" value={money(data?.rndCost)} tone="violet" />
        <MetricCard label="所得税费用" value={money(data?.incomeTax)} tone="red" />
        <MetricCard label="净利润（含研发）" value={money(data?.netProfitWithRnd)} tone={Number(data?.netProfitWithRnd) >= 0 ? 'green' : 'red'} />
        <MetricCard label="净利润（不含研发）" value={money(data?.netProfitWithoutRnd)} tone="green" />
      </div>

      <Row gutter={[14, 14]} className="mt-4">
        <Col span={16}>
          <Card title="年度损益表" styles={{ body: { padding: 12 } }}>
            <Table
              size="small"
              rowKey="name"
              dataSource={data?.lines || []}
              pagination={false}
              columns={[
                { title: '项目', dataIndex: 'name', width: 260 },
                { title: '金额', dataIndex: 'amount', align: 'right', width: 160, render: (v: any) => <span className={Number(v) < 0 ? 'text-red-600' : 'text-slate-800'}>{money(v)}</span> },
                { title: '口径 / 说明', dataIndex: 'note' },
              ]}
            />
          </Card>
        </Col>
        <Col span={8}>
          <Card title="关键判断" styles={{ body: { padding: 14 } }}>
            <div className="text-sm leading-8 text-slate-700">
              <p>毛利率：<b>{data?.grossMargin ?? 0}%</b></p>
              <p>含研发净利率：<b>{data?.netMarginWithRnd ?? 0}%</b></p>
              <p>发票税额（价税参考）：<b>{money(data?.invoiceTax)}</b></p>
              <p>本年发票数：<b>{data?.invoiceCount ?? 0}</b></p>
              <p className="text-xs text-slate-400 mt-2">
                管理会计口径：研发费用计入“含研发净利润”，加回研发费用得到“不含研发净利润”；
                发票税额为销项税参考，净利润中扣除的是所得税费用，避免把增值税重复当作利润扣减。
              </p>
            </div>
          </Card>
        </Col>
      </Row>

      <Card className="!mt-4" title="成本与费用构成" styles={{ body: { padding: 12 } }}>
        <Table
          size="small"
          rowKey="name"
          dataSource={data?.byCategory || []}
          pagination={false}
          columns={[
            { title: '类别', dataIndex: 'name', width: 160 },
            { title: '金额', dataIndex: 'amount', align: 'right', width: 160, render: money },
            { title: '口径', dataIndex: 'note' },
          ]}
        />
      </Card>
    </div>
  );
}
