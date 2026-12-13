import { useEffect, useState } from 'react';
import { App, Button, Card, Col, Row, Table, Tabs, Tag } from 'antd';
import { financeApi } from '@/api/financeApi';
import { incomeStatementApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export default function FinancePage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [income, setIncome] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  const load = () => {
    setLoading(true);
    financeApi.overview('2026-11')
      .then((res) => setData(res.data.data))
      .catch(() => message.error('财务数据加载失败'))
      .finally(() => setLoading(false));
  };

  useEffect(() => { load(); }, []);
  useEffect(() => {
    incomeStatementApi.overview(2026)
      .then((res) => setIncome(res.data.data))
      .catch(() => message.error('收支总览加载失败'));
  }, [message]);

  const approvePayroll = async (id: number) => {
    try {
      await financeApi.approvePayroll(id);
      message.success('工资调整已审批，支付计划已生成');
      load();
    } catch {
      message.error('审批失败');
    }
  };

  return (
    <div>
      <PageHeader
        title="财务中心"
        subtitle="管理会计与业财协同：营收、成本、费用、利润、应收、预算、工资调整和支付计划"
        extra={<Tag color="blue">2026-11</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={4}><MetricCard label="营收" value={money(data?.revenue)} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="成本" value={money(data?.cost)} tone="amber" /></Col>
        <Col xs={12} lg={4}><MetricCard label="毛利" value={money(data?.grossProfit)} hint={`毛利率 ${data?.grossMargin ?? 0}%`} /></Col>
        <Col xs={12} lg={4}><MetricCard label="费用" value={money(data?.expenseTotal)} tone="violet" /></Col>
        <Col xs={12} lg={4}><MetricCard label="净利" value={money(data?.netProfit)} hint={`净利率 ${data?.netMargin ?? 0}%`} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="回款率" value={`${data?.collectionRate ?? 0}%`} hint={`应收 ${money(data?.receivable)}`} tone="amber" /></Col>
        <Col xs={12} lg={4}><MetricCard label="批次成本覆盖" value={`${data?.batchCoverage ?? 0}%`} hint={`${data?.batchLinkedCount ?? 0}/${data?.invoiceTotal ?? 0} 张发票`} tone="violet" /></Col>
      </Row>

      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <Tabs
          items={[
            {
              key: 'pnl',
              label: '损益与区域',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="text-sm font-semibold text-slate-700 mb-2">大区损益</div>
                    <Table
                      size="small"
                      rowKey="region_name"
                      loading={loading}
                      dataSource={data?.byRegion || []}
                      pagination={false}
                      columns={[
                        { title: '大区', dataIndex: 'region_name' },
                        { title: '营收', dataIndex: 'revenue', align: 'right', render: money },
                        { title: '成本', dataIndex: 'cost', align: 'right', render: money },
                        { title: '毛利', dataIndex: 'gross_profit', align: 'right', render: money },
                        { title: '应收', dataIndex: 'receivable', align: 'right', render: money },
                      ]}
                    />
                  </Col>
                  <Col span={12}>
                    <div className="text-sm font-semibold text-slate-700 mb-2">产品毛利 Top</div>
                    <Table
                      size="small"
                      rowKey="product_name"
                      dataSource={data?.byProduct || []}
                      pagination={false}
                      columns={[
                        { title: '产品', dataIndex: 'product_name' },
                        { title: '营收', dataIndex: 'revenue', align: 'right', render: money },
                        { title: '毛利', dataIndex: 'gross_profit', align: 'right', render: money },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'aging',
              label: '应收账龄',
              children: (
                <Table
                  size="small"
                  rowKey="bucket"
                  dataSource={data?.aging || []}
                  pagination={false}
                  columns={[
                    { title: '账龄', dataIndex: 'bucket' },
                    { title: '笔数', dataIndex: 'cnt', align: 'right' },
                    { title: '金额', dataIndex: 'amount', align: 'right', render: money },
                  ]}
                />
              ),
            },
            {
              key: 'invoice',
              label: '发票与回款',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.invoices || []}
                  pagination={{ pageSize: 8, showSizeChanger: false }}
                  columns={[
                    { title: '发票号', dataIndex: 'invoice_no', width: 130 },
                    { title: '客户', dataIndex: 'customer_name', ellipsis: true },
                    { title: '产品', dataIndex: 'product_name', ellipsis: true },
                    { title: '金额', dataIndex: 'amount', width: 100, align: 'right', render: money },
                    { title: '已回', dataIndex: 'paid_amount', width: 100, align: 'right', render: money },
                    { title: '应收', dataIndex: 'open_amount', width: 100, align: 'right', render: money },
                    { title: '成本口径', dataIndex: 'cost_basis', width: 90, render: (v: string) => <Tag color={v === 'BATCH' ? 'green' : 'default'}>{v === 'BATCH' ? '批次' : '标准'}</Tag> },
                    { title: '到期', dataIndex: 'due_date', width: 110 },
                    { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'PAID' ? 'green' : v === 'OVERDUE' ? 'red' : 'orange'}>{v}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'expense',
              label: '费用与预算',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <Table
                      size="small"
                      rowKey="id"
                      dataSource={data?.expenseList || []}
                      pagination={false}
                      columns={[
                        { title: '费用单', dataIndex: 'expense_no', width: 130 },
                        { title: '部门', dataIndex: 'department_code', width: 80 },
                        { title: '类别', dataIndex: 'category', width: 100 },
                        { title: '金额', dataIndex: 'amount', align: 'right', render: money },
                        { title: '日期', dataIndex: 'expense_date', width: 110 },
                      ]}
                    />
                  </Col>
                  <Col span={12}>
                    <Table
                      size="small"
                      rowKey="id"
                      dataSource={data?.budgets || []}
                      pagination={false}
                      columns={[
                        { title: '部门', dataIndex: 'department_code', width: 80 },
                        { title: '类别', dataIndex: 'category' },
                        { title: '预算', dataIndex: 'budget_amount', align: 'right', render: money },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'payroll',
              label: '工资调整/支付',
              children: (
                <Row gutter={[14, 14]}>
                  <Col span={12}>
                    <div className="text-sm font-semibold text-slate-700 mb-2">工资发放调整</div>
                    <Table
                      size="small"
                      rowKey="id"
                      dataSource={data?.payrollAdjustments || []}
                      pagination={false}
                      columns={[
                        { title: '调整单', dataIndex: 'adjustment_no', width: 130 },
                        { title: '员工', dataIndex: 'employee_name', width: 90 },
                        { title: '类型', dataIndex: 'adjustment_type', width: 100 },
                        { title: '金额', dataIndex: 'amount', align: 'right', render: money },
                        { title: '状态', dataIndex: 'status', width: 80 },
                        { title: '操作', width: 80, render: (_v, row: any) => row.status === 'PENDING' ? <Button size="small" type="primary" onClick={() => approvePayroll(row.id)}>审批</Button> : <Tag color="green">已处理</Tag> },
                      ]}
                    />
                  </Col>
                  <Col span={12}>
                    <div className="text-sm font-semibold text-slate-700 mb-2">支付计划</div>
                    <Table
                      size="small"
                      rowKey="id"
                      dataSource={data?.paymentPlans || []}
                      pagination={false}
                      columns={[
                        { title: '计划', dataIndex: 'plan_no' },
                        { title: '月份', dataIndex: 'plan_month', width: 110 },
                        { title: '金额', dataIndex: 'total_amount', align: 'right', render: money },
                        { title: '状态', dataIndex: 'status', width: 80 },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'ap',
              label: '应付',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={data?.apPayables || []}
                  pagination={false}
                  columns={[
                    { title: '应付单', dataIndex: 'payable_no', width: 140 },
                    { title: '供应商', dataIndex: 'supplier_name', ellipsis: true },
                    { title: '金额', dataIndex: 'amount', align: 'right', render: money },
                    { title: '已付', dataIndex: 'paid_amount', align: 'right', render: money },
                    { title: '到期', dataIndex: 'due_date', width: 110 },
                    { title: '状态', dataIndex: 'status', width: 80 },
                  ]}
                />
              ),
            },
          ]}
        />
      </Card>

      <Card className="!mt-4" title="收支总览（与财务总览合并）" styles={{ body: { padding: 14 } }}>
        <Row gutter={[12, 12]} className="mb-3">
          <Col span={6}><MetricCard label="营业收入" value={money(income?.revenue)} tone="green" /></Col>
          <Col span={6}><MetricCard label="药品/原材料成本" value={money(income?.cogs)} tone="amber" /></Col>
          <Col span={6}><MetricCard label="研发成本" value={money(income?.rndCost)} tone="violet" /></Col>
          <Col span={6}><MetricCard label="净利润（含研发）" value={money(income?.netProfitWithRnd)} tone="green" /></Col>
        </Row>
        <Row gutter={[12, 12]} className="mb-3">
          <Col span={6}><MetricCard label="工资成本" value={money(income?.salaryCost)} /></Col>
          <Col span={6}><MetricCard label="奖金成本" value={money(income?.bonusCost)} tone="violet" /></Col>
          <Col span={6}><MetricCard label="所得税费用" value={money(income?.incomeTax)} tone="red" /></Col>
          <Col span={6}><MetricCard label="净利润（不含研发）" value={money(income?.netProfitWithoutRnd)} tone="green" /></Col>
        </Row>
        <Table
          size="small"
          rowKey="name"
          dataSource={income?.lines || []}
          pagination={false}
          columns={[
            { title: '项目', dataIndex: 'name', width: 260 },
            { title: '金额', dataIndex: 'amount', align: 'right', width: 160, render: (v: any) => <span className={Number(v) < 0 ? 'text-red-600' : ''}>{money(v)}</span> },
            { title: '口径 / 说明', dataIndex: 'note' },
          ]}
        />
      </Card>
    </div>
  );
}
