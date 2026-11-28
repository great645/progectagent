import { useEffect, useMemo, useState } from 'react';
import { App, Col, Input, Row, Spin, Table, Tabs, Tag } from 'antd';
import { SearchOutlined } from '@ant-design/icons';
import { enterpriseApi } from '@/api/enterpriseApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

export default function MasterDataPage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [keyword, setKeyword] = useState('');

  useEffect(() => {
    enterpriseApi.masterData()
      .then((res) => setData(res.data.data))
      .catch(() => message.error('主数据加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  const filtered = (list: any[] = []) => {
    const k = keyword.trim().toLowerCase();
    if (!k) return list;
    return list.filter((x) => JSON.stringify(x).toLowerCase().includes(k));
  };

  const drugs = useMemo(() => filtered(data?.drugs), [data, keyword]);
  const customers = useMemo(() => filtered(data?.customers), [data, keyword]);
  const suppliers = useMemo(() => filtered(data?.suppliers), [data, keyword]);
  const warehouses = useMemo(() => filtered(data?.warehouses), [data, keyword]);
  const departments = useMemo(() => filtered(data?.departments), [data, keyword]);

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;
  if (!data) return null;

  const counts = data.counts || {};
  const quality = data.qualityDetail || {};

  return (
    <div>
      <PageHeader
        title="主数据管理中心"
        subtitle="华康制药 · 药品、客户、供应商、仓库、组织统一口径"
        extra={<Tag color="purple">数据治理</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={4}><MetricCard label="药品主数据" value={counts.drugs ?? 0} hint={`完整 ${quality.drugsComplete ?? 0}`} /></Col>
        <Col xs={12} lg={4}><MetricCard label="客户主数据" value={counts.customers ?? 0} hint={`完整 ${quality.customersComplete ?? 0}`} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="供应商" value={counts.suppliers ?? 0} hint={`完整 ${quality.suppliersComplete ?? 0}`} tone="violet" /></Col>
        <Col xs={12} lg={4}><MetricCard label="仓库" value={counts.warehouses ?? 0} hint="中心仓/区域仓" tone="amber" /></Col>
        <Col xs={12} lg={4}><MetricCard label="组织部门" value={counts.departments ?? 0} hint="财务/销售/供应链/管理层" tone="blue" /></Col>
        <Col xs={12} lg={4}><MetricCard label="数据质量" value={`${data.qualityScore ?? 0}%`} hint="关键字段完整率" tone="green" /></Col>
      </Row>

      <div className="mt-4 bg-white rounded-2xl border border-slate-200 p-4">
        <div className="flex items-center justify-between mb-3">
          <div className="text-sm text-slate-500">支持按编码、名称、规格、区域等关键字过滤</div>
          <Input
            allowClear
            prefix={<SearchOutlined />}
            placeholder="搜索主数据"
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            style={{ width: 260 }}
          />
        </div>

        <Tabs
          items={[
            {
              key: 'drugs', label: `药品 (${drugs.length})`,
              children: (
                <Table
                  size="small" rowKey="id" dataSource={drugs}
                  scroll={{ x: 1200 }}
                  columns={[
                    { title: '编码', dataIndex: 'skuCode', width: 100 },
                    { title: '药品名称', dataIndex: 'name', width: 180 },
                    { title: '通用名', dataIndex: 'genericName', width: 130 },
                    { title: '治疗领域', dataIndex: 'category', width: 110 },
                    { title: '剂型', dataIndex: 'dosageForm', width: 90 },
                    { title: '规格', dataIndex: 'specification', width: 130 },
                    { title: '单位', dataIndex: 'unit', width: 60 },
                    { title: '效期(月)', dataIndex: 'shelfLifeMonths', width: 80 },
                    { title: '储存', dataIndex: 'storageCondition', width: 90 },
                    { title: '含税单价', dataIndex: 'unitPrice', width: 100, render: (v: any) => `¥${Number(v).toFixed(2)}` },
                    { title: 'GMP', dataIndex: 'gmpCertified', width: 70, render: (v: boolean) => <Tag color={v ? 'green' : 'red'}>{v ? '是' : '否'}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'customers', label: `客户 (${customers.length})`,
              children: (
                <Table
                  size="small" rowKey="id" dataSource={customers}
                  columns={[
                    { title: '编码', dataIndex: 'code', width: 100 },
                    { title: '客户名称', dataIndex: 'name' },
                    { title: '类型', dataIndex: 'type', width: 120, render: (v: string) => <Tag color={v === 'HOSPITAL' ? 'blue' : 'green'}>{v === 'HOSPITAL' ? '医院' : v === 'DISTRIBUTOR' ? '经销商' : '药店'}</Tag> },
                    { title: '区域', dataIndex: 'region', width: 90 },
                    { title: '授信额度', dataIndex: 'creditLimit', width: 110, render: (v: any) => `¥${Number(v).toLocaleString()}` },
                    { title: '账期(天)', dataIndex: 'paymentTermsDays', width: 90 },
                    { title: '联系人', dataIndex: 'contact', width: 100 },
                  ]}
                />
              ),
            },
            {
              key: 'suppliers', label: `供应商 (${suppliers.length})`,
              children: (
                <Table
                  size="small" rowKey="id" dataSource={suppliers}
                  columns={[
                    { title: '编码', dataIndex: 'code', width: 100 },
                    { title: '供应商名称', dataIndex: 'name' },
                    { title: '类型', dataIndex: 'type', width: 120 },
                    { title: '联系人', dataIndex: 'contact', width: 100 },
                    { title: '电话', dataIndex: 'phone', width: 140 },
                    { title: '评分', dataIndex: 'rating', width: 90, render: (v: any) => <Tag color="green">{v ?? '-'}</Tag> },
                  ]}
                />
              ),
            },
            {
              key: 'warehouses', label: `仓库 (${warehouses.length})`,
              children: (
                <Table
                  size="small" rowKey="id" dataSource={warehouses}
                  columns={[
                    { title: '编码', dataIndex: 'code', width: 100 },
                    { title: '仓库名称', dataIndex: 'name' },
                    { title: '位置', dataIndex: 'location' },
                    { title: '类型', dataIndex: 'type', width: 120 },
                    { title: '容量', dataIndex: 'capacity', width: 100 },
                  ]}
                />
              ),
            },
            {
              key: 'departments', label: `组织 (${departments.length})`,
              children: (
                <Table
                  size="small" rowKey="id" dataSource={departments}
                  columns={[
                    { title: '编码', dataIndex: 'code', width: 100 },
                    { title: '部门', dataIndex: 'name' },
                    { title: '类型', dataIndex: 'type', width: 140 },
                    { title: '负责人', dataIndex: 'manager', width: 100 },
                    { title: '成本中心', dataIndex: 'costCenter', width: 130 },
                    { title: '人数', dataIndex: 'headcount', width: 80 },
                  ]}
                />
              ),
            },
          ]}
        />
      </div>
    </div>
  );
}
