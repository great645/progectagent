import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Button, Card, Checkbox, Descriptions, Modal, Steps, Table, Tag } from 'antd';
import { CheckCircleOutlined, SendOutlined } from '@ant-design/icons';
import { payrollApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const BATCH_STATUS: Record<string, { color: string; label: string }> = {
  DRAFT: { color: 'default', label: '待提交' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  APPROVED: { color: 'blue', label: '已批准待发放' },
  DISPATCHED: { color: 'green', label: '已投送财会' },
};

export default function PayrollPaymentPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [checked, setChecked] = useState(false);
  const [detail, setDetail] = useState<any>(null);
  const [selectedGroupKey, setSelectedGroupKey] = useState<string | null>(null);

  const load = useCallback(() => {
    setLoading(true);
    payrollApi.overview('2026-11')
      .then((res) => setData(res.data.data))
      .catch(() => message.error('工资支付数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const groups = useMemo(() => {
    const map = new Map<string, any>();
    for (const item of data?.candidates || []) {
      const key = `${item.region_name || '未分配大区'} / ${item.department_name || '未分配部门'}`;
      if (!map.has(key)) map.set(key, { key, region: item.region_name || '未分配大区', department: item.department_name || '未分配部门', amount: 0, people: [] });
      const group = map.get(key);
      group.amount += Number(item.amount || 0);
      group.people.push({
        key: `person-${item.adjustment_id}`,
        person: item.employee_name || '未绑定员工',
        employeeNo: item.employee_no,
        amount: item.amount,
        reason: item.reason,
        adjustmentNo: item.adjustment_no,
      });
    }
    return Array.from(map.values());
  }, [data]);

  const total = groups.reduce((s, g) => s + g.amount, 0);
  const selectedGroup = groups.find((g) => g.key === selectedGroupKey) || groups[0];

  useEffect(() => {
    if (groups.length > 0 && !selectedGroupKey) setSelectedGroupKey(groups[0].key);
  }, [groups, selectedGroupKey]);

  const createAndSubmit = async () => {
    if (!checked) {
      message.warning('请先确认本月待支付明细');
      return;
    }
    try {
      const created = await payrollApi.createBatch('2026-11');
      if (!created.data.data?.created) {
        message.warning(created.data.data?.reason || '没有可支付记录');
        return;
      }
      await payrollApi.submitBatch(created.data.data.batchId);
      message.success(`已生成批次 ${created.data.data.batchNo}，已提交财务主管`);
      setChecked(false);
      load();
    } catch {
      message.error('生成支付批次失败');
    }
  };

  const action = async (id: number, type: 'approve' | 'dispatch') => {
    try {
      if (type === 'approve') await payrollApi.financeApproveBatch(id);
      else await payrollApi.dispatchBatch(id);
      message.success(type === 'approve' ? '财务主管已批准' : '已投送财会统一发放');
      load();
    } catch {
      message.error('操作失败，请检查当前角色');
    }
  };

  const openDetail = async (id: number) => {
    try {
      const res = await payrollApi.batch(id);
      setDetail(res.data.data);
    } catch {
      message.error('批次明细加载失败');
    }
  };

  const batches = data?.batches || [];
  const pendingAmount = data?.summary?.approvedUnpaid || 0;

  return (
    <div>
      <PageHeader
        title="工资支付"
        subtitle="先确认本月待支付整体金额与人员分类，再提交财务主管审批，审批通过后投送财会统一发放"
        extra={<Tag color="blue">月度工资发放</Tag>}
      />
      <div className="report-page-kpis">
        <MetricCard label="待支付总额" value={`¥${Number(pendingAmount).toLocaleString()}`} tone="red" />
        <MetricCard label="待支付人数" value={data?.summary?.candidateCount ?? 0} tone="amber" />
        <MetricCard label="待审批批次" value={batches.filter((b: any) => b.status === 'PENDING_FINANCE').length} tone="blue" />
        <MetricCard label="已投送财会" value={batches.filter((b: any) => b.status === 'DISPATCHED').length} tone="green" />
      </div>

      <Card className="!mt-4" title="工资支付流程" styles={{ body: { padding: 14 } }}>
        <Steps
          size="small"
          current={0}
          items={[
            { title: '确认待支付明细', description: '大区/部门/人员' },
            { title: '财务主管审批', description: '核对总额与人员' },
            { title: '投送财会', description: '统一发放工资' },
          ]}
        />
      </Card>

      <Card className="!mt-4" title={`2026-11 待支付确认表（${groups.length} 个部门组，共 ¥${total.toLocaleString()}）`} styles={{ body: { padding: 12 } }}>
        <Table
          size="small"
          rowKey="key"
          loading={loading}
          dataSource={groups}
          pagination={false}
          rowClassName={(r: any) => r.key === selectedGroup?.key ? 'bg-blue-50' : ''}
          onRow={(r: any) => ({ onClick: () => setSelectedGroupKey(r.key) })}
          columns={[
            { title: '大区', dataIndex: 'region', width: 130 },
            { title: '部门', dataIndex: 'department', width: 140 },
            { title: '人数', width: 80, render: (_v, r: any) => r.people?.length || 0 },
            { title: '待支付金额', dataIndex: 'amount', align: 'right', render: (v: any) => `¥${Number(v || 0).toLocaleString()}` },
            { title: '操作', width: 100, render: (_v, r: any) => <Button size="small" onClick={(e) => { e.stopPropagation(); setSelectedGroupKey(r.key); }}>查看人员</Button> },
          ]}
        />
        {selectedGroup && (
          <div className="mt-3 rounded border border-slate-200">
            <div className="border-b border-slate-100 bg-slate-50 px-3 py-2 text-xs font-semibold text-slate-600">
              {selectedGroup.region} / {selectedGroup.department} · 人员明细
            </div>
            <Table
              size="small"
              rowKey="key"
              pagination={false}
              dataSource={selectedGroup.people}
              columns={[
                { title: '人员', dataIndex: 'person', width: 120 },
                { title: '工号', dataIndex: 'employeeNo', width: 120 },
                { title: '调整单', dataIndex: 'adjustmentNo', width: 180 },
                { title: '金额', dataIndex: 'amount', width: 100, align: 'right', render: (v: any) => `¥${Number(v || 0).toLocaleString()}` },
                { title: '原因', dataIndex: 'reason' },
              ]}
            />
          </div>
        )}
        <div className="mt-3 flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 pt-3">
          <Checkbox checked={checked} onChange={(e) => setChecked(e.target.checked)}>
            我已核对本月待支付明细、人员和金额
          </Checkbox>
          <Button type="primary" icon={<SendOutlined />} onClick={createAndSubmit} disabled={!checked || total <= 0}>
            生成确认批次并提交财务主管
          </Button>
        </div>
      </Card>

      <Card className="!mt-4" title="支付批次" styles={{ body: { padding: 12 } }}>
        <Table
          size="small"
          rowKey="id"
          dataSource={batches}
          pagination={false}
          columns={[
            { title: '批次号', dataIndex: 'batch_no', width: 180 },
            { title: '期间', dataIndex: 'period_month', width: 120 },
            { title: '人数', dataIndex: 'line_count', width: 80, align: 'right' },
            { title: '金额', dataIndex: 'total_amount', width: 110, align: 'right', render: (v: any) => `¥${Number(v || 0).toLocaleString()}` },
            { title: '状态', dataIndex: 'status', width: 120, render: (v: string) => <Tag color={BATCH_STATUS[v]?.color}>{BATCH_STATUS[v]?.label || v}</Tag> },
            {
              title: '操作', width: 260, render: (_v, r: any) => (
                <div className="flex flex-wrap gap-1">
                  <Button size="small" onClick={() => openDetail(r.id)}>明细</Button>
                  {r.status === 'PENDING_FINANCE' && <Button size="small" type="primary" icon={<CheckCircleOutlined />} onClick={() => action(r.id, 'approve')}>财务主管批准</Button>}
                  {r.status === 'APPROVED' && <Button size="small" type="primary" onClick={() => action(r.id, 'dispatch')}>投送财会</Button>}
                </div>
              ),
            },
          ]}
        />
      </Card>

      <Modal title={detail?.batch_no || '批次明细'} open={!!detail} onCancel={() => setDetail(null)} footer={null} width={900}>
        {detail && (
          <>
            <Descriptions size="small" column={3} bordered>
              <Descriptions.Item label="期间">{detail.period_month}</Descriptions.Item>
              <Descriptions.Item label="人数">{detail.line_count}</Descriptions.Item>
              <Descriptions.Item label="金额">¥{Number(detail.total_amount || 0).toLocaleString()}</Descriptions.Item>
              <Descriptions.Item label="状态" span={3}>{BATCH_STATUS[detail.status]?.label || detail.status}</Descriptions.Item>
            </Descriptions>
            <Table
              className="mt-3"
              size="small"
              rowKey="id"
              dataSource={detail.lines || []}
              pagination={false}
              columns={[
                { title: '大区', dataIndex: 'region_name', width: 110 },
                { title: '部门', dataIndex: 'department_name', width: 120 },
                { title: '人员', dataIndex: 'employee_name', width: 100 },
                { title: '金额', dataIndex: 'amount', width: 100, align: 'right', render: (v: any) => `¥${Number(v || 0).toLocaleString()}` },
              ]}
            />
          </>
        )}
      </Modal>
    </div>
  );
}
