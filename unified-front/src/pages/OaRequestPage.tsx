import { useCallback, useEffect, useState } from 'react';
import { App, Button, Card, DatePicker, Form, Input, InputNumber, Modal, Select, Table, Tag } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { oaApi } from '@/api/oaApi';
import { orgApi } from '@/api/orgApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';

const STATUS: Record<string, { color: string; label: string }> = {
  PENDING: { color: 'orange', label: '审批中' },
  APPROVED: { color: 'green', label: '已通过' },
  REJECTED: { color: 'red', label: '已驳回' },
};

const TYPE: Record<string, string> = { LEAVE: '请假', PERMISSION: '权限申请', PROMOTION: '晋升申请', SALARY_ADJUST: '调薪申请', OTHER: '其他' };

const WRITEBACK_STATUS: Record<string, { color: string; label: string }> = {
  APPLIED: { color: 'green', label: '已回写' },
  RECORDED: { color: 'blue', label: '已记录' },
  NO_WRITEBACK: { color: 'default', label: '无回写' },
  PENDING_FINANCE: { color: 'orange', label: '待财务审批' },
  PENDING_MANAGEMENT: { color: 'blue', label: '待管理层审批' },
  APPROVED: { color: 'green', label: '已批准' },
  REJECTED: { color: 'red', label: '已驳回' },
};

const WRITEBACK_TYPE: Record<string, string> = {
  EMPLOYEE_PROMOTION: '晋升回写',
  PAYROLL_ADJUSTMENT: '工资调整单',
  LEAVE_RECORD: '请假记录',
  PERMISSION_RECORD: '权限记录',
  RECORD_ONLY: '仅记录',
};

const wbValue = (r: any, key: 'status' | 'type' | 'detail' | 'refId') => {
  const camel = {
    status: 'writebackStatus',
    type: 'writebackType',
    detail: 'writebackDetail',
    refId: 'writebackRefId',
  }[key];
  const snake = {
    status: 'writeback_status',
    type: 'writeback_type',
    detail: 'writeback_detail',
    refId: 'writeback_ref_id',
  }[key];
  const value = r?.[snake] ?? r?.[camel];
  return value === null || value === undefined || value === '' ? null : value;
};

