import { useDecision } from '@/components/enterprise/Decision';
import { useCallback, useEffect, useState } from 'react';
import { App, Alert, Button, Card, Col, InputNumber, Modal, Row, Steps, Table, Tag } from 'antd';
import { CalculatorOutlined, PlusOutlined } from '@ant-design/icons';
import { budgetApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const STATUS: Record<string, { color: string; label: string; step: number }> = {
  PENDING_FINANCE: { color: 'orange', label: '待财务主管', step: 0 },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层', step: 1 },
  PENDING_SHAREHOLDER_CEO: { color: 'purple', label: '待股东会+CEO', step: 2 },
  APPROVED: { color: 'green', label: '已批准', step: 3 },
};

function money(v: any) {
  return `¥${Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

export default function BudgetPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [detail, setDetail] = useState<any>(null);
  const [adjustValue, setAdjustValue] = useState<number>(0);

  const load = useCallback(() => {
    setLoading(true);
    budgetApi.overview(2027)
      .then((res) => setData(res.data.data))
      .catch(() => message.error('预算数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const createProposal = async () => {
    try {
      const res = await budgetApi.propose(2027);
      message.success(`预算建议已生成：${money(res.data.data.proposedBudget)}`);
      load();
    } catch {
      message.error('生成预算建议失败，请检查财务权限');
    }
  };

  const approve = async (id: number, stage: 'FINANCE' | 'MANAGEMENT' | 'SHAREHOLDER_CEO') => {
    try {
      await budgetApi.approve(id, stage);
      message.success(stage === 'SHAREHOLDER_CEO' ? '股东会+CEO已确认，预算生效' : '审批通过，进入下一节点');
      load();
    } catch {
      message.error('审批失败，请检查当前角色');
    }
  };

  const openDetail = async (id: number) => {
    try {
      const res = await budgetApi.detail(id);
      setDetail(res.data.data);
      setAdjustValue(Number(res.data.data.proposed_budget || 0));
    } catch {
      message.error('预算明细加载失败');
    }
  };

  const adjust = async () => {
    if (!detail) return;
    try {
      await budgetApi.adjustAmount(detail.id, adjustValue);
      message.success('预算金额已调整确认');
      setDetail(null);
      load();
    } catch {
      message.error('调整失败');
    }
  };

  const proposals = data?.proposals || [];
  const current = proposals[0];
  const splitRows = data?.proposalLines || [];
  const posted = data?.budgetLines || [];

  return (
    <div>
      <PageHeader
        title="费用与预算"
        subtitle="年度预算由财务根据上年净利润和账面数据提出，经财务主管、管理层、股东会+CEO逐级审批后生效"
        extra={<Button type="primary" icon={<PlusOutlined />} onClick={() => confirm('生成预算建议', '按上年净利润和账面数据生成 2027 年建议。', createProposal)}>生成 2027 预算建议</Button>}
      />
      <div className="report-page-kpis">
        <MetricCard label="上年营业收入" value={money(data?.priorRevenue)} />
        <MetricCard label="上年净利润" value={money(data?.priorNetProfit)} tone="green" />
        <MetricCard label="建议年度预算" value={money(current?.proposed_budget || 0)} tone="violet" />
        <MetricCard label="审批状态" value={current ? (STATUS[current.status]?.label || current.status) : '未生成'} tone={current?.status === 'APPROVED' ? 'green' : 'amber'} />
      </div>

      <Alert
        className="!mt-4"
        type="info"
        showIcon
        icon={<CalculatorOutlined />}
        message="年度预算编制口径"
        description={data?.formula || '年度预算建议 = max(上年净利润 × 1.2, 上年营业收入 × 8%)；财务提出，审批人可调整确认。'}
      />

      {current && (
        <Card className="!mt-4" title="审批链" styles={{ body: { padding: 14 } }}>
          <Steps
            size="small"
            current={STATUS[current.status]?.step || 0}
            items={[
              { title: '财务主管', description: '金额/口径复核' },
              { title: '管理层', description: '经营目标确认' },
              { title: '股东会 + CEO', description: '可调整确认' },
              { title: '预算生效', description: '下发执行' },
            ]}
          />
        </Card>
      )}

      <Card className="!mt-4" title="预算建议与审批" styles={{ body: { padding: 12 } }}>
        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={proposals}
          pagination={false}
          columns={[
            { title: '年度', dataIndex: 'budget_year', width: 80 },
            { title: '上年净利润', dataIndex: 'prior_net_profit', width: 130, align: 'right', render: money },
            { title: '上年营收', dataIndex: 'prior_revenue', width: 130, align: 'right', render: money },
            { title: '建议预算', dataIndex: 'proposed_budget', width: 130, align: 'right', render: money },
            { title: '状态', dataIndex: 'status', width: 140, render: (v: string) => <Tag color={STATUS[v]?.color}>{STATUS[v]?.label || v}</Tag> },
            {
              title: '操作', width: 420, render: (_v, r: any) => (
                <div className="flex flex-wrap gap-1">
                  <Button size="small" onClick={() => openDetail(r.id)}>明细/调整</Button>
                  {r.status === 'PENDING_FINANCE' && <Button size="small" onClick={() => confirm('批准预算', <>预算单 #{r.id} · {STATUS[r.status]?.label} · {money(r.proposed_budget)}</>, () => approve(r.id, 'FINANCE'))}>财务通过</Button>}
                  {r.status === 'PENDING_MANAGEMENT' && <Button size="small" onClick={() => confirm('批准预算', <>预算单 #{r.id} · {STATUS[r.status]?.label} · {money(r.proposed_budget)}</>, () => approve(r.id, 'MANAGEMENT'))}>管理层通过</Button>}
                  {r.status === 'PENDING_SHAREHOLDER_CEO' && <Button size="small" type="primary" onClick={() => confirm('批准预算', <>预算单 #{r.id} · {STATUS[r.status]?.label} · {money(r.proposed_budget)}</>, () => approve(r.id, 'SHAREHOLDER_CEO'))}>股东会与 CEO 确认</Button>}
                </div>
              ),
            },
          ]}
        />
      </Card>

      <Row gutter={[14, 14]} className="mt-4">
        <Col span={12}>
          <Card title={'最近建议拆分 · ' + (STATUS[current?.status]?.label || current?.status || '未生成')} styles={{ body: { padding: 12 } }}>
            <Table
              size="small"
              rowKey={(r:any)=>[r.department_code,r.category].join('-')}
              dataSource={splitRows}
              pagination={false}
              columns={[
                { title: '部门', dataIndex: 'department_code', width: 100 },
                { title: '类别', dataIndex: 'category', width: 100 },
                { title: '建议额', dataIndex: 'amount', align: 'right', render: money },
              ]}
              locale={{ emptyText: '暂无建议明细，请财务核对建议单' }}
            />
          </Card>
          <Card title="已入账预算 · 按月核对" className="!mt-4">
            <Table size="small" rowKey="id" dataSource={posted} pagination={{pageSize:8}}
              locale={{emptyText:'该年度暂无入账明细，请财务核对审批状态与下发结果'}}
              columns={[
                {title:'月份',dataIndex:'period_month',render:v=>v?.slice(0,7)},
                {title:'部门',dataIndex:'department_code'}, {title:'类别',dataIndex:'category'},
                {title:'入账预算',dataIndex:'budget_amount',align:'right',render:money},
              ]}/>
          </Card>
        </Col>
        <Col span={12}>
          <Card title="预算审批说明" styles={{ body: { padding: 14 } }}>
            <div className="text-sm text-slate-600 leading-7">
              <p>1. 财务部门基于上年净利润、营业收入和账面综合数据生成建议预算。</p>
              <p>2. 财务主管复核金额与口径，管理层确认年度经营目标。</p>
              <p>3. 股东会 + CEO 可对预算进行调整确认，确认后预算生效。</p>
              <p>4. 当前“股东会+CEO”节点由管理员/授权角色代确认，P1 接入独立治理角色。</p>
            </div>
          </Card>
        </Col>
      </Row>

      <Modal title="预算明细与调整确认" open={!!detail} onCancel={() => setDetail(null)} onOk={adjust} okText="确认调整" width={820}>
        {detail && (
          <>
            <div className="text-sm text-slate-600 mb-3">{detail.formula}</div>
            <div className="flex items-center gap-2 mb-3">
              <span className="text-sm text-slate-600">建议预算</span>
              <InputNumber className="w-48" value={adjustValue} onChange={(v) => setAdjustValue(Number(v || 0))} addonBefore="¥" />
            </div>
            <Table
              size="small"
              rowKey="id"
              dataSource={detail.lines || []}
              pagination={false}
              columns={[
                { title: '部门', dataIndex: 'department_code', width: 100 },
                { title: '类别', dataIndex: 'category', width: 100 },
                { title: '金额', dataIndex: 'amount', align: 'right', render: money },
                { title: '依据', dataIndex: 'basis' },
              ]}
            />
          </>
        )}
      </Modal>
    </div>
  );
}
