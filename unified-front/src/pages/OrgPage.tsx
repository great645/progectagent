import ReviewDesk from './ReviewDesk';
import { useCallback, useEffect, useMemo, useState } from 'react';
import type { Key } from 'react';
import { App, Button, Card, Col, Descriptions, Drawer, Form, Input, Modal, Row, Select, Table, Tag, Tree } from 'antd';
import { PlusOutlined, SearchOutlined, TeamOutlined } from '@ant-design/icons';
import { useDecision } from '@/components/enterprise/Decision';
import { orgApi } from '@/api/orgApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';
import { useAuthStore } from '@/store/useAuthStore';

export default function OrgPage() {
  const { message } = App.useApp();
  const role = useAuthStore((s) => s.user?.role || '');
  const permissions = useAuthStore(s => s.user?.permissions);
  const canManage = permissions?.orgWrite ?? ['ADMIN', 'MANAGEMENT', 'HR'].includes(role);
  const bindAllowed = permissions?.bindAccount ?? (role === 'ADMIN');
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [keyword, setKeyword] = useState('');
  const [selectedDept, setSelectedDept] = useState<number | null>(null);
  const [expandedKeys, setExpandedKeys] = useState<Key[]>(['company']);
  const [selectedEmployee, setSelectedEmployee] = useState<any>(null);
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState<any>(null);
  const [impact, setImpact] = useState<any>();
  useEffect(() => {
    setImpact(undefined);
    if (!editing || !open) return;
    let active = true;
    orgApi.impact(editing.id).then(r => { if (active) setImpact(r.data.data); })
      .catch(() => { if (active) message.error('无法核对异动影响，请关闭后重试'); });
    return () => { active = false; };
  }, [editing, open, message]);
  const [incomplete, setIncomplete] = useState(false);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();

  const load = useCallback(() => {
    setLoading(true);
    orgApi.overview()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('组织架构加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);
  useEffect(() => {
    if (data?.departments) {
      setExpandedKeys(['company', ...data.departments.map((d: any) => `dept-${d.id}`)]);
    }
  }, [data]);

  const confirm = useDecision();
  const [accounts, setAccounts] = useState<any[]>([]);
  const [account, setAccount] = useState<number>();
  const [accountHint, setAccountHint] = useState('');
  const [promotions, setPromotions] = useState<any[]>([]);
  const [historyHint, setHistoryHint] = useState('');
  useEffect(() => {
    let active = true;
    setAccount(undefined);
    setAccounts([]);
    setPromotions([]);
    if (!selectedEmployee || !canManage) return;
    setHistoryHint('正在读取晋升记录…');
    orgApi.promotions(selectedEmployee.id).then(res => {
      if (active) { setPromotions(res.data.data); setHistoryHint(res.data.data.length ? '' : '暂无 OA 晋升记录'); }
    }).catch(() => { if (active) setHistoryHint('晋升记录未载入，请重新打开档案'); });
    if (bindAllowed && !selectedEmployee.user_id && selectedEmployee.status === 'ACTIVE') {
      setAccountHint('正在核对未绑定账号…');
      orgApi.accounts(selectedEmployee.id).then(res => {
        if (!active) return;
        setAccounts(res.data.data);
        setAccountHint(res.data.data.length ? '请核对登录名。仅关联现有账号，不变更岗位权限。' : '没有同部门同名的可绑定账号，请核对部门或按注册流程开通。');
      }).catch(() => { if (active) setAccountHint('账号查询失败，请重新打开档案'); });
    }
    return () => { active = false; };
  }, [selectedEmployee, bindAllowed, canManage]);
  const bind = () => {
    const target = accounts.find(a => a.id === account);
    if (!target || !selectedEmployee) return;
    confirm('绑定系统账号', [selectedEmployee.employee_no, selectedEmployee.name, target.department_name, '登录名 ' + target.username].join(' · '),
      async () => {
        try {
          const saved = await orgApi.updateEmployee(selectedEmployee.id, { userId: target.id });
          if (saved.data.data?.user_id !== target.id) throw Error();
          setSelectedEmployee(saved.data.data);
          message.success('绑定已保存，请员工登录核对 OA 申请身份');
          load();
        } catch (e: any) { message.error(e.response?.data?.message || '无法确认绑定结果，请刷新档案'); }
      });
  };

  const departments = data?.departments || [];
  const selectedDeptName = departments.find((d: any) => d.id === selectedDept)?.name;

  const treeData = useMemo(() => {
    const map = new Map<number, any>();
    departments.forEach((d: any) => map.set(d.id, {
      key: `dept-${d.id}`,
      title: (
        <span className="flex items-center justify-between gap-3">
          <span>{d.name}</span>
          <span className="text-[11px] text-slate-400">{d.headcount ?? 0} 人</span>
        </span>
      ),
      deptId: d.id,
      children: [],
    }));
    const roots: any[] = [];
    departments.forEach((d: any) => {
      const node = map.get(d.id);
      if (d.parent_dept_id && map.has(d.parent_dept_id)) map.get(d.parent_dept_id).children.push(node);
      else roots.push(node);
    });
    const clean = (nodes: any[]) => {
      nodes.forEach((n) => { if (n.children?.length) clean(n.children); else delete n.children; });
      return nodes;
    };
    return [{ key: 'company', title: '中华人康医药（集团）', children: clean(roots) }];
  }, [departments]);

  const gaps = (e: any) => [!e.user_id && '账号', e.user_id && e.account_department_code !== e.department_code && '账号部门', !e.department_id && '部门', !e.manager_id && '上级'].filter(Boolean).join('、');
  const employees = useMemo(() => {
    const k = keyword.trim().toLowerCase();
    return (data?.employees || []).filter((e: any) => {
      const deptOk = selectedDept == null || e.department_id === selectedDept;
      if (canManage && incomplete && (e.status !== 'ACTIVE' || !gaps(e))) return false;
      const text = `${e.name} ${e.employee_no} ${e.department_name} ${e.position_name} ${e.manager_name} ${e.email}`.toLowerCase();
      return deptOk && (!k || text.includes(k));
    });
  }, [data, selectedDept, keyword, canManage, incomplete]);

  const submit = async () => {
    try {
      const values = await form.validateFields();
      setSaving(true);
      if (editing) {
        const saved = await orgApi.updateEmployee(editing.id, {
          departmentId: values.departmentId, managerId: values.managerId ?? null,
          version: impact.version, reason: values.reason,
          ...(values.exit ? { status: 'RESIGNED', leaveDate: values.leaveDate } : {}),
        });
        const updated = saved.data.data;
        message.success([updated.employee_no, updated.department_name, updated.status === 'ACTIVE'
          ? '直属上级 ' + (updated.manager_name || '未设置') + ' ' + (updated.manager_no || '')
          : '已离职或停用'].join(' · '), 6);
      } else await orgApi.createEmployee({
        employeeNo: values.employeeNo,
        name: values.name,
        departmentId: values.departmentId,
        positionId: values.positionId,
        titleId: values.titleId,
        managerId: values.managerId,
        email: values.email,
        phone: values.phone,
        jobLevel: values.jobLevel,
        hireDate: values.hireDate || undefined,
        status: 'ACTIVE',
      });
      if (!editing) message.success('员工已创建，请联系管理员核对账号绑定后再发起 OA');
      setEditing(null);
      setSelectedEmployee(null);
      setOpen(false);
      form.resetFields();
      load();
    } catch (error: any) {
      if (!error?.errorFields) message.error(error?.response?.data?.message || '未确认保存结果，请刷新员工档案核实');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div>
      <PageHeader
        title="组织与员工"
        subtitle="选择部门或搜索姓名、工号，点击姓名查看员工档案。"
        extra={<>{['HR','ADMIN'].includes(role) && <ReviewDesk area="HR"/>}{canManage ? <Button type="primary" icon={<PlusOutlined />} onClick={() => { setEditing(null); form.resetFields(); form.setFieldsValue({ departmentId: selectedDept ?? undefined }); setOpen(true); }}>新增员工</Button> : undefined}</>}
      />

      <div className="report-page-kpis">
        <MetricCard label="集团公司" value={data?.counts?.companies ?? 0} />
        <MetricCard label="部门" value={data?.counts?.departments ?? 0} tone="blue" />
        <MetricCard label="岗位" value={data?.counts?.positions ?? 0} tone="violet" />
        <MetricCard label="在册员工" value={data?.counts?.activeEmployees ?? data?.counts?.employees ?? 0} tone="green" hint={`管理者 ${data?.counts?.managers ?? 0} 人`} />
      </div>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={6}>
          <Card title="组织架构" styles={{ body: { padding: 12 } }}>
            <Tree selectedKeys={[selectedDept == null ? "company" : "dept-" + selectedDept]}
              expandedKeys={expandedKeys}
              onExpand={(keys) => setExpandedKeys(keys)}
              treeData={treeData}
              onSelect={(keys) => {
                const key = String(keys[0] || 'company');
                if (key.startsWith('dept-')) setSelectedDept(Number(key.slice(5)));
                else setSelectedDept(null);
              }}
            />
            <div className="mt-3 text-xs text-slate-400">
              部门负责人、编制人数和直属上级来自组织主数据；点击部门筛选员工。
            </div>
          </Card>
        </Col>
        <Col xs={24} lg={18}>
          <Card
            title={selectedDeptName ? `${selectedDeptName} · 员工` : '集团员工'}
            extra={
              <Input
                allowClear
                prefix={<SearchOutlined />}
                placeholder="姓名 / 工号 / 部门 / 岗位 / 上级"
                style={{ width: 300 }}
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
              />
            }
            styles={{ body: { padding: 12 } }}
          >
            <div className="filter-row" role="status">{employees.length} 名员工
              {canManage && <Button size="small" type={incomplete ? 'primary' : 'default'} onClick={() => setIncomplete(!incomplete)}>待核对组织关系</Button>}
              {(keyword || selectedDept != null || incomplete) && <Button type="link" size="small" onClick={() => { setKeyword(''); setSelectedDept(null); setIncomplete(false); }}>清除筛选</Button>}</div>
            <Table key={JSON.stringify([selectedDept, keyword, incomplete])}
              size="small"
              rowKey="id"
              loading={loading}
              scroll={{ x: 960 }} dataSource={employees}
              pagination={{ pageSize: 10, showSizeChanger: false, showTotal: (t) => `共 ${t} 人` }}
              onRow={(r) => ({ onClick: () => setSelectedEmployee(r) })}
              columns={[
                { title: '工号', dataIndex: 'employee_no', width: 125 },
                { title: '姓名', dataIndex: 'name', width: 110, render: (name, row) => <Button type="link" size="small" onClick={() => setSelectedEmployee(row)}>{name}</Button> },
                { title: '部门', dataIndex: 'department_name', width: 120 },
                { title: '岗位', dataIndex: 'position_name', width: 120 },
                ...(canManage ? [{ title: '职级', dataIndex: 'job_level', width: 70 }] : []),
                { title: '直属上级', dataIndex: 'manager_name', width: 100, render: (v: string) => v || '—' },
                ...(canManage ? [{ title: '组织关系', width: 185, render: (_: unknown, e: any) =>
                  gaps(e) ? <Tag color="orange">核对{gaps(e)}</Tag> : '资料齐全' }] : []),
                { title: '状态', dataIndex: 'status', width: 80, render: (v: string) => <Tag color={v === 'ACTIVE' ? 'green' : 'default'}>{v === 'ACTIVE' ? '在职' : v}</Tag> },
              ]}
            />
          </Card>
        </Col>
      </Row>

      <Drawer title="员工档案" open={!!selectedEmployee} onClose={() => setSelectedEmployee(null)} width={520}>
        {selectedEmployee && (
          <>
            <div className="flex items-center gap-3 mb-4">
              <div className="w-12 h-12 rounded-full bg-blue-50 flex items-center justify-center text-blue-600 text-lg font-bold">
                {String(selectedEmployee.name || '').slice(0, 1)}
              </div>
              <div>
                <div className="text-lg font-semibold">{selectedEmployee.name}</div>
                <div className="text-sm text-slate-500">{selectedEmployee.employee_no} · {selectedEmployee.position_name}</div>
              </div>
            </div>
            <Descriptions size="small" column={1} bordered>
              <Descriptions.Item label="部门">{selectedEmployee.department_name || '—'}</Descriptions.Item>
              <Descriptions.Item label="岗位">{selectedEmployee.position_name || '—'}</Descriptions.Item>
              {canManage && <Descriptions.Item label="职级">{selectedEmployee.job_level || '—'}</Descriptions.Item>}
              <Descriptions.Item label="直属上级">{selectedEmployee.manager_name || '—'}</Descriptions.Item>
              {canManage && <><Descriptions.Item label="邮箱">{selectedEmployee.email || '—'}</Descriptions.Item>
              <Descriptions.Item label="电话">{selectedEmployee.phone || '—'}</Descriptions.Item>
              <Descriptions.Item label="入职日期">{selectedEmployee.hire_date || '—'}</Descriptions.Item>
              <Descriptions.Item label="用工类型">{selectedEmployee.employment_type || '—'}</Descriptions.Item>
              <Descriptions.Item label="工作地点">{selectedEmployee.work_location || '—'}</Descriptions.Item>
              <Descriptions.Item label="系统账号">{selectedEmployee.login_name || '未绑定'}</Descriptions.Item></>}
            </Descriptions>
            {canManage && <div className="mt-4">
              <Button type="primary" onClick={() => {
                setEditing(selectedEmployee);
                setSelectedEmployee(null);
                form.resetFields();
                form.setFieldsValue({ departmentId: selectedEmployee.department_id, managerId: selectedEmployee.manager_id });
                setOpen(true);
              }}>维护组织关系</Button>
              {selectedEmployee.user_id && selectedEmployee.account_department_code !== selectedEmployee.department_code &&
                <p className="text-amber-700">系统账号与档案部门不一致，请管理员核对。调整组织关系不会自动变更权限。</p>}
              {!selectedEmployee.user_id && !bindAllowed && <p>尚未绑定系统账号，请联系管理员核对。未绑定账号无法发起 OA。</p>}
              {!selectedEmployee.user_id && bindAllowed && selectedEmployee.status === 'ACTIVE' && <div className="my-4 grid gap-2">
                <strong>绑定现有账号</strong>
                <span>{accountHint}</span>
                {!!accounts.length && <>
                  <Select aria-label="选择登录账号" placeholder="核对姓名与登录名" value={account} onChange={setAccount}
                    options={accounts.map(a => ({ label: a.display_name + ' · ' + a.username, value: a.id }))} />
                  <Button onClick={bind} disabled={!account}>核对并绑定</Button>
                </>}
              </div>}
              <div className="mt-5 grid gap-2"><strong>OA 晋升记录</strong>
                {historyHint || promotions.map(row => <div key={row.request_no}>
                  {row.request_no} · {String(row.finished_at || '').slice(0,10)}<br />
                  {row.before_position || '未设岗位'} {row.before_job_level} → {row.after_position} {row.after_job_level}
                </div>)}
              </div>
            </div>}
            <div className="mt-4 text-xs text-slate-400">员工晋升、调薪、权限申请可通过「OA 申请」发起，审批路由会解析到直属上级、部门负责人、HR、财务和管理层。</div>
          </>
        )}
      </Drawer>

      <Modal okText={editing ? '保存组织关系' : '创建员工'} title={editing ? '维护组织关系 · ' + editing.name + '（' + editing.employee_no + '）' : '新增员工'} open={open && canManage} onCancel={() => { if (!saving) setOpen(false); }} forceRender okButtonProps={{disabled: !!editing && !impact}} onOk={submit} confirmLoading={saving} width={760}>
        <Form form={form} layout="vertical" className="pt-2">
          {editing && (impact ? <>
            <div role="status">
              <p>变更前直属上级 {editing.manager_name || '未设置'} {editing.manager_no}。保存后请核对新申请的审批人，历史审批记录保留。</p>
              <p>原审批人办结 OA {impact.approvals} 件，财务核对工资审批 {impact.payroll} 件。</p>
              <p>HR 核对下属 {impact.reports} 人、负责部门 {impact.departments} 个、指定审批节点 {impact.routes} 个。</p>
              <p>销售负责人交接当前及预约归属 {impact.customers} 条。{impact.linked ? '已绑账号，跨部门或离职须先由业务负责人确认账号规则，管理员核权。' : '未绑定账号。'}</p>
            </div>
            <Form.Item name="exit" label="异动类型" initialValue={false}>
              <Select options={[{value:false,label:'调整组织关系'},{value:true,label:'离职'}]} />
            </Form.Item>
            <Form.Item noStyle shouldUpdate>{() => form.getFieldValue('exit') &&
              <Form.Item name="leaveDate" label="离职日期" rules={[{required:true}]}><Input type="date" /></Form.Item>}</Form.Item>
            <Form.Item name="reason" label="异动原因" rules={[{required:true,whitespace:true}]}><Input maxLength={200} placeholder="请勿填写私人信息"/></Form.Item>
          </> : <p>正在核对异动影响…</p>)}
          <Row gutter={12}>
            {!editing && <>
            <Col span={12}><Form.Item name="employeeNo" label="工号" rules={[{ required: true }]}><Input placeholder="E-2026-001" /></Form.Item></Col>
            <Col span={12}><Form.Item name="name" label="姓名" rules={[{ required: true }]}><Input /></Form.Item></Col>
            </>}
            <Col span={12}><Form.Item name="departmentId" label="部门" rules={[{ required: true, message: '请选择所属部门' }]}><Select showSearch optionFilterProp="label" options={departments.map((d: any) => ({ label: d.name, value: d.id }))} /></Form.Item></Col>
            <Col span={12}><Form.Item name="managerId" label="直属上级">
              <Select showSearch allowClear optionFilterProp="label" placeholder="按姓名、工号或部门查找" options={(data?.employees || [])
                .filter((e: any) => e.status === 'ACTIVE' && e.id !== editing?.id)
                .map((e: any) => ({ value: e.id, label: [e.name, e.employee_no, e.department_name].filter(Boolean).join(' · ') }))} />
            </Form.Item></Col>
            {!editing && <>
            <Col span={12}><Form.Item name="positionId" label="岗位"><Select options={(data?.positions || []).map((p: any) => ({ label: p.name, value: p.id }))} /></Form.Item></Col>
            <Col span={12}><Form.Item name="titleId" label="职称"><Select allowClear options={(data?.titles || []).map((t: any) => ({ label: t.name, value: t.id }))} /></Form.Item></Col>
            <Col span={12}><Form.Item name="email" label="邮箱"><Input /></Form.Item></Col>
            <Col span={12}><Form.Item name="phone" label="电话"><Input /></Form.Item></Col>
            <Col span={12}><Form.Item name="jobLevel" label="职级"><Input placeholder="P5" /></Form.Item></Col>
            <Col span={12}><Form.Item name="hireDate" label="入职日期"><Input placeholder="2026-12-01" /></Form.Item></Col>
            </>}
          </Row>
        </Form>
      </Modal>
    </div>
  );
}
