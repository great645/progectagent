import { useEffect, useState } from 'react';
import { Alert, App, Button, Drawer, Form, Input, InputNumber, Select, Space, Table, Tabs, Tag } from 'antd';
import { Link, useSearchParams } from 'react-router-dom';
import request from '@/api/request';
import type { ApiResponse } from '@/types';
import { useAuthStore } from '@/store/useAuthStore';
import { useDecision } from '@/components/enterprise/Decision';
import { PageHeader, money } from '@/components/enterprise/EnterpriseUI';
import { RawTables } from './RawTables';

const directories = {
  customers: '客户', suppliers: '供应商', products: '产品',
  'terminal-aliases': '终端别名', 'product-aliases': '终端 SKU',
};
type Directory = keyof typeof directories;
type Row = Record<string, any>;
const labels: Record<string, string> = {
  ACTIVE: '有效', INACTIVE: '停用', FROZEN: '冻结', PENDING: '待核验', QUALIFIED: '合格',
  APPROVED: '已批准', EXPIRED: '已过期', VALID: '有效', REJECTED: '未通过',
  API: '原料', PACKAGING: '包材', LOGISTICS: '物流', OTHER: '其他',
  HOSPITAL: '医院', PHARMACY: '药房', TERMINAL: '终端', DISTRIBUTOR: '经销商',
};
const options = (keys: string[]) => keys.map(value => ({ value, label: labels[value] || value }));
const statusOptions = options(['ACTIVE', 'INACTIVE']);
const fields: Record<Directory, [string, string][]> = {
  customers: [['code', '客户编码'], ['name', '客户名称'], ['type', '类型'], ['region', '大区'], ['party_id', '终端编码'], ['credit_limit', '信用额度'], ['credit_hold', '信用冻结']],
  suppliers: [['code', '供应商编码'], ['name', '供应商名称'], ['type', '类型'], ['rating', '评分'], ['qualification_status', '档案资质'], ['gsp_expiry_date', '证书到期日']],
  products: [['sku_code', '产品编码'], ['name', '产品名称'], ['category', '分类'], ['specification', '规格'], ['unit', '单位'], ['unit_price', '目录价'], ['gmp_certified', 'GMP 已认证']],
  'terminal-aliases': [['alias_name', '终端别名'], ['partner_code', '客户编码'], ['partner_name', '对应客户'], ['source_system', '来源']],
  'product-aliases': [['alias_code', '终端 SKU'], ['sku_code', '产品编码'], ['product_name', '对应产品'], ['source_system', '来源']],
};
const help: Record<Directory, string> = {
  customers: '基础信息在这里核对。销售负责人分配代表，财务核定信用额度。',
  suppliers: '建档后由供应链核验资质。采购前仍须检查证书、有效期和供货范围。',
  products: '按编码和规格核对产品。改价仅用于后续业务，不修改历史订单。',
  'terminal-aliases': '将报表中的名称对应到客户。若名称已被其他客户使用，需先核实来源。',
  'product-aliases': '核对终端 SKU 与内部产品的对应关系。重复编码不会覆盖其他产品。',
};
function list(key: Directory, keyword: string, page = 1, size = 20, status?: string) {
  return request.get<ApiResponse<{items: Row[]; total: number}>>('/master-data/' + key,
    { params: { page: page - 1, size, keyword, status } });
}
function renderField(key: string, value: unknown) {
  if (value == null || value === '') return '—';
  if (typeof value === 'boolean') return value ? '是' : '否';
  if (key === 'unit_price' || key === 'credit_limit') return money(value);
  return ['type', 'qualification_status', 'status'].includes(key) ? labels[String(value)] || String(value) : String(value);
}
const positive = (raw: string | null, fallback: number) =>
  raw && /^[1-9]\d{0,5}$/.test(raw) ? Number(raw) : fallback;

