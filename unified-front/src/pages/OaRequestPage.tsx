import request from '@/api/request';
import { useLocation, useNavigate } from 'react-router-dom';
import { useApprovalFilter } from '@/utils/useApprovalFilter';
import { useDecision } from '@/components/enterprise/Decision';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, App, AutoComplete, Button, Card, DatePicker, Form, Input, InputNumber, Modal, Segmented, Select, Table, Tag } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { oaApi } from '@/api/oaApi';
import { orgApi } from '@/api/orgApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const STATUS: Record<string, { color: string; label: string }> = {
  PENDING: { color: 'orange', label: '审批中' },
  APPROVED: { color: 'green', label: '已通过' },
  REJECTED: { color: 'red', label: '已驳回' },
};

const TYPE: Record<string, string> = { LEAVE: '请假', PERMISSION: '权限申请', PROMOTION: '晋升申请', SALARY_ADJUST: '调薪申请', OTHER: '其他' };

const downstream: Record<string, string> = {
  PENDING_DIRECT_MANAGER: '待直属上级审核', PENDING_DEPT_MANAGER: '待部门主管审核',
  PENDING_FINANCE: '待财务审核', PENDING_MANAGEMENT: '待管理层审核', PENDING: '审批中',
  DRAFT: '草稿', APPROVED: '审核通过', DISPATCHED: '已登记投送，待回执', PAID: '已登记支付回执',
  FAILED: '处理失败，请财务核查', CANCELLED: '已取消', REJECTED: '已驳回',
};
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

