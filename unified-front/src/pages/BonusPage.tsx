import { useCallback, useEffect, useState } from 'react';
import { App, Alert, Button, Card, Input, Modal, Table, Tabs, Tag } from 'antd';
import { CalculatorOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { bonusApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';

const RATING_STATUS: Record<string, { color: string; label: string }> = {
  PENDING_DEPT: { color: 'orange', label: '待部门主管' },
  PENDING_FINANCE: { color: 'blue', label: '待财务主管' },
  APPROVED: { color: 'green', label: '已批准' },
};

const ANNUAL_STATUS: Record<string, { color: string; label: string }> = {
  PENDING_DEPT: { color: 'orange', label: '待部门主管' },
  PENDING_FINANCE: { color: 'blue', label: '待财务主管' },
  PENDING_MANAGEMENT: { color: 'purple', label: '待管理层' },
  APPROVED: { color: 'green', label: '已批准' },
};

const DEPT_STATUS: Record<string, { color: string; label: string }> = {
  CALCULATED: { color: 'default', label: '已计算' },
  PENDING_FINANCE: { color: 'orange', label: '待财务审批' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  PENDING_PAYROLL: { color: 'purple', label: '已推送工资调整' },
};

function money(v: any) {
  return `¥${Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 })}`;
}

export default function BonusPage() {
  const { message } = App.useApp();
  const role = (useAuthStore((s) => s.user?.role) || '').toUpperCase();
  const canFinance = role === 'FINANCE' || role === 'ADMIN';
  const [data, setData] = useState<any>(null);
  const [deptRows, setDeptRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [rejectTarget, setRejectTarget] = useState<any>(null);
  const [rejectReason, setRejectReason] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    Promise.all([
      bonusApi.overview('2026-11', 2026),
      bonusApi.department('2026-11'),
    ])
      .then(([overviewRes, deptRes]) => {
        setData(overviewRes.data.data);
        setDeptRows(deptRes.data.data || []);
      })
      .catch((err: any) => message.error(err?.response?.data?.message || '绩效奖金数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const run = async (fn: () => Promise<any>, ok: string) => {
    try {
      const res = await fn();
      const result = res?.data?.data;
      if (ok === '__DEPT_GENERATE__') {
        message.success(
          result?.updated
            ? `部门奖金已重算：更新 ${result.updated} 条`
            : (result?.reason || '该期间无可计算的 CALCULATED 部门奖金记录'),
        );
      } else if (ok === '__DEPT_PUSH__') {
        message.success(
          `部门奖金已推送工资调整：推送 ${result?.pushed ?? 0} 条，跳过 ${result?.skippedNoEmployee ?? 0} 条`,
        );
      } else {
        message.success(ok);
      }
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.message || '操作失败，请检查当前角色');
    }
  };

  const monthly = data?.monthly || [];
  const annual = data?.annual || [];
  const annualRows = data?.annualRows || [];
  const ratings = data?.ratings || [];
  const departmentRows = deptRows.length ? deptRows : (data?.departmentBonus || []);
  const submitReject = async () => {
    if (!rejectTarget) return;
    if (!rejectReason.trim()) {
      message.warning('驳回原因不能为空');
      return;
    }
    try {
      await bonusApi.rejectDepartment(rejectTarget.id, rejectReason.trim());
      message.success('部门奖金已驳回');
      setRejectTarget(null);
      setRejectReason('');
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.message || '驳回失败');
    }
  };

  return (
    <div>
      <PageHeader
        title="绩效奖金"
        subtitle="月度奖金逐月发放 + 年终奖年度发放；评级调整需部门主管与财务主管审批"
        extra={<Tag color="purple">奖金计算</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="本月月度奖金" value={money(monthly.reduce((s: number, r: any) => s + Number(r.bonusAmount || 0), 0))} tone="violet" />
        <MetricCard label="非销售部门奖金" value={money(departmentRows.reduce((s: number, r: any) => s + Number(r.amount || 0), 0))} tone="blue" />
        <MetricCard label="待审批评级" value={ratings.filter((r: any) => r.status !== 'APPROVED').length} tone="amber" />
        <MetricCard label="年终奖待审批" value={annualRows.filter((r: any) => r.status !== 'APPROVED').length} tone="red" />
      </div>

      <Alert
        className="!mt-4"
        type="info"
        showIcon
        icon={<CalculatorOutlined />}
        message="奖金计算公式"
        description={
          <div className="text-sm leading-7">
            <div>{data?.formula?.monthly}</div>
            <div>{data?.formula?.annual}</div>
            <div>评级系数：{data?.formula?.gradeFactor}</div>
          </div>
        }
      />

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <Tabs
          items={[
            {
              key: 'monthly',
              label: '月度奖金',
              children: (
                <>
                  {canFinance && (
                    <div className="flex justify-end mb-2">
                      <Button icon={<ThunderboltOutlined />} onClick={() => run(() => bonusApi.generateMonthly('2026-11'), '月度奖金已生成')}>生成本月奖金</Button>
                    </div>
                  )}
                  <Table
                    size="small"
                    rowKey="repId"
                    loading={loading}
                    dataSource={monthly}
                    pagination={false}
                    columns={[
                      { title: '销售代表', dataIndex: 'repName', width: 110 },
                      { title: '大区', dataIndex: 'regionName', width: 100 },
                      { title: '销售额', dataIndex: 'salesAmount', width: 120, align: 'right', render: money },
                      { title: '回款率', dataIndex: 'collectionRate', width: 90, align: 'right', render: (v: any) => `${v}%` },
                      { title: '毛利率', dataIndex: 'grossMargin', width: 90, align: 'right', render: (v: any) => `${v}%` },
                      { title: '评级', dataIndex: 'grade', width: 70, render: (v: string) => <Tag color="purple">{v}</Tag> },
                      { title: '回款系数', dataIndex: 'collectionFactor', width: 90, align: 'right' },
                      { title: '评级系数', dataIndex: 'gradeFactor', width: 90, align: 'right' },
                      { title: '月度奖金', dataIndex: 'bonusAmount', width: 110, align: 'right', render: money },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'department',
              label: '部门绩效奖金',
              children: (
                <>
                  <Alert
                    className="!mb-3"
                    type="info"
                    showIcon
                    message={data?.departmentFormula}
                    description="销售代表按月度销售额/回款/毛利计算；财务、供应链、研发、管理层按岗位绩效基数和部门 KPI 计算，不走 ToB 销售额公式。"
                  />
                  {canFinance && (
                    <div className="flex flex-wrap justify-end gap-2 mb-2">
                      <Button
                        icon={<ThunderboltOutlined />}
                        onClick={() => run(() => bonusApi.generateDepartment('2026-11'), '__DEPT_GENERATE__')}
                      >
                        生成/重算部门奖金
                      </Button>
                      <Button
                        type="primary"
                        onClick={() => run(() => bonusApi.pushDepartmentPayroll('2026-11'), '__DEPT_PUSH__')}
                      >
                        推送工资调整
                      </Button>
                    </div>
                  )}
                  <Table
                    size="small"
                    rowKey="id"
                    loading={loading}
                    dataSource={departmentRows}
                    pagination={false}
                    scroll={{ x: 1320 }}
                    locale={{ emptyText: '本月暂无部门奖金记录' }}
                    columns={[
                      { title: '部门', dataIndex: 'department_name', width: 130 },
                      { title: '人员/团队', dataIndex: 'employee_name', width: 120 },
                      { title: 'KPI 得分', dataIndex: 'kpi_score', width: 100, align: 'right' },
                      { title: '岗位基数', dataIndex: 'base_amount', width: 110, align: 'right', render: money },
                      { title: '系数', dataIndex: 'coefficient', width: 80, align: 'right' },
                      { title: '部门奖金', dataIndex: 'amount', width: 110, align: 'right', render: money },
                      { title: '状态', dataIndex: 'status', width: 130, render: (v: string) => <Tag color={DEPT_STATUS[v]?.color}>{DEPT_STATUS[v]?.label || v}</Tag> },
                      { title: '审批人', dataIndex: 'approved_by', width: 100, render: (v: string) => v || '—' },
                      { title: '驳回原因', dataIndex: 'reject_reason', width: 140, ellipsis: true, render: (v: string) => v || '—' },
                      {
                        title: '操作',
                        width: 240,
                        render: (_v: any, r: any) => (
                          <div className="flex flex-wrap gap-1">
                            {canFinance && r.status === 'CALCULATED' && (
                              <Button size="small" onClick={() => run(() => bonusApi.submitDepartment(r.id), '部门奖金已提交财务审批')}>提交</Button>
                            )}
                            {canFinance && ['CALCULATED', 'PENDING_FINANCE'].includes(r.status) && (
                              <Button size="small" type="primary" onClick={() => run(() => bonusApi.approveDepartment(r.id), '部门奖金已批准')}>审批通过</Button>
                            )}
                            {canFinance && ['CALCULATED', 'PENDING_FINANCE', 'APPROVED'].includes(r.status) && (
                              <Button
                                size="small"
                                danger
                                onClick={() => {
                                  setRejectReason('');
                                  setRejectTarget(r);
                                }}
                              >
                                驳回
                              </Button>
                            )}
                            {!canFinance && ['PENDING_FINANCE', 'APPROVED'].includes(r.status) && (
                              <span className="text-slate-400 text-xs">仅财务可操作</span>
                            )}
                          </div>
                        ),
                      },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'annual',
              label: '年终奖',
              children: (
                <>
                  {canFinance && (
                    <div className="flex justify-end mb-2">
                      <Button icon={<ThunderboltOutlined />} onClick={() => run(() => bonusApi.generateAnnual(2026), '年终奖已生成，进入部门主管审批')}>生成年度年终奖</Button>
                    </div>
                  )}
                  <Table
                    size="small"
                    rowKey="repId"
                    dataSource={annual}
                    pagination={false}
                    columns={[
                      { title: '销售代表', dataIndex: 'repName', width: 110 },
                      { title: '年度销售额', dataIndex: 'salesAmount', width: 120, align: 'right', render: money },
                      { title: '年度毛利', dataIndex: 'grossProfit', width: 120, align: 'right', render: money },
                      { title: '年度评级', dataIndex: 'annualGrade', width: 90, render: (v: string) => <Tag color="purple">{v}</Tag> },
                      { title: '年终奖试算', dataIndex: 'amount', width: 120, align: 'right', render: money },
                    ]}
                  />
                  <div className="mt-4 text-sm font-semibold text-slate-700">年终奖发放审批</div>
                  <Table
                    className="mt-2"
                    size="small"
                    rowKey="id"
                    dataSource={annualRows}
                    pagination={false}
                    locale={{ emptyText: '尚未生成年终奖记录' }}
                    columns={[
                      { title: '销售代表', dataIndex: 'rep_name', width: 110 },
                      { title: '年度', dataIndex: 'year', width: 80 },
                      { title: '金额', dataIndex: 'amount', width: 110, align: 'right', render: money },
                      { title: '状态', dataIndex: 'status', width: 120, render: (v: string) => <Tag color={ANNUAL_STATUS[v]?.color}>{ANNUAL_STATUS[v]?.label || v}</Tag> },
                      {
                        title: '操作', width: 320, render: (_v, r: any) => (
                          <div className="flex flex-wrap gap-1">
                            {r.status === 'PENDING_DEPT' && <Button size="small" onClick={() => run(() => bonusApi.deptApproveAnnual(r.id), '部门主管已通过')}>部门主管</Button>}
                            {r.status === 'PENDING_FINANCE' && <Button size="small" onClick={() => run(() => bonusApi.financeApproveAnnual(r.id), '财务主管已通过')}>财务主管</Button>}
                            {r.status === 'PENDING_MANAGEMENT' && <Button size="small" type="primary" onClick={() => run(() => bonusApi.managementApproveAnnual(r.id), '管理层已批准')}>管理层</Button>}
                          </div>
                        ),
                      },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'rating',
              label: '绩效评级调整',
              children: (
                <Table
                  size="small"
                  rowKey="id"
                  dataSource={ratings}
                  pagination={false}
                  locale={{ emptyText: '暂无评级调整' }}
                  columns={[
                    { title: '销售代表', dataIndex: 'rep_name', width: 110 },
                    { title: '期间', dataIndex: 'period_month', width: 110 },
                    { title: '原评级', dataIndex: 'old_grade', width: 80 },
                    { title: '申请评级', dataIndex: 'new_grade', width: 90, render: (v: string) => <Tag color="purple">{v}</Tag> },
                    { title: '原因', dataIndex: 'reason', ellipsis: true },
                    { title: '状态', dataIndex: 'status', width: 120, render: (v: string) => <Tag color={RATING_STATUS[v]?.color}>{RATING_STATUS[v]?.label || v}</Tag> },
                    {
                      title: '操作', width: 220, render: (_v, r: any) => (
                        <div className="flex gap-1">
                          {r.status === 'PENDING_DEPT' && <Button size="small" onClick={() => run(() => bonusApi.deptApproveRating(r.id), '部门主管已通过')}>部门主管</Button>}
                          {r.status === 'PENDING_FINANCE' && <Button size="small" type="primary" onClick={() => run(() => bonusApi.financeApproveRating(r.id), '财务主管已批准')}>财务主管</Button>}
                        </div>
                      ),
                    },
                  ]}
                />
              ),
            },
          ]}
        />
      </Card>

      <Modal
        title="驳回部门奖金"
        open={!!rejectTarget}
        onCancel={() => setRejectTarget(null)}
        onOk={submitReject}
        okButtonProps={{ danger: true }}
      >
        <div className="mb-2 text-sm text-slate-600">
          部门：{rejectTarget?.department_name}，人员/团队：{rejectTarget?.employee_name}
        </div>
        <Input.TextArea
          rows={3}
          placeholder="驳回原因（必填）"
          value={rejectReason}
          onChange={(e) => setRejectReason(e.target.value)}
        />
      </Modal>
    </div>
  );
}
