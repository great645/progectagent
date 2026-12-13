import { useCallback, useEffect, useState } from 'react';
import { App, Button, Card, Col, Input, Row, Table, Tabs, Tag } from 'antd';
import { CheckOutlined, CloseOutlined } from '@ant-design/icons';
import { approvalApi } from '@/api/approvalApi';
import { payrollApi, bonusApi, budgetApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  return `¥${Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

const STATUS: Record<string, string> = {
  PENDING_FINANCE: '待财务主管',
  PENDING_MANAGEMENT: '待管理层',
  PENDING_DEPT: '待部门主管',
  PENDING_SHAREHOLDER_CEO: '待股东会+CEO',
  PENDING: '待审批',
};

export default function ApprovalCenterPage() {
  const { message } = App.useApp();
  const [generic, setGeneric] = useState<any[]>([]);
  const [payroll, setPayroll] = useState<any[]>([]);
  const [ratings, setRatings] = useState<any[]>([]);
  const [annual, setAnnual] = useState<any[]>([]);
  const [budget, setBudget] = useState<any[]>([]);
  const [comment, setComment] = useState('');
  const [loading, setLoading] = useState(true);

  const load = useCallback(() => {
    setLoading(true);
    Promise.all([
      approvalApi.pending(),
      payrollApi.adjustments(),
      bonusApi.overview('2026-11', 2026),
      budgetApi.overview(2027),
    ]).then(([g, p, b, bu]) => {
      setGeneric(g.data.data || []);
      setPayroll((p.data.data || []).filter((x: any) => ['PENDING_FINANCE', 'PENDING_MANAGEMENT'].includes(x.status)));
      setRatings((b.data.data?.ratings || []).filter((x: any) => ['PENDING_DEPT', 'PENDING_FINANCE'].includes(x.status)));
      setAnnual((b.data.data?.annualRows || []).filter((x: any) => x.status !== 'APPROVED'));
      setBudget((bu.data.data?.proposals || []).filter((x: any) => x.status !== 'APPROVED'));
    }).catch(() => message.error('审批中心数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const run = async (fn: () => Promise<any>, ok: string) => {
    try {
      await fn();
      message.success(ok);
      load();
    } catch {
      message.error('审批失败，请检查当前角色');
    }
  };

  const total = generic.length + payroll.length + ratings.length + annual.length + budget.length;

  return (
    <div>
      <PageHeader
        title="审批中心"
        subtitle="统一查看通用审批、工资调整、绩效评级、年终奖和年度预算，按节点转交对应角色"
        extra={<Tag color="blue">多级审批</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="待办总数" value={total} tone="amber" />
        <MetricCard label="通用审批" value={generic.length} />
        <MetricCard label="工资调整" value={payroll.length} tone="violet" />
        <MetricCard label="绩效/年终/预算" value={ratings.length + annual.length + budget.length} tone="blue" />
      </div>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <div className="mb-3">
          <Input value={comment} onChange={(e) => setComment(e.target.value)} placeholder="审批意见（通用审批使用）" style={{ width: 360 }} />
        </div>
        <Tabs
          items={[
            {
              key: 'generic',
              label: `通用审批 ${generic.length}`,
              children: (
                <Table
                  size="small" rowKey="id" loading={loading} dataSource={generic} pagination={false}
                  columns={[
                    { title: '审批单', dataIndex: 'approval_no', width: 190 },
                    { title: '类型', dataIndex: 'type', width: 130 },
                    { title: '标题', dataIndex: 'title', ellipsis: true },
                    { title: '金额', dataIndex: 'amount', width: 110, align: 'right', render: money },
                    { title: '状态', dataIndex: 'status', width: 100, render: (v: string) => <Tag color="orange">{STATUS[v] || v}</Tag> },
                    { title: '操作', width: 160, render: (_v, r: any) => (
                      <div className="flex gap-1">
                        <Button size="small" type="primary" icon={<CheckOutlined />} onClick={() => run(() => approvalApi.act(r.id, 'APPROVED', comment), '已通过当前节点')}>通过</Button>
                        <Button size="small" danger icon={<CloseOutlined />} onClick={() => run(() => approvalApi.act(r.id, 'REJECTED', comment), '已驳回')}>驳回</Button>
                      </div>
                    ) },
                  ]}
                />
              ),
            },
            {
              key: 'payroll',
              label: `工资调整 ${payroll.length}`,
              children: (
                <Table
                  size="small" rowKey="id" loading={loading} dataSource={payroll} pagination={false}
                  columns={[
                    { title: '调整单', dataIndex: 'adjustment_no', width: 180 },
                    { title: '员工', dataIndex: 'employee_name', width: 100 },
                    { title: '金额', dataIndex: 'amount', width: 100, align: 'right', render: money },
                    { title: '状态', dataIndex: 'status', width: 130, render: (v: string) => <Tag color="orange">{STATUS[v] || v}</Tag> },
                    { title: '操作', width: 180, render: (_v, r: any) => (
                      <div className="flex gap-1">
                        {r.status === 'PENDING_FINANCE' && <Button size="small" onClick={() => run(() => payrollApi.financeApproveAdjustment(r.id), '财务主管已通过')}>财务主管</Button>}
                        {r.status === 'PENDING_MANAGEMENT' && <Button size="small" type="primary" onClick={() => run(() => payrollApi.managementApproveAdjustment(r.id), '管理层已批准')}>管理层</Button>}
                      </div>
                    ) },
                  ]}
                />
              ),
            },
            {
              key: 'rating',
              label: `绩效评级 ${ratings.length}`,
              children: (
                <Table
                  size="small" rowKey="id" loading={loading} dataSource={ratings} pagination={false}
                  columns={[
                    { title: '销售代表', dataIndex: 'rep_name', width: 110 },
                    { title: '原评级', dataIndex: 'old_grade', width: 80 },
                    { title: '新评级', dataIndex: 'new_grade', width: 80 },
                    { title: '原因', dataIndex: 'reason', ellipsis: true },
                    { title: '状态', dataIndex: 'status', width: 130, render: (v: string) => <Tag color="orange">{STATUS[v] || v}</Tag> },
                    { title: '操作', width: 180, render: (_v, r: any) => (
                      <div className="flex gap-1">
                        {r.status === 'PENDING_DEPT' && <Button size="small" onClick={() => run(() => bonusApi.deptApproveRating(r.id), '部门主管已通过')}>部门主管</Button>}
                        {r.status === 'PENDING_FINANCE' && <Button size="small" type="primary" onClick={() => run(() => bonusApi.financeApproveRating(r.id), '财务主管已批准')}>财务主管</Button>}
                      </div>
                    ) },
                  ]}
                />
              ),
            },
            {
              key: 'annual',
              label: `年终奖 ${annual.length}`,
              children: (
                <Table
                  size="small" rowKey="id" loading={loading} dataSource={annual} pagination={false}
                  columns={[
                    { title: '销售代表', dataIndex: 'rep_name', width: 110 },
                    { title: '年度', dataIndex: 'year', width: 80 },
                    { title: '金额', dataIndex: 'amount', width: 110, align: 'right', render: money },
                    { title: '状态', dataIndex: 'status', width: 130, render: (v: string) => <Tag color="orange">{STATUS[v] || v}</Tag> },
                    { title: '操作', width: 260, render: (_v, r: any) => (
                      <div className="flex flex-wrap gap-1">
                        {r.status === 'PENDING_DEPT' && <Button size="small" onClick={() => run(() => bonusApi.deptApproveAnnual(r.id), '部门主管已通过')}>部门主管</Button>}
                        {r.status === 'PENDING_FINANCE' && <Button size="small" onClick={() => run(() => bonusApi.financeApproveAnnual(r.id), '财务主管已通过')}>财务主管</Button>}
                        {r.status === 'PENDING_MANAGEMENT' && <Button size="small" type="primary" onClick={() => run(() => bonusApi.managementApproveAnnual(r.id), '管理层已批准')}>管理层</Button>}
                      </div>
                    ) },
                  ]}
                />
              ),
            },
            {
              key: 'budget',
              label: `年度预算 ${budget.length}`,
              children: (
                <Table
                  size="small" rowKey="id" loading={loading} dataSource={budget} pagination={false}
                  columns={[
                    { title: '年度', dataIndex: 'budget_year', width: 80 },
                    { title: '建议预算', dataIndex: 'proposed_budget', width: 130, align: 'right', render: money },
                    { title: '状态', dataIndex: 'status', width: 160, render: (v: string) => <Tag color="orange">{STATUS[v] || v}</Tag> },
                    { title: '操作', width: 260, render: (_v, r: any) => (
                      <div className="flex flex-wrap gap-1">
                        {r.status === 'PENDING_FINANCE' && <Button size="small" onClick={() => run(() => budgetApi.approve(r.id, 'FINANCE'), '财务主管已通过')}>财务主管</Button>}
                        {r.status === 'PENDING_MANAGEMENT' && <Button size="small" onClick={() => run(() => budgetApi.approve(r.id, 'MANAGEMENT'), '管理层已通过')}>管理层</Button>}
                        {r.status === 'PENDING_SHAREHOLDER_CEO' && <Button size="small" type="primary" onClick={() => run(() => budgetApi.approve(r.id, 'SHAREHOLDER_CEO'), '股东会+CEO已确认')}>股东会+CEO</Button>}
                      </div>
                    ) },
                  ]}
                />
              ),
            },
          ]}
        />
      </Card>
    </div>
  );
}