// randomUUID is unavailable on plain HTTP intranets. getRandomValues works there too.
function newSubmissionKey(): string {
  if (crypto.randomUUID) return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, n => n.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

export default function OaRequestPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const [correction, setCorrection] = useState('');
  const [receipt, setReceipt] = useState('');
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const version = useRef(0);
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [query, setQuery] = useApprovalFilter<string>('query', '');
  const submitting = useRef(false);
  const draft = useRef<{ body: string; key: string } | null>(null);
  const [filter, setFilter] = useApprovalFilter<string>('status', '');
  const location = useLocation();
  const navigate = useNavigate();
  const [own, setOwn] = useApprovalFilter<string>('scope', '');
  useEffect(() => {
    const view = new URLSearchParams(location.search).get('view');
    if (view !== 'rejected' && view !== 'pending') return;
    setOwn('my');
    setFilter(view.toUpperCase());
    setQuery(location.state?.locate || '');
    navigate(location.pathname, { replace: true });
  }, [location.key]);
  const visible = rows.filter(row => (!filter || row.status === filter) &&
    [row.request_no, row.title, row.applicant_name, TYPE[row.request_type]].join(' ').toLowerCase().includes(query.trim().toLowerCase()));
  const [positions, setPositions] = useState<any[]>([]);
  const [form] = Form.useForm();
  const requestType = Form.useWatch('requestType', form) || 'PERMISSION';

  const load = useCallback(() => {
    const current = ++version.current;
    setLoading(true);
    setLoadError('');
    oaApi.requests(own ? 'my' : undefined).then((res) => { if (current === version.current) setRows(res.data.data || []); })
      .catch(() => {
        if (current === version.current) { setRows([]); setLoadError('申请记录未载入，暂时无法核对处理状态'); }
      }).finally(() => { if (current === version.current) setLoading(false); });
  }, [own]);

  // Returning from the tray can change the request status without changing scope.
  useEffect(() => { load(); }, [load, location.key]);
  const [handover,setHandover]=useState<any[]>([]);
  const [signing,setSigning]=useState<any>();
  const [signNote,setSignNote]=useState('');
  const [handoverFailed,setHandoverFailed]=useState(false);
  const loadHandover=useCallback(async()=>{
    try {setHandover((await request.get('/reviews/handover')).data.data);setHandoverFailed(false)}
    catch {setHandover([]);setHandoverFailed(true)}
  },[]);
  useEffect(()=>{void loadHandover()},[loadHandover,location.key]);
  useEffect(() => {
    if (!open || requestType !== 'PROMOTION') return;
    orgApi.overview().then((res) => setPositions(res.data.data?.positions || [])).catch(() => undefined);
  }, [open, requestType]);

  const create = async () => {
    if (submitting.current) return;
    submitting.current = true;
    try {
      const v = await form.validateFields();
      setSaving(true);
      const body = {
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
      };
      // A retry of the same draft reuses its key even if the first response was lost.
      const snapshot = JSON.stringify(body);
      if (draft.current?.body !== snapshot) draft.current = { body: snapshot, key: newSubmissionKey() };
      const result = await oaApi.create({ ...body, submissionKey: draft.current.key });
      if (correction) {
        setOwn('my');
        setQuery(result.data.data.requestNo || '');
        setFilter('');
        setCorrection('');
      }
      setReceipt(result.data.data.requestNo || '');
      draft.current = null;
      message.success((result.data.data.replayed ? '已确认原申请 ' : '申请已提交 ') + (result.data.data.requestNo || ''));
      setOpen(false);
      form.resetFields();
      load();
    } catch (err: any) {
      if (!err?.errorFields && !err?.response?.data?.message) {
        message.error(err?.isAxiosError ? '未收到确认，请重试本次提交或刷新核对' : err?.message || '申请未提交');
      }
    } finally {
      submitting.current = false;
      setSaving(false);
    }
  };

  const approve = async (id: number, decision: 'APPROVED' | 'REJECTED', comment: string) => {
    try {
      const { data: { data: result } } = await oaApi.approve(id, decision, comment);
      message.success(decision === 'REJECTED' ? '已驳回' : result?.status === 'APPROVED'
        ? '已完成终审，展开申请查看处理结果' : '已通过当前节点，等待下一步审批');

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
        subtitle="按单号或标题查找申请，展开行查看申请内容和业务回写结果。"
        extra={<Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>发起申请</Button>}
      />
      {handoverFailed&&<Alert type="warning" message="交接清单暂不可用" action={<Button onClick={loadHandover}>重试</Button>}/>}
      {handover.map(r=><Card key={r.id} size="small" title={'待签收 · '+r.source_key+' · '+r.reference}
        extra={<Button onClick={()=>{setSigning(r);setSignNote('')}}>核对交接</Button>}>{r.handover_items}</Card>)}
      <Modal open={!!signing} title="确认已接收交接事项" okText="本人签收" okButtonProps={{disabled:!signNote.trim()}}
        onCancel={()=>setSigning(undefined)} onOk={async()=>{
          try{await request.post('/reviews/handover/'+signing.id,{note:signNote});setSigning(undefined);await loadHandover()}
          catch{message.error('签收失败，请刷新后核对接收人和任务状态')}
        }}>
        <p>{signing?.handover_items}</p>
        <Input.TextArea placeholder="接收说明或凭证" maxLength={500} value={signNote} onChange={e=>setSignNote(e.target.value)}/>
      </Modal>
      <div className="report-page-kpis">
        <MetricCard label="全部申请" value={rows.length} />
        <MetricCard label="审批中" value={pending} tone="amber" />
        <MetricCard label="已通过" value={approved} tone="green" />
        <MetricCard label="权限申请" value={rows.filter((r) => r.request_type === 'PERMISSION').length} tone="blue" />
      </div>

      <Card className="!mt-4" title="申请记录" styles={{ body: { padding: 12 } }}
        extra={<Segmented value={own} onChange={v=>setOwn(String(v))} options={[{label:'全部',value:''},{label:'我发起的',value:'my'}]}/>}>
        {loadError && <Alert type="error" showIcon message={loadError} action={<Button onClick={load}>重试</Button>} />}
        {receipt && <div role="status" className="filter-row">
          已受理 {receipt}
          <Button size="small" onClick={() => { setQuery(receipt); setFilter(''); }}>定位申请</Button>
          <Button type="text" size="small" onClick={() => setReceipt('')}>收起</Button>
        </div>}
        <div className="filter-row">
          <Input allowClear placeholder="单号、标题、申请人或类型" value={query} onChange={e => setQuery(e.target.value)} />
          <Select value={filter} onChange={setFilter} style={{ width: 128 }}
            options={[{ label: '全部状态', value: '' }, ...Object.entries(STATUS).map(([value, s]) => ({ value, label: s.label }))]} />
          <span role="status">匹配 {visible.length} 条</span>
          {(query||filter)&&<Button type="link" size="small" onClick={() => { setQuery(''); setFilter(''); }}>清除筛选</Button>}
        </div>
        <Table key={JSON.stringify([query, filter])} size="small" rowKey="id" loading={loading}
          dataSource={visible} scroll={{ x: 950 }} pagination={{ pageSize: 12, showSizeChanger: false }}
          expandable={{ expandedRowRender: (row: any) => {
            const final = ['APPROVED', 'REJECTED'].includes(row.status);
            const status = wbValue(row, 'status');
            const type = wbValue(row, 'type');
            return <div className="grid gap-2 text-slate-600 whitespace-normal">
              {row.status === 'PENDING' && <strong>第 {row.current_step} 步{row.total_steps ? ' / 共 ' + row.total_steps + ' 步' : ''} · {row.can_approve ? '请核对内容并处理' :
                '等待' + (row.current_approver || row.current_step_role || '分配审批人')}</strong>}
              {row.status === 'APPROVED' && row.request_type === 'PERMISSION' && <div>这里只保留审批记录，实际权限请联系管理员核实。</div>}
              {row.status === 'APPROVED' && row.request_type === 'SALARY_ADJUST' && !row.payroll && <div>请由财务核对工资调整记录，支付结果需另行确认。</div>}
              {row.request_type === 'PROMOTION' && <div>目标岗位　{row.target_position_name || '待核对'} · {row.target_job_level}
                {status === 'APPLIED' && ' · 已更新员工档案，HR 可按申请单号核对晋升记录'}</div>}
              {row.request_type === 'SALARY_ADJUST' && <div>归属期间　{String(row.period_month || '').slice(0,7)} ·
                {['CLAWBACK','DEDUCTION'].includes(row.adjustment_type) ? ' 扣减' : ' 补发'} {row.target_amount} 元</div>}
              {row.payroll && <div role="status">工资调整单　{row.payroll.adjustment_no} · {downstream[row.payroll.adjustment_status] || '待核实'}
                {row.payroll.batch_status === 'PAID' && !row.payroll.receipt_recorded
                  ? ' · 历史批次标记已发放，未附回执，请联系财务核实'
                  : row.payroll.batch_status ? ' · 支付批次' + (downstream[row.payroll.batch_status] || '待核实') : ' · 尚未进入支付批次'}</div>}
              {row.status === 'REJECTED' && <div>本次申请已结束，请按审批意见补充资料后重新发起。
                {own === 'my' && row.history?.length > 0 && <Button size="small" onClick={() => {
                  draft.current = null;
                  setCorrection(row.request_no);
                  setOpen(true);
                  form.resetFields();
                  form.setFieldsValue({ requestType: row.request_type, title: row.title, content: row.content });
                }}>按意见重新申请</Button>}
              </div>}
              <div>申请内容　{row.content || '—'}</div>
              {row.request_type === 'LEAVE' && <>
                <div>请假日期　{row.start_date} 至 {row.end_date} · {Number(row.days)} 天</div>
                <div>仅记录审批结果，不同步考勤。</div>
              </>}
              {row.history?.length > 0 && <div>
                  <strong>审批历史</strong>
                  {row.history.map((step: any) => <div key={step.step_no} className="mt-1 break-words">
                    {step.step_no}. {step.approver || step.step_role} · {STATUS[step.status]?.label || step.status}
                    {' · '}{String(step.decided_at).replace('T', ' ').slice(0, 16)}　{step.comment || '未填写意见'}
                  </div>)}
                </div>}
              <div>申请部门　{row.department_code || '—'}</div>
              <div>提交时间　{String(row.submitted_at || '—').replace('T', ' ').slice(0,19)}</div>
              {final && <>
                <div>完成时间　{String(row.finished_at || '—').replace('T', ' ').slice(0,19)}</div>
                <div>终审时处理结果　{WRITEBACK_STATUS[status]?.label || downstream[status] || status || '—'} · {WRITEBACK_TYPE[type] || type || '—'}</div>
                {!row.payroll && <div>处理说明　{String(wbValue(row, 'detail') || '—')}</div>}
              </>}
            </div>;
          } }}
          columns={[
            { title: '申请标题 / 单号', dataIndex: 'title', width: 212, render: (v, row) =>
              <div><strong>{v}</strong><div className="text-xs text-slate-500">{row.request_no}</div></div> },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={STATUS[v]?.color}>{STATUS[v]?.label || v}</Tag> },
            { title: '类型', dataIndex: 'request_type', width: 100, render: (v: string) => <Tag>{TYPE[v] || v}</Tag> },
            { title: '申请人', dataIndex: 'applicant_name', width: 100 },
            { title: '当前审批人', dataIndex: 'current_approver', width: 120, render: (v: string, r: any) => r.status === 'PENDING' ? (v || r.current_step_role || '待分配') : '—' },
            { title: '提交时间', dataIndex: 'submitted_at', width: 130, render: (v: string) => v ? String(v).replace('T',' ').slice(0,16) : '—' },
            {
              title: '操作', width: 170, render: (_v, r: any) => r.status === 'PENDING' && r.can_approve === true ? (
                <div className="flex gap-1">
                  <Button size="small" type="primary" onClick={() => confirm('通过', <>{r.request_no} · {r.title} · {r.applicant_name}</>, note => approve(r.id, 'APPROVED', note), true)}>通过</Button>
                  <Button size="small" danger onClick={() => confirm('驳回', <>{r.request_no} · {r.title} · {r.applicant_name}</>, note => approve(r.id, 'REJECTED', note), true)}>驳回</Button>
                </div>
              ) : <span className="text-slate-400">{r.status === 'PENDING' ? '待节点审批' : '已处理'}</span>,
            },
          ]}
        />
      </Card>

      <Modal okText="提交审批" title={correction ? '重新申请 · 原单 ' + correction : '提交 OA 申请'} forceRender open={open} onCancel={() => { if (!submitting.current) { draft.current = null; setCorrection(''); form.resetFields(); setOpen(false); } }} onOk={create} confirmLoading={saving}>
        <Form form={form} layout="vertical" preserve={false} className="pt-2">
          {correction && <Alert type="info" showIcon message="仅带入类型、标题和说明。请重新核对日期、金额或权限，提交后生成新单，原单与审批意见保留。" />}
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
            <Input placeholder={requestType === 'LEAVE' ? '例如：年假申请' : '简述申请事项'} />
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
              <p>终审后生成工资调整单。另经工资审批和支付批次处理，可在本申请下追踪进度。</p>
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
            <Form.Item name="permissionCode" label="权限事项" extra="仅记录申请，审批后需管理员核对和办理，平台不会自动授权。" rules={[{ required: true, message: '请填写权限编码' }, { pattern: /^[A-Za-z][A-Za-z0-9_.:-]{1,79}$/, message: '2-80位，字母开头' }]}>
              <AutoComplete placeholder="选择常用事项，或输入管理员提供的编码"
                options={[{ value: 'SC_COST_VIEW', label: '查看供应链成本' }, { value: 'FIN_VOUCHER_EXPORT', label: '导出财务凭证' }]} />
            </Form.Item>
          )}
          {requestType === 'LEAVE' && (
            <>
              <p className="mb-3 text-slate-600">仅记录审批结果，不同步考勤。</p>
              <Form.Item name="startDate" label="开始日期" rules={[{ required: true, message: '请选择开始日期' }]}>
                <DatePicker className="w-full" />
              </Form.Item>
              <Form.Item name="endDate" label="结束日期" dependencies={['startDate']} rules={[
                { required: true, message: '请选择结束日期' },
                ({ getFieldValue }) => ({ async validator(_, end) {
                  const start = getFieldValue('startDate');
                  if (!start || !end) return;
                  const span = end.diff(start, 'day') + 1;
                  if (span < 1) throw new Error('结束日期不能早于开始日期');
                  if (span > 366) throw new Error('请假天数不能超过 366 天');
                } }),
              ]}>
                <DatePicker className="w-full" />
              </Form.Item>
              <Form.Item name="days" label="天数" extra="留空按起止日期计算，含首尾两天" dependencies={['startDate', 'endDate']}
                rules={[({ getFieldValue }) => ({ async validator(_, days) {
                  const start = getFieldValue('startDate'), end = getFieldValue('endDate');
                  if (start && end && days != null && days > end.diff(start, 'day') + 1) throw new Error('天数不能超过起止日期范围');
                } })]}>
                <InputNumber min={0.5} step={0.5} precision={1} className="w-full" />
              </Form.Item>
            </>
          )}
        </Form>
      </Modal>
    </div>
  );
}
