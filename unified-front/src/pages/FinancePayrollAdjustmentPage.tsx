import { useCallback, useEffect, useState } from 'react';
import { App, Button, Card, Form, Input, InputNumber, Modal, Select, Table, Tag } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { payrollApi } from '@/api/financeWorkflowApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const STATUS: Record<string, { color: string; label: string }> = {
  DRAFT: { color: 'default', label: '草稿' },
  PENDING: { color: 'orange', label: '待审批' },
  PENDING_FINANCE: { color: 'orange', label: '待财务主管' },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
  CANCELLED: { color: 'default', label: '已取消' },
};

export default function FinancePayrollAdjustmentPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();

  const load = useCallback(() => {
    setLoading(true);
    payrollApi.overview('2026-11')
      .then((res) => setData(res.data.data))
      .catch(() => message.error('工资调整数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const approve = async (id: number, stage: 'finance' | 'management') => {
    try {
      if (stage === 'finance') await payrollApi.financeApproveAdjustment(id);
      else await payrollApi.managementApproveAdjustment(id);
      message.success(stage === 'finance' ? '财务主管已通过，待管理层审批' : '管理层已批准');
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.message || '审批失败，请检查当前角色或刷新后重试');
    }
  };

  const reject = async (id: number, stage: 'finance' | 'management') => {
    try {
      if (stage === 'finance') await payrollApi.financeRejectAdjustment(id, '财务主管驳回');
      else await payrollApi.managementRejectAdjustment(id, '管理层驳回');
      message.success('已驳回');
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.message || '驳回失败');
    }
  };

  const create = async () => {
    try {
      const v = await form.validateFields();
      setSaving(true);
      await payrollApi.createAdjustment({
        employeeId: v.employeeId,
        amount: v.amount,
        adjustmentType: v.adjustmentType,
        reason: v.reason,
        periodMonth: '2026-11',
      });
      message.success('调整单已创建，进入财务主管审批');
      setOpen(false);
      form.resetFields();
      load();
    } catch {
      // form validation
    } finally {
      setSaving(false);
    }
  };

  const rows = data?.adjustments || [];
  const pendingFinance = rows.filter((r: any) => r.status === 'PENDING_FINANCE').length;
  const pendingManagement = rows.filter((r: any) => r.status === 'PENDING_MANAGEMENT').length;
  const approved = rows.filter((r: any) => r.status === 'APPROVED').length;

  return (
    <div>
      <PageHeader
        title="工资调整"
        subtitle="调整金额/奖金补发先由财务主管审批，再由管理层审批；通过后进入工资支付"
        extra={<Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>新建调整单</Button>}
      />
      <div className="report-page-kpis">
        <MetricCard label="待财务主管" value={pendingFinance} tone="amber" />
        <MetricCard label="待管理层" value={pendingManagement} tone="blue" />
        <MetricCard label="已批准" value={approved} tone="green" />
        <MetricCard label="全部调整单" value={rows.length} />
      </div>

      <Card className="!mt-4" title="审批规则" styles={{ body: { padding: 14 } }}>
        <div className="text-sm text-slate-600 leading-7">
          工资调整采用<strong>两层审批</strong>：
          <Tag color="orange" className="!mx-1">财务主管</Tag>
          →
          <Tag color="blue" className="!mx-1">管理层</Tag>
          → 批准后进入“工资支付”的月度待支付确认表。
          财务主管只负责金额/口径复核，管理层负责最终批准；未批准调整不得进入支付批次。
        </div>
      </Card>

      <Card className="!mt-4" title="工资调整单" styles={{ body: { padding: 12 } }}>
        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={rows}
          pagination={{ pageSize: 10, showSizeChanger: false }}
          columns={[
            { title: '调整单', dataIndex: 'adjustment_no', width: 180 },
            { title: '员工', dataIndex: 'employee_name', width: 100 },
            { title: '大区/部门', width: 150, render: (_v, r: any) => `${r.region_name || '—'} / ${r.department_name || '—'}` },
            { title: '类型', dataIndex: 'adjustment_type', width: 100 },
            { title: '金额', dataIndex: 'amount', width: 100, align: 'right', render: (v: any) => `¥${Number(v || 0).toLocaleString()}` },
            { title: '原因', dataIndex: 'reason', ellipsis: true },
            { title: '状态', dataIndex: 'status', width: 120, render: (v: string) => <Tag color={STATUS[v]?.color}>{STATUS[v]?.label || v}</Tag> },
            {
              title: '操作', width: 150, render: (_v, r: any) => (
                <div className="flex gap-1">
                  {r.status === 'PENDING_FINANCE' && <Button size="small" onClick={() => approve(r.id, 'finance')}>财务通过</Button>}
                  {r.status === 'PENDING_MANAGEMENT' && <Button size="small" type="primary" onClick={() => approve(r.id, 'management')}>管理层批准</Button>}
                  {r.status === 'PENDING_FINANCE' && <Button size="small" danger onClick={() => reject(r.id, 'finance')}>驳回</Button>}
                  {r.status === 'PENDING_MANAGEMENT' && <Button size="small" danger onClick={() => reject(r.id, 'management')}>驳回</Button>}
                </div>
              ),
            },
          ]}
        />
      </Card>

      <Modal title="新建工资调整单" open={open} onCancel={() => setOpen(false)} onOk={create} confirmLoading={saving}>
        <Form form={form} layout="vertical" className="pt-2">
          <Form.Item name="employeeId" label="员工 ID" rules={[{ required: true }]}>
            <InputNumber min={1} className="w-full" placeholder="例如 1（陈静）" />
          </Form.Item>
          <Form.Item name="adjustmentType" label="调整类型" initialValue="BONUS">
            <Select options={[
              { label: '奖金补发', value: 'BONUS' },
              { label: '工资补发', value: 'SALARY' },
              { label: '扣款/追回', value: 'CLAWBACK' },
            ]} />
          </Form.Item>
          <Form.Item name="amount" label="调整金额" rules={[{ required: true }]}>
            <InputNumber min={0} precision={2} className="w-full" addonBefore="¥" />
          </Form.Item>
          <Form.Item name="reason" label="调整原因">
            <Input.TextArea rows={3} />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}