export default function MasterDataPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab') || 'customers';
  const key = (Object.prototype.hasOwnProperty.call(directories, tab) ? tab : 'customers') as Directory;
  const alias = key.endsWith('aliases');
  const title = directories[key];
  const user = useAuthStore(s => s.user);
  const writable = user?.permissions?.masterWrite ?? ['ADMIN', 'MANAGEMENT'].includes(user?.role || '');
  const query = params.get('q') || '';
  const status = !alias && params.get('status') || undefined;
  const page = positive(params.get('page'), 1);
  const size = Math.min(100, positive(params.get('size'), 20));
  const [draft, setDraft] = useState(query);
  const [refresh, setRefresh] = useState(0);
  const [records, setRecords] = useState<{ items: Row[]; total: number }>({ items: [], total: 0 });
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [editor, setEditor] = useState<Row | null>(null);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState('');
  const [lookup, setLookup] = useState('');
  const [targets, setTargets] = useState<{ value: number; label: string }[]>([]);
  const [lookupHint, setLookupHint] = useState('');
  const [form] = Form.useForm();

  function search(q: string, filter?: string, current = 1, limit = size) {
    setParams({ tab: key, ...(q ? { q } : {}), ...(filter ? { status: filter } : {}),
      page: String(current), size: String(limit) });
  }
  useEffect(() => { setDraft(query); setEditor(null); }, [query, tab]);
  useEffect(() => {
    if (tab === 'raw') return;
    let active = true;
    setLoading(true);
    setError('');
    setRecords({ items: [], total: 0 });
    list(key, query, page, size, status).then(res => {
      if (active) setRecords(res.data.data);
    }).catch(e => {
      if (active) setError(e.response?.data?.message || title + '加载失败，请重试');
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [tab, key, query, page, size, status, refresh, title]);

  useEffect(() => {
    if (!editor || !alias) return;
    let active = true;
    setTargets([]);
    setLookupHint('正在查找…');
    const timer = window.setTimeout(() => {
      list(key === 'product-aliases' ? 'products' : 'customers', lookup.trim(), 1, 40, 'ACTIVE').then(res => {
        if (!active) return;
        setTargets(res.data.data.items.map(r => ({ value: r.id, label: [r.name, r.code || r.sku_code, r.specification].filter(Boolean).join(' · ') })));
        setLookupHint('未找到有效主档，请核对编码');
      }).catch(() => { if (active) setLookupHint('查询失败，请重新输入'); });
    }, 220);
    return () => { clearTimeout(timer); active = false; };
  }, [editor, alias, key, lookup]);

  const open = (row: Row) => {
    setLookup('');
    setSaveError('');
    setEditor(row);
    form.resetFields();
    form.setFieldsValue({ status: 'ACTIVE', ...row, unitPrice: row.unit_price, skuCode: row.sku_code,
      partyId: row.party_id, gmpCertified: String(row.gmp_certified ?? false) });
  };
  const submit = async () => {
    if (!editor || saving) return;
    const values = await form.validateFields().catch(() => null);
    if (!values) return;
    const target = targets.find(t => t.value === (values.partnerId ?? values.productId));
    const label = values.aliasName || values.aliasCode || values.name;
    const payload = { ...values, version: editor.version };
    const summary = alias ? label + ' → ' + (target?.label || '所选主档') :
      [values.code || values.skuCode, label, labels[values.status],
        values.unitPrice != null ? '目录价 ' + money(values.unitPrice) : ''].filter(Boolean).join(' · ');
    confirm((editor.id ? '更新' : '新增') + title, summary, async () => {
      setSaving(true);
      setSaveError('');
      try {
        const url = '/master-data/' + key;
        if (editor.id) await request.put(url + '/' + editor.id, payload);
        else await request.post(url, payload);
        setEditor(null);
        message.success(title + '已保存，可在列表核对');
        search(values.code || values.skuCode || label);
        setRefresh(n => n + 1);
      } catch (e: any) {
        setSaveError(e.response?.data?.message || '未能确认保存结果，请先按编码查询，避免重复新增');
      } finally { setSaving(false); }
    });
  };
  const required = [{ required: true, message: '请填写或选择此项' }];
  const statuses = key === 'customers' ? options(['ACTIVE', 'INACTIVE', 'FROZEN']) : statusOptions;

  return <>
    <PageHeader title="主数据" subtitle={writable ? '维护业务档案和终端映射，历史单据保留原记录。' : '只读核对业务资料，信用调整请到客户与订单。'}
      extra={tab !== 'raw' && writable && <Button type="primary" onClick={() => open({})}>新增{title}</Button>} />
    <section className="glass-card p-4">
      <Tabs activeKey={tab === 'raw' ? tab : key} onChange={next => setParams({ tab: next })}
        items={Object.entries({ ...directories, raw: '源表核查' }).map(([key, label]) => ({ key, label }))} />
      {tab === 'raw' ? <RawTables /> : <>
        <p className="text-sm text-slate-600 mb-3">{help[key]} {key === 'customers' && <Link to="/sales/tob">客户与信用 →</Link>}</p>
        <div className="filter-row">
          <Input aria-label="查询主数据" placeholder={alias ? '按映射或主档名称查询' : '名称或编码'} allowClear
            style={{ width: 238, maxWidth: '100%' }} value={draft} onChange={e => setDraft(e.target.value)}
            onPressEnter={() => search(draft.trim(), status)} />
          {!alias && <Select aria-label="资料状态" style={{ width: 124 }} placeholder="全部状态" allowClear
            options={statuses} value={status} onChange={v => search(draft.trim(), v)} />}
          <Button type="primary" onClick={() => { search(draft.trim(), status); setRefresh(n => n + 1); }}>查询</Button>
          <Button onClick={() => { setDraft(''); search(''); }}>重置</Button>
          <span role="status">{loading ? '正在查询…' : error ? '未载入' : '共 ' + records.total + ' 条'}
            {query && ' · 关键词 ' + query}</span>
        </div>
        {error ? <Alert type="error" showIcon message={error} action={<Button onClick={() => setRefresh(n => n + 1)}>重试</Button>} />
          : <Table<Row> rowKey="id" size="small" loading={loading} scroll={{ x: 'max-content' }} dataSource={records.items}
              locale={{ emptyText: query || status ? '没有匹配的资料，请清除筛选后再查' : '暂无可查看的资料' }}
              pagination={{ current: page, pageSize: size, showSizeChanger: true, total: Number(records.total),
                onChange: (p, s) => search(query, status, size === s ? p : 1, s) }}
              columns={[
                ...fields[key].map(([dataIndex, title]) => ({ dataIndex, title, render: (v: unknown) => renderField(dataIndex, v) })),
                { title: '状态', dataIndex: 'status', render: v => <Tag color={v === 'ACTIVE' ? 'green' : 'orange'}>{renderField('status', v)}</Tag> },
                ...(!alias ? [{ title: '操作', fixed: 'right' as const, render: (_: unknown, row: Row) => <Space>
                  {writable && <Button size="small" onClick={() => open(row)}>编辑</Button>}
                  {key === 'customers' && <Link to={'/sales/tob?customer=' + encodeURIComponent(row.code)}>核对信用</Link>}
                  {!writable && key !== 'customers' && <span>只读</span>}
                </Space> }] : []),
              ]} />}
      </>}
    </section>
    <Drawer forceRender width={460} open={!!editor} onClose={() => !saving && setEditor(null)}
      title={(editor?.id ? '编辑' : '新增') + title} extra={<Button type="primary" loading={saving} onClick={submit}>核对并保存</Button>}>
      <Form form={form} layout="vertical" preserve={false}>
        {editor?.id && !alias && <Form.Item name="reason" label="变更原因" rules={[{required:true,whitespace:true}]}><Input maxLength={200} placeholder="请勿填写私人信息"/></Form.Item>}
        {saveError && <Alert type="error" showIcon message={saveError} className="mb-3" />}
        {alias ? <>
          <Form.Item name={key === 'product-aliases' ? 'aliasCode' : 'aliasName'} label={title} rules={required}><Input maxLength={60} /></Form.Item>
          <Form.Item name={key === 'product-aliases' ? 'productId' : 'partnerId'} label="对应主档" rules={required}>
            <Select showSearch filterOption={false} onSearch={setLookup} options={targets} placeholder="输入名称或编码查找有效档案" notFoundContent={lookupHint} />
          </Form.Item>
        </> : <>
          <Form.Item name={key === 'products' ? 'skuCode' : 'code'} label={title + '编码'} rules={required}><Input maxLength={30} disabled={!!editor?.id} /></Form.Item>
          <Form.Item name="name" label={title + '名称'} rules={required}><Input maxLength={120} /></Form.Item>
          {key === 'products' ? <>
            <Form.Item name="category" label="产品分类" rules={required}><Input maxLength={50} /></Form.Item>
            <Form.Item name="specification" label="规格" rules={required}><Input maxLength={80} /></Form.Item>
            <Form.Item name="unit" label="单位" rules={required}><Input maxLength={20} /></Form.Item>
            <Form.Item name="unitPrice" label="目录价（元）" rules={required}><InputNumber min={0.01} precision={2} /></Form.Item>
            <Form.Item name="cost" label="单位成本（元）" rules={required}><InputNumber min={0} precision={2} /></Form.Item>
            <Form.Item name="gmpCertified" label="GMP 认证" rules={required}>
              <Select options={[{value: 'false', label: '未确认'}, {value: 'true', label: '已核实证书'}]} />
            </Form.Item>
          </> : <>
            <Form.Item name="type" label={title + '类型'} rules={required}>
              <Select options={options(key === 'customers' ? ['TERMINAL','HOSPITAL','PHARMACY','DISTRIBUTOR','OTHER'] : ['API','PACKAGING','LOGISTICS','OTHER'])} />
            </Form.Item>
            {key === 'customers' && <Form.Item name="partyId" label="终端编码" extra="可留空，已有编码变更前请核对来源。"><Input maxLength={30} /></Form.Item>}
            <Form.Item name="contact" label="联系人"><Input maxLength={50} /></Form.Item>
            <Form.Item name="phone" label="联系电话"><Input maxLength={30} /></Form.Item>
          </>}
          <Form.Item name="status" label="状态" rules={required}><Select options={statuses} /></Form.Item>
        </>}
        <p className="text-sm text-slate-600">{help[key]}</p>
      </Form>
    </Drawer>
  </>;
}