export default function OaRequestPage() {
  const { message } = App.useApp();
  const role = useAuthStore((s) => s.user?.role || '');
  const canApprove = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SUPPLY_CHAIN', 'HR', 'DEPT_MANAGER', 'SALES_MANAGER', 'SALES_DIRECTOR'].includes(role);
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [comment, setComment] = useState('');
  const [positions, setPositions] = useState<any[]>([]);
  const [form] = Form.useForm();
  const requestType = Form.useWatch('requestType', form) || 'PERMISSION';

  const load = useCallback(() => {
    setLoading(true);
    oaApi.requests().then((res) => setRows(res.data.data || []))
      .catch(() => message.error('OA 申请加载失败')).finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);
  useEffect(() => {
    if (!open) return;
    orgApi.overview().then((res) => setPositions(res.data.data?.positions || [])).catch(() => undefined);
  }, [open]);

  const create = async () => {
    try {
      const v = await form.validateFields();
      setSaving(true);
      await oaApi.create({
        requestType: v.requestType,
        title: v.title,
        content: v.content,
        startDate: v.startDate ? v.startDate.format('YYYY-MM-DD') : null,
        endDate: v.endDate ? v.endDate.format('YYYY-MM-DD') : null,
        days: v.days,
        targetPositionId: v.targetPositionId,
        targetJobLevel: v.targetJobLevel,
        targetAmount: v.targetAmount,
        adjustmentType: v.adjustmentType,
        periodMonth: v.periodMonth,
        permissionCode: v.permissionCode,
      });
      message.success('申请已提交，按审批路由流转');
      setOpen(false);
      form.resetFields();
      load();
    } catch {
      // form error
    } finally {
      setSaving(false);
    }
  };

  const approve = async (id: number, decision: 'APPROVED' | 'REJECTED') => {
    try {
      await oaApi.approve(id, decision, comment);
      message.success(decision === 'APPROVED' ? '已通过当前节点' : '已驳回');
      setComment('');
      load();
    } catch (err: any) {
      message.error(err?.response?.data?.message || '审批失败，请检查当前角色或刷新后重试');
    }
  };

  const pending = rows.filter((r) => r.status === 'PENDING').length;
  const approved = rows.filter((r) => r.status === 'APPROVED').length;

  return (
    <div>
      <PageHeader
        title="OA 申请"
        subtitle="请假、权限、晋升、调薪在线提交；按路由由直属上级、部门负责人、HR、财务、CEO 分级审批"
        extra={<Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>提交申请</Button>}
      />
      <div className="report-page-kpis">
        <MetricCard label="全部申请" value={rows.length} />
        <MetricCard label="审批中" value={pending} tone="amber" />
        <MetricCard label="已通过" value={approved} tone="green" />
        <MetricCard label="权限申请" value={rows.filter((r) => r.request_type === 'PERMISSION').length} tone="blue" />
      </div>

      <Card className="!mt-4" title="OA 申请与审批" styles={{ body: { padding: 12 } }}>
        <div className="mb-3">
          <Input value={comment} onChange={(e) => setComment(e.target.value)} placeholder="审批意见（可选）" style={{ width: 360 }} />
        </div>
        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={rows}
          pagination={false}
          columns={[
            { title: '申请单', dataIndex: 'request_no', width: 160 },
            { title: '类型', dataIndex: 'request_type', width: 100, render: (v: string) => <Tag color="blue">{TYPE[v] || v}</Tag> },
            { title: '标题', dataIndex: 'title', ellipsis: true },
            { title: '申请人', dataIndex: 'applicant_name', width: 100 },
            { title: '部门', dataIndex: 'department_code', width: 80 },
            { title: '提交时间', dataIndex: 'submitted_at', width: 170, render: (v: string) => v ? String(v).replace('T', ' ').slice(0, 19) : '—' },
            { title: '当前审批人', dataIndex: 'current_approver', width: 120, render: (v: string, r: any) => r.status === 'PENDING' ? (v || r.current_step_role || '待分配') : '—' },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={STATUS[v]?.color}>{STATUS[v]?.label || v}</Tag> },
            {
              title: '回写状态',
              key: 'writebackStatus',
              width: 110,
              render: (_v: any, r: any) => {
                if (!['APPROVED', 'REJECTED'].includes(r.status)) return <span className="text-slate-400">—</span>;
                const status = wbValue(r, 'status');
                return status ? (
                  <Tag color={WRITEBACK_STATUS[status]?.color}>
                    {WRITEBACK_STATUS[status]?.label || status}
                  </Tag>
                ) : <span className="text-slate-400">—</span>;
              },
            },
            {
              title: '回写类型',
              key: 'writebackType',
              width: 110,
              render: (_v: any, r: any) => {
                if (!['APPROVED', 'REJECTED'].includes(r.status)) return <span className="text-slate-400">—</span>;
                const type = wbValue(r, 'type');
                return type ? (WRITEBACK_TYPE[type] || type) : '—';
              },
            },
            {
              title: '回写结果',
              key: 'writebackDetail',
              width: 220,
              ellipsis: true,
              render: (_v: any, r: any) => {
                if (!['APPROVED', 'REJECTED'].includes(r.status)) return <span className="text-slate-400">—</span>;
                const detail = wbValue(r, 'detail');
                return detail ? <span title={String(detail)}>{String(detail)}</span> : '—';
              },
            },
            {
              title: '回写引用',
              key: 'writebackRefId',
              width: 100,
              render: (_v: any, r: any) => {
                if (!['APPROVED', 'REJECTED'].includes(r.status)) return <span className="text-slate-400">—</span>;
                const refId = wbValue(r, 'refId');
                return refId ? String(refId) : '—';
              },
            },
            { title: '完成时间', dataIndex: 'finished_at', width: 170, render: (v: string) => v ? String(v).replace('T', ' ').slice(0, 19) : '—' },
            {
              title: '操作', width: 170, render: (_v, r: any) => r.status === 'PENDING' && canApprove ? (
                <div className="flex gap-1">
                  <Button size="small" type="primary" onClick={() => approve(r.id, 'APPROVED')}>通过</Button>
                  <Button size="small" danger onClick={() => approve(r.id, 'REJECTED')}>驳回</Button>
                </div>
              ) : <span className="text-slate-400">{r.status === 'PENDING' ? '待节点审批' : '已处理'}</span>,
            },
          ]}
        />
      </Card>

      <Modal title="提交 OA 申请" open={open} onCancel={() => setOpen(false)} onOk={create} confirmLoading={saving}>
        <Form form={form} layout="vertical" className="pt-2">
          <Form.Item name="requestType" label="申请类型" initialValue="PERMISSION">
            <Select options={[
              { label: '权限申请', value: 'PERMISSION' },
              { label: '请假', value: 'LEAVE' },
              { label: '晋升申请', value: 'PROMOTION' },
              { label: '调薪申请', value: 'SALARY_ADJUST' },
              { label: '其他行政事项', value: 'OTHER' },
            ]} />
          </Form.Item>
          <Form.Item name="title" label="标题" rules={[{ required: true }]}>
            <Input placeholder="例如：供应链成本查看权限申请" />
          </Form.Item>
          <Form.Item name="content" label="申请说明">
            <Input.TextArea rows={3} />
          </Form.Item>
          {requestType === 'PROMOTION' && (
            <>
              <Form.Item name="targetPositionId" label="目标岗位" rules={[{ required: true, message: '请选择目标岗位' }]}>
                <Select
                  showSearch
                  optionFilterProp="label"
                  onChange={(id) => {
                    const p = positions.find((x) => x.id === id);
                    if (p?.job_level) form.setFieldValue('targetJobLevel', p.job_level);
                  }}
                  options={positions.map((p) => ({
                    value: p.id,
                    label: `${p.name}（${p.code || p.id}·${p.job_level || '—'}）`,
                  }))}
                />
              </Form.Item>
              <Form.Item name="targetJobLevel" label="目标职级" rules={[{ required: true, message: '请选择目标职级' }]}>
                <Select options={['P4', 'P5', 'P6', 'P7', 'P8', 'P9'].map((x) => ({ value: x, label: x }))} />
              </Form.Item>
            </>
          )}
          {requestType === 'SALARY_ADJUST' && (
            <>
              <Form.Item name="targetAmount" label="调整金额（正数）" rules={[{ required: true, message: '请填写金额' }]}>
                <InputNumber min={0.01} precision={2} className="w-full" addonBefore="¥" />
              </Form.Item>
              <Form.Item name="adjustmentType" label="调整类型" initialValue="BONUS" rules={[{ required: true }]}>
                <Select options={[
                  { label: '奖金补发', value: 'BONUS' },
                  { label: '工资补发', value: 'SALARY' },
                  { label: '扣款/追回', value: 'CLAWBACK' },
                  { label: '其他扣款', value: 'DEDUCTION' },
                ]} />
              </Form.Item>
              <Form.Item name="periodMonth" label="归属期间 YYYY-MM" initialValue={new Date().toISOString().slice(0, 7)} rules={[{ required: true, pattern: /^\d{4}-\d{2}$/, message: '格式 YYYY-MM' }]}>
                <Input placeholder="2026-12" />
              </Form.Item>
            </>
          )}
          {requestType === 'PERMISSION' && (
            <Form.Item name="permissionCode" label="权限编码" rules={[{ required: true, message: '请填写权限编码' }, { pattern: /^[A-Za-z][A-Za-z0-9_.:-]{1,79}$/, message: '2-80位，字母开头' }]}>
              <Input placeholder="例如 SC_COST_VIEW / FIN_VOUCHER_EXPORT" />
            </Form.Item>
          )}
          {requestType === 'LEAVE' && (
            <>
              <Form.Item name="startDate" label="开始日期">
                <DatePicker className="w-full" />
              </Form.Item>
              <Form.Item name="endDate" label="结束日期">
                <DatePicker className="w-full" />
              </Form.Item>
              <Form.Item name="days" label="天数">
                <InputNumber min={0.5} step={0.5} className="w-full" />
              </Form.Item>
            </>
          )}
        </Form>
      </Modal>
    </div>
  );
}
