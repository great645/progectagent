import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Button, Card, Col, DatePicker, Empty, Form, Input, Modal, Row, Select, Table, Tag, Tree } from 'antd';
import { PlusOutlined, SearchOutlined } from '@ant-design/icons';
import { orgApi } from '@/api/orgApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

export default function OrgPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [keyword, setKeyword] = useState('');
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [form] = Form.useForm();

  const load = useCallback((kw?: string) => {
    setLoading(true);
    orgApi.overview()
      .then((res) => {
        const d = res.data.data;
        setData(d);
        if (kw !== undefined) {
          orgApi.employees(kw).then((r) => setData((prev: any) => ({ ...prev, employees: r.data.data || [] })));
        }
      })
      .catch(() => message.error('组织架构加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const regionTree = useMemo(() => {
    if (!data) return [];
    const departments = data.departments || [];
    return (data.regions || []).map((r: any) => ({
      key: `region-${r.id}`,
      title: `${r.name}（${r.region_type || '销售'}）`,
      children: departments.filter((d: any) => d.region_id === r.id).map((d: any) => ({
        key: `dept-${d.id}`,
        title: `${d.name} · ${d.manager || '未设置负责人'}`,
      })),
    }));
  }, [data]);

  const submit = async () => {
    try {
      const values = await form.validateFields();
      setSaving(true);
      await orgApi.createEmployee({
        employeeNo: values.employeeNo,
        name: values.name,
        regionId: values.regionId,
        departmentId: values.departmentId,
        positionId: values.positionId,
        titleId: values.titleId,
        hireDate: values.hireDate ? values.hireDate.format('YYYY-MM-DD') : undefined,
        status: 'ACTIVE',
      });
      message.success('员工已创建');
      setOpen(false);
      form.resetFields();
      load();
    } catch {
      // 校验错误由 Form 展示
    } finally {
      setSaving(false);
    }
  };

  if (loading && !data) return <div className="py-20 text-center text-slate-400">组织架构加载中...</div>;

  return (
    <div>
      <PageHeader
        title="组织与员工管理"
        subtitle="公司—大区—部门—岗位—职称—员工，统一组织底座支撑财务成本中心、销售归属和供应链责任"
        extra={<Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>新增员工</Button>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={4}><MetricCard label="公司" value={data?.counts?.companies ?? 0} /></Col>
        <Col xs={12} lg={4}><MetricCard label="大区" value={data?.counts?.regions ?? 0} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="部门" value={data?.counts?.departments ?? 0} tone="violet" /></Col>
        <Col xs={12} lg={4}><MetricCard label="岗位" value={data?.counts?.positions ?? 0} tone="amber" /></Col>
        <Col xs={12} lg={4}><MetricCard label="职称" value={data?.counts?.titles ?? 0} tone="red" /></Col>
        <Col xs={12} lg={4}><MetricCard label="员工" value={data?.counts?.employees ?? 0} tone="green" /></Col>
      </Row>

      <Row gutter={[14, 14]} className="mt-4">
        <Col xs={24} lg={8}>
          <Card title="组织树" className="!rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
            {regionTree.length ? <Tree defaultExpandAll treeData={regionTree} /> : <Empty description="暂无组织数据" />}
            <div className="mt-4 text-xs text-slate-400">
              部门负责人和成本中心可在主数据/组织维护中继续完善；P0 先打通组织查看与员工新增。
            </div>
          </Card>
        </Col>
        <Col xs={24} lg={16}>
          <Card
            title="员工列表"
            className="!rounded-2xl !border-slate-200"
            extra={
              <Input
                allowClear
                prefix={<SearchOutlined />}
                placeholder="姓名 / 工号 / 部门 / 岗位"
                style={{ width: 260 }}
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
                onPressEnter={() => load(keyword)}
              />
            }
            styles={{ body: { padding: 12 } }}
          >
            <Table
              size="small"
              rowKey="id"
              dataSource={data?.employees || []}
              pagination={{ pageSize: 8, showSizeChanger: false }}
              columns={[
                { title: '工号', dataIndex: 'employee_no', width: 100 },
                { title: '姓名', dataIndex: 'name', width: 90 },
                { title: '公司', dataIndex: 'company_name', ellipsis: true },
                { title: '大区', dataIndex: 'region_name', width: 100 },
                { title: '部门', dataIndex: 'department_name', width: 100 },
                { title: '岗位', dataIndex: 'position_name', width: 110 },
                { title: '职称', dataIndex: 'title_name', width: 100 },
                { title: '状态', dataIndex: 'status', width: 80, render: (v: string) => <Tag color={v === 'ACTIVE' ? 'green' : 'default'}>{v === 'ACTIVE' ? '在职' : v}</Tag> },
              ]}
            />
          </Card>
        </Col>
      </Row>

      <Modal
        title="新增员工"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={submit}
        confirmLoading={saving}
        destroyOnClose
      >
        <Form form={form} layout="vertical" className="pt-2">
          <Row gutter={12}>
            <Col span={12}><Form.Item name="employeeNo" label="工号" rules={[{ required: true }]}><Input placeholder="E-2026-001" /></Form.Item></Col>
            <Col span={12}><Form.Item name="name" label="姓名" rules={[{ required: true }]}><Input /></Form.Item></Col>
            <Col span={12}>
              <Form.Item name="regionId" label="大区">
                <Select allowClear options={(data?.regions || []).map((r: any) => ({ label: r.name, value: r.id }))} />
              </Form.Item>
            </Col>
            <Col span={12}>
              <Form.Item name="departmentId" label="部门">
                <Select allowClear options={(data?.departments || []).map((d: any) => ({ label: d.name, value: d.id }))} />
              </Form.Item>
            </Col>
            <Col span={12}>
              <Form.Item name="positionId" label="岗位">
                <Select allowClear options={(data?.positions || []).map((p: any) => ({ label: p.name, value: p.id }))} />
              </Form.Item>
            </Col>
            <Col span={12}>
              <Form.Item name="titleId" label="职称">
                <Select allowClear options={(data?.titles || []).map((t: any) => ({ label: t.name, value: t.id }))} />
              </Form.Item>
            </Col>
            <Col span={12}><Form.Item name="hireDate" label="入职日期"><DatePicker className="w-full" /></Form.Item></Col>
          </Row>
        </Form>
      </Modal>
    </div>
  );
}
