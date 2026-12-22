import ReviewDesk from './ReviewDesk';
import ReturnWorkflow from './ReturnWorkflow';
import ProcurementDrawer, { type ProcurementTask } from './ProcurementDrawer';
import { Link, useSearchParams } from 'react-router-dom';
import { useAuthStore } from '@/store/useAuthStore';
import { useDecision } from '@/components/enterprise/Decision';
import TaskTabs from '@/components/enterprise/TaskTabs';
import { useCallback, useEffect, useState } from 'react';
import { App, Alert, Button, Drawer, Card, Col, Descriptions, Input, Progress, Select, Row, Space, Table, Tag } from 'antd';
import { SearchOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { supplyApi } from '@/api/supplyApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const ZONE_LABEL: Record<string, string> = { NORMAL: '常温', COLD: '冷藏', NEAR_EXPIRY: '近效期区' };
const QUALITY_LABEL: Record<string, string> = { AVAILABLE: '可用', NEAR_EXPIRY: '近效期', HOLD: '隔离', QUARANTINE: '待检' };
const EXPIRY_LABEL: Record<string, string> = { EXPIRED: '已过期', NEAR_EXPIRY: '近效期', EXPIRING: '临期', OK: '正常' };
const ALERT_TYPE: Record<string, string> = { NEAR_EXPIRY: '近效期', QUALITY_HOLD: '质量隔离', LOW_STOCK: '低库存', EXPIRED_QUALIFICATION: '资质过期' };
const ALERT_STATUS: Record<string, string> = { OPEN: '待处理', CLOSED: '已关闭' };

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export type SupplyMode = 'inventory' | 'procurement' | 'production' | 'planning';

const MODE_META: Record<SupplyMode, { title: string; subtitle: string; tabs: string[] }> = {
  inventory: {
    title: '库存与效期',
    subtitle: '库存批次、可用/锁定库存、效期与质量状态、FEFO 出库及库存预警',
    tabs: ['stock', 'returns'],
  },
  procurement: {
    title: '采购与验收',
    subtitle: '原料主数据、采购订单、入库验收、供应商首营资质与供应商绩效',
    tabs: ['materials', 'suppliers'],
  },
  production: {
    title: '生产与质量',
    subtitle: '生产工单、报工记录、质量检验与批次正反向追溯',
    tabs: ['production', 'trace'],
  },
  planning: {
    title: '计划与召回',
    subtitle: '补货建议、召回任务与受影响批次/客户处置',
    tabs: ['planning'],
  },
};

export default function SupplyChainPage({ mode = 'inventory' }: { mode?: SupplyMode }) {
  const { message } = App.useApp();
  const confirm = useDecision();
  const meta = MODE_META[mode] || MODE_META.inventory;
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [orderId, setOrderId] = useState<number>();
  const [dispatch, setDispatch] = useState<any[]>([]);
  const [dispatchFailed, setDispatchFailed] = useState(false);
  const loadDispatch = useCallback(async () => {
    try { setDispatch((await supplyApi.dispatchable()).data.data); setDispatchFailed(false); }
    catch { setDispatch([]); setDispatchFailed(true); }
  }, []);
  const [keyword, setKeyword] = useState('');
  const [onlyOpen, setOnlyOpen] = useState(false);
  const [allocating, setAllocating] = useState(false);
  const role = useAuthStore(s => s.user?.role);
  const canOperate = role === 'ADMIN' || role === 'SUPPLY_CHAIN';
  const [task, setTask] = useState<ProcurementTask | null>(null);
  const [params, setParams] = useSearchParams();
  const po = params.get('po') || '';
  const batch = mode === 'production' && params.get('tab') === 'trace' ? params.get('batch')?.trim() || '' : '';
  const recallId = mode==='planning' ? Number(params.get('recall')) : 0;
  const [recall, setRecall] = useState<any>();
  const [recallError,setRecallError] = useState(false);
  const [retryRecall,setRetryRecall] = useState(0);
  useEffect(()=>{
    let active=true;
    setRecall(undefined);
    setRecallError(false);
    if (recallId>0) supplyApi.recall(recallId).then(r=>{if(active)setRecall(r.data.data);})
      .catch(()=>{if(active)setRecallError(true);});
    return ()=>{active=false;};
  },[recallId,retryRecall]);
  const [batchNo, setBatchNo] = useState(batch);
  const [attempt, retry] = useState(0);
  const [traceFailed, setTraceFailed] = useState(false);
  const [trace, setTrace] = useState<any>(null);
  const [traceLoading, setTraceLoading] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    supplyApi.overview().then((res) => setData(res.data.data))
      .catch(() => message.error('供应链数据加载失败')).finally(() => setLoading(false));
  }, [message]);

  const loadTrace = (value: string) => {
    if (!value.trim()) return;
    if (value.trim() === batch) retry(n => n + 1);
    else setParams({ tab: 'trace', batch: value.trim() });
  };

  useEffect(() => { load(); }, [load, mode]);
  useEffect(() => { if (mode === 'inventory' && canOperate) void loadDispatch(); }, [mode, canOperate, loadDispatch]);
  const chosen = dispatch.find(o => o.id === orderId);
  useEffect(() => {
    setBatchNo(batch);
    setTrace(null);
    setTraceFailed(false);
    setTraceLoading(!!batch);
    if (!batch) return;
    let active = true;
    supplyApi.trace(batch).then(res => { if (active) setTrace(res.data.data); })
      .catch(() => { if (active) setTraceFailed(true); })
      .finally(() => { if (active) setTraceLoading(false); });
    return () => { active = false; };
  }, [batch, attempt]);

  const allocate = async () => {
    setAllocating(true);
    try {
      const res = await supplyApi.allocateFefo(Number(orderId));
      const d = res.data.data;
      if (d.error) message.warning(`${d.error}：需要 ${d.need}，可用 ${d.available}`);
      else message.success(d.alreadyAllocated ? `订单已有出库单 ${d.deliveryNo}` : `已生成出库单 ${d.deliveryNo}`);
      setOrderId(undefined);
      void loadDispatch();
      load();
    } catch (e: any) { message.error(e.response?.data?.message || e.message || '出库未确认，请核对库存和原订单'); } finally { setAllocating(false); }
  };

  const ack = async (id: number) => {
    try { await supplyApi.acknowledgeAlert(id); message.success('预警已关闭'); load(); }
    catch { message.error('关闭预警失败'); }
  };

  const stock = (data?.inventory || []).filter((r: any) =>
    [r.product_name, r.warehouse_name, r.batch_no].join(' ').toLowerCase().includes(keyword.trim().toLowerCase()));
  const alerts = (data?.inventoryAlerts || []).filter((r: any) => !onlyOpen || r.status === 'OPEN');
  const counts = data?.counts || {};

  return (
    <div>
      <PageHeader
        title={meta.title}
        subtitle={meta.subtitle}
        extra={canOperate&&<>
          <ReviewDesk area="SUPPLY_CHAIN" onChange={load}/>
          {mode==='procurement'&&<Button type="primary" onClick={()=>setTask({kind:'new'})}>新建采购单</Button>}
        </>}
      />

      {mode === 'procurement' && task && <ProcurementDrawer
        key={task.kind === 'new' ? 'new' : task.kind + task.id} task={task}
        close={() => setTask(null)} reload={load} navigate={setTask} canOperate={canOperate} />}
      {mode !== "planning" && <div className="report-page-kpis supply-metrics">
        {mode === "inventory" && <MetricCard label="库存价值" value={money(data?.inventoryValue)} tone="green" />}
        {mode === "procurement" && <MetricCard label="原料品种" value={counts.materials ?? 0} hint="原料药/辅料/包材" />}
        {mode === "procurement" && <MetricCard label="入库验收" value={counts.receipts ?? 0} tone="blue" />}
        {mode === "production" && <MetricCard label="生产报工" value={counts.reports ?? 0} hint={`工单 ${counts.productionOrders ?? 0}`} tone="violet" />}
        {mode === "inventory" && <MetricCard label="近效期批次" value={data?.nearExpiryCount ?? 0} tone="amber" />}
        {mode === "inventory" && <MetricCard label="库存预警" value={counts.openAlerts ?? 0} tone="red" hint="待处理" />}
        {mode === "procurement" && <MetricCard label="未结采购单" value={data?.openPoCount ?? 0} tone="amber" />}
        {mode === "production" && <MetricCard label="质量追溯批次" value={counts.traceBatches ?? 0} tone="green" />}
      </div>}

      <Card className="!mt-4" styles={{ body: { padding: 14 } }}>
        {mode === 'inventory' && !canOperate && <p>当前岗位仅可查阅库存与预警，请联系供应链办理出库或关闭预警。</p>}
        {mode === 'inventory' && params.get('tab') !== 'returns' && canOperate && <details className="dispatch-panel">
          <summary>办理出库 · 待出库订单 {dispatchFailed?'读取失败':dispatch.length+' 笔'}</summary>
          <div className="flex flex-wrap items-center gap-2 mt-2">
          <Select showSearch allowClear optionFilterProp="label" value={orderId} onChange={setOrderId}
            style={{width:400,maxWidth:'100%'}} aria-label="待出库订单" placeholder="输入订单号、客户或产品查找"
            notFoundContent={dispatchFailed ? '订单加载失败，请刷新' : '暂无符合条件的待出库订单'}
            options={dispatch.map(o => ({value:o.id, label:[o.order_no,o.customer_name,o.product_name,o.quantity+' 件'].join(' · ')}))}/>
          <Button onClick={loadDispatch}>刷新订单</Button>
          <Button type="primary" icon={<ThunderboltOutlined />} loading={allocating} disabled={!chosen}
            onClick={() => confirm('确认出库', [chosen.order_no,chosen.customer_name,chosen.product_name,chosen.quantity+' 件'].join(' · ') + '。确认后将按最早效期扣减合格库存并生成出库单。', allocate)}>按最早效期出库</Button>
          {dispatchFailed && <Alert type="error" message="待出库清单读取失败，请刷新订单"/>}
          </div>
        </details>}

        <TaskTabs
          items={[
            {
              key: 'stock',
              label: '库存与预警',
              children: (
                <>
                  <div className="filter-row"><strong>库存批次</strong>
                    <Input allowClear value={keyword} onChange={e => setKeyword(e.target.value)} placeholder="产品、仓库或批号" />
                    <span role="status">{stock.length} 个批次</span>
                  </div>
                  <Table
                    className="mt-2" size="small" rowKey="id" loading={loading}
                    key={keyword} dataSource={stock} scroll={{ x: 980 }} pagination={{ pageSize: 8, showSizeChanger: false }}
                    columns={[
                      { title: '产品', dataIndex: 'product_name', ellipsis: true },
                      { title: '仓库', dataIndex: 'warehouse_name', width: 110 },
                      { title: '库存编号 / 批号', render: (_,r:any)=>r.id+' / '+r.batch_no, width: 170 },
                      { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                      { title: '成本', dataIndex: 'unit_cost', width: 80, align: 'right', render: money },
                      { title: '效期', dataIndex: 'expiry_date', width: 110 },
                      { title: '温区', dataIndex: 'zone_type', width: 90, render: (v: string) => <Tag>{ZONE_LABEL[v] || v || '常温'}</Tag> },
                      { title: '质量状态', dataIndex: 'quality_status', width: 100, render: (v: string) => <Tag color={v === 'AVAILABLE' ? 'green' : 'orange'}>{QUALITY_LABEL[v] || v}</Tag> },
                      { title: '效期状态', dataIndex: 'expiry_state', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'NEAR_EXPIRY' ? 'orange' : 'green'}>{EXPIRY_LABEL[v] || v}</Tag> },
                    ]}
                  />
                  <div className="report-section-title mt-4">库存预警</div>
                  <Button className="my-2" size="small" onClick={() => setOnlyOpen(!onlyOpen)}>{onlyOpen ? '查看全部预警' : '只看待处理'}</Button>
                  <Table
                    className="mt-2" size="small" rowKey="id"
                    dataSource={alerts} pagination={false}
                    columns={[
                      { title: '预警单', dataIndex: 'alert_no', width: 140 },
                      { title: '类型', dataIndex: 'alert_type', width: 110, render: (v: string) => <Tag>{ALERT_TYPE[v] || v}</Tag> },
                      { title: '严重度', dataIndex: 'severity', width: 90, render: (v: string) => <Tag color={v === 'HIGH' ? 'red' : 'orange'}>{v === 'HIGH' ? '高' : v === 'MEDIUM' ? '中' : '低'}</Tag> },
                      { title: '对象', width: 180, render: (_v, r: any) => r.product_name || r.material_name || r.batch_no || '—' },
                      { title: '说明', dataIndex: 'message' },
                      { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'OPEN' ? 'red' : 'green'}>{ALERT_STATUS[v] || v}</Tag> },
                      { title: '操作', width: 80, render: (_v, r: any) => canOperate && r.status === 'OPEN' ? <Button size="small" onClick={() => confirm('关闭预警', r.alert_no + ' · ' + r.message, () => ack(r.id))}>关闭</Button> : null },
                    ]}
                  />
                </>
              ),
            },
            {
              key: 'returns', label: '退货处理', children: <ReturnWorkflow canOperate={canOperate} onStockChange={load} />,
            },
            {
              key: 'materials',
              label: '原料与入库',
              children: (
                <Row gutter={[14, 14]}>
                  <Col xs={24} xl={12}>
                    <div className="report-section-title">原料主数据</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.materials || []} pagination={false}
                      columns={[
                        { title: '编码', dataIndex: 'code', width: 90 },
                        { title: '原料', dataIndex: 'name', ellipsis: true },
                        { title: '类别', dataIndex: 'category', width: 90 },
                        { title: '安全库存', dataIndex: 'safety_stock', width: 90, align: 'right' },
                        { title: '入库量', dataIndex: 'inbound_qty', width: 80, align: 'right' },
                      ]}
                    />
                  </Col>
                  <Col xs={24} xl={12}>
                    <div className="report-section-title">入库验收单</div>
                    {po && <div role="status">采购单 {po} <Button size="small" onClick={() => setParams({ tab: 'materials' })}>查看全部入库</Button></div>}
                    <Table className="mt-2" size="small" rowKey="id" scroll={{ x: 760 }} dataSource={(data?.inboundReceipts || []).filter((r: any) => !po || r.po_no === po)} pagination={{ pageSize: 8 }}
                      locale={{ emptyText: po ? '未查到关联入库单，请核对收货进度' : '暂无入库记录' }}
                      columns={[
                        { title: '入库单', dataIndex: 'receipt_no', width: 205, render: (v: string, r: any) =>
                          <Space size={2}>
                            <Button type="link" size="small" onClick={() => setTask({kind:'receipt',id:r.id})}>{v}</Button>
                            {role !== 'SUPPLY_CHAIN' && <Link to={'/finance/ap-reconciliation?tab=ap&q=' + encodeURIComponent(v)}>对账</Link>}
                          </Space> },
                        { title: '采购单', dataIndex: 'po_no', width: 160, render: (v: string) => v || '未关联' },
                        { title: '供应商', dataIndex: 'supplier_name', ellipsis: true },
                        { title: '数量', dataIndex: 'total_qty', width: 80, align: 'right' },
                        { title: '质量', dataIndex: 'quality_status', width: 100, render: (v: string) => <Tag color={v === 'RELEASED' ? 'green' : 'orange'}>{v === 'RELEASED' ? '已放行' : ['QUARANTINE','PENDING'].includes(v) ? '待检' : v === 'REJECTED' ? '已驳回' : v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'production',
              label: '生产与报工',
              children: (
                <Row gutter={[14, 14]}>
                  <Col xs={24} xl={12}>
                    <div className="report-section-title">生产工单</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.productionOrders || []} pagination={false}
                      columns={[
                        { title: '工单', dataIndex: 'order_no', width: 130 },
                        { title: '产品', dataIndex: 'product_name', ellipsis: true },
                        { title: '计划/报工', width: 120, render: (_v, r: any) => `${r.reported_qty}/${r.planned_qty}` },
                        { title: '进度', width: 100, render: (_v, r: any) => <Progress size="small" percent={Number(r.progress || 0)} /> },
                      ]}
                    />
                  </Col>
                  <Col xs={24} xl={12}>
                    <div className="report-section-title">生产报工记录</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.productionReports || []} pagination={false}
                      columns={[
                        { title: '生产批号', dataIndex: 'batch_no', width: 160, render: (v: string) =>
                          v ? <Button size="small" type="link" onClick={() => loadTrace(v)}>{v} · 追溯</Button> : '—' },
                        { title: '物料批', dataIndex: 'material_batch_no', width: 140 },
                        { title: '报工数量', dataIndex: 'report_qty', width: 90, align: 'right' },
                        { title: '质量', dataIndex: 'quality_status', width: 90, render: (v: string) => <Tag color={v === 'RELEASED' ? 'green' : 'orange'}>{v === 'RELEASED' ? '已放行' : v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
            {
              key: 'trace',
              label: '质量追溯',
              children: (
                <div>
                  <Space wrap className="mb-3">
                    <Input value={batchNo} onChange={(e) => setBatchNo(e.target.value)} placeholder="请输入生产批号" style={{ width: 220 }} onPressEnter={() => !traceLoading && loadTrace(batchNo)} />
                    <Button icon={<SearchOutlined />} disabled={!batchNo.trim()} loading={traceLoading} onClick={() => loadTrace(batchNo)}>追溯</Button>
                  </Space>
                  {batch && <div className="mb-3">当前查询批号　{batch} <Button size="small" onClick={() => setParams({ tab: 'production' })}>返回生产报工</Button></div>}
                  {!batch ? <Alert type="info" message="在生产报工表点击批号，或输入要核对的批号。" /> :
                    traceFailed ? <Alert type="error" message="追溯加载失败，请重试" action={<Button onClick={() => loadTrace(batch)}>重试</Button>} /> :
                    traceLoading ? <span role="status">正在追溯批次…</span> : !trace?.found ? (
                    <Alert type="warning" showIcon message="未找到该批次的追溯记录" description="请确认批号，或检查生产报工、入库验收和出库记录。" />
                  ) : (
                    <>
                      <Descriptions size="small" column={3} bordered>
                        <Descriptions.Item label="批号">{trace.batchNo}</Descriptions.Item>
                        <Descriptions.Item label="生产工单">{trace.productionReports?.[0]?.order_no || '—'}</Descriptions.Item>
                        <Descriptions.Item label="物料批">{trace.productionMaterials?.length ? '见下方用料记录' : trace.productionReports?.[0]?.material_batch_no || '未记录'}</Descriptions.Item>
                        <Descriptions.Item label="质量检验" span={3}>
                          {(trace.inspections || []).map((x: any) => <Tag key={x.id} color={x.result === 'PASS' ? 'green' : 'orange'}>{x.inspection_no} · {x.result === 'PASS' ? '合格' : x.result === 'HOLD' ? '待定' : x.result}</Tag>)}
                        </Descriptions.Item>
                      </Descriptions>
                      <h3 className="mt-3 font-semibold">报工用料明细</h3>
                      <Table size="small" rowKey={(r:any)=>r.report_id + '-' + r.material_batch_no} dataSource={trace.productionMaterials || []}
                        locale={{emptyText:'无报工用料明细，请生产负责人核对原始报工单。'}} pagination={false}
                        columns={[
                          {title:'原料批号',dataIndex:'material_batch_no'},
                          {title:'实际扣料数量',dataIndex:'quantity'},
                        ]}/>
                      <h3 className="mt-3 font-semibold">同批号入库记录</h3>
                      <Table size="small" rowKey={(r:any)=>[r.receipt_no,r.material_batch_no,r.material_id].join('-')}
                        dataSource={trace.materialChain || []} pagination={false}
                        locale={{emptyText:'没有匹配的原料入库记录，请采购负责人核对批号和入库单。'}}
                        columns={[
                          {title:'入库单',dataIndex:'receipt_no'}, {title:'原料批号',dataIndex:'material_batch_no'},
                          {title:'原料',dataIndex:'material_name'}, {title:'供应商',dataIndex:'supplier_name'},
                          {title:'入库数量',dataIndex:'quantity'},
                        ]}/>
                      <Row gutter={[14, 14]} className="mt-3">
                        <Col xs={24} xl={12}>
                          <div className="report-section-title">成品去向</div>
                          <Table className="mt-2" size="small" rowKey="batch_no" dataSource={trace.outbounds || []} pagination={false}
                            columns={[
                              { title: '出库单', dataIndex: 'delivery_no', width: 140 },
                              { title: '销售订单', dataIndex: 'sales_order_no', width: 140 },
                              { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                            ]}
                          />
                        </Col>
                        <Col xs={24} xl={12}>
                          <div className="report-section-title">追溯链路</div>
                          <Table className="mt-2" size="small" rowKey="id" dataSource={trace.trace || []} pagination={false}
                            columns={[
                              { title: '销售订单', dataIndex: 'sales_order_no', width: 140 },
                              { title: '终端', dataIndex: 'terminal' },
                              { title: '出库单', dataIndex: 'delivery_no', width: 140 },
                            ]}
                          />
                        </Col>
                      </Row>
                    </>
                  )}
                </div>
              ),
            },
            {
              key: 'suppliers',
              label: '采购与供应商',
              children: (
                <>
                  <div className="report-section-title">采购订单</div>
                  <p className="text-sm text-slate-500">点开采购单核对订购、待检和可收数量。点「查收货」查看已关联的入库单。</p>
                  <Table className="mt-2" size="small" rowKey="id" scroll={{x:1050}} dataSource={data?.purchaseOrders || []} pagination={{ pageSize: 6 }}
                    columns={[
                      { title: '采购单', dataIndex: 'po_no', width: 200, render: (v: string, r: any) =>
                        <Space size={2}>
                          <Button type="link" size="small" onClick={() => setTask({kind:'order',id:r.id})}>{v}</Button>
                          <Button size="small" onClick={() => setParams({tab: 'materials', po: v})}>查收货</Button>
                        </Space> },
                      { title: '供应商', dataIndex: 'supplier_name' },
                      { title: '品项', render: (_, r: any) => r.line_count > 1 ? r.line_count + ' 个品项' : r.material_name || r.product_name || '—' },
                      { title: '审批', dataIndex: 'approval_status', render: (v: string) => v === 'APPROVED' ? '已批准' : v === 'PENDING' ? '待审批' : v },
                      { title: '数量', dataIndex: 'quantity', width: 80, align: 'right' },
                      { title: '已收', dataIndex: 'received_qty', width: 80, align: 'right' },
                      { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag>{v}</Tag> },
                    ]}
                  />
                  <Row gutter={[14, 14]} className="mt-4">
                    <Col span={14}>
                      <div className="report-section-title">首营资质</div>
                      <Table className="mt-2" size="small" rowKey="id" dataSource={data?.qualifications || []} pagination={false}
                        columns={[
                          { title: '供应商', dataIndex: 'supplier_name' },
                          { title: '证照类型', dataIndex: 'license_type', width: 140 },
                          { title: '效期', dataIndex: 'expiry_date', width: 110 },
                          { title: '状态', dataIndex: 'derived_status', width: 100, render: (v: string) => <Tag color={v === 'EXPIRED' ? 'red' : v === 'EXPIRING' ? 'orange' : 'green'}>{v === 'EXPIRED' ? '已过期' : v === 'EXPIRING' ? '临期' : '有效'}</Tag> },
                        ]}
                      />
                    </Col>
                    <Col span={10}>
                      <div className="report-section-title">供应商绩效</div>
                      <Table className="mt-2" size="small" rowKey="id" dataSource={data?.supplierEvals || []} pagination={false}
                        columns={[
                          { title: '供应商', dataIndex: 'supplier_name' },
                          { title: '评分', dataIndex: 'score', width: 70, align: 'right' },
                          { title: '等级', dataIndex: 'grade', width: 70, render: (v: string) => <Tag color={v === 'A' ? 'green' : v === 'B' ? 'blue' : 'orange'}>{v}</Tag> },
                        ]}
                      />
                    </Col>
                  </Row>
                </>
              ),
            },
            {
              key: 'planning',
              label: '补货与召回',
              children: (
                <Row gutter={[14, 14]}>
                  <Col xs={24} xl={12}>
                    <div className="report-section-title">补货建议</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.replenishment || []} pagination={false}
                      columns={[
                        { title: '产品', dataIndex: 'product_name' },
                        { title: '当前库存', dataIndex: 'current_qty', width: 100, align: 'right' },
                        { title: '建议补货', dataIndex: 'suggested_qty', width: 100, align: 'right' },
                      ]}
                    />
                  </Col>
                  <Col xs={24} xl={12}>
                    <div className="report-section-title">召回任务</div>
                    <Table className="mt-2" size="small" rowKey="id" dataSource={data?.recalls || []} pagination={false}
                      columns={[
                        { title: '召回单', dataIndex: 'recall_no', width: 160, render:(v:string,r:any)=>
                          <Button type="link" size="small" onClick={()=>setParams({tab:'planning',recall:String(r.id)})}>{v}</Button> },
                        { title: '产品', dataIndex: 'product_name' },
                        { title: '批号', dataIndex: 'batch_no', width: 120 },
                        { title: '状态', dataIndex: 'status', width: 80, render: (v: string) => <Tag color="orange">{v}</Tag> },
                      ]}
                    />
                  </Col>
                </Row>
              ),
            },
          ].filter((t) => meta.tabs.includes(t.key))}
        />
        <Drawer open={recallId>0} title="召回影响核对" width={760} onClose={()=>setParams({tab:'planning'})}>
          {recallError ? <Alert type="error" message="召回明细未载入，不能据此判断影响范围"
            action={<Button onClick={()=>setRetryRecall(n=>n+1)}>重新核对</Button>}/> :
            recall?.task?.id!==recallId ? '正在核对…' : <>
              <h3>{recall.task.recall_no} · {recall.task.product_name || '产品缺失'} · {recall.task.batch_no}</h3>
              <p>{recall.task.reason} · {recall.task.close_note || '未记录关闭依据'}</p>
              {(!recall.task.product_id || !recall.task.batch_no) ? <Alert type="warning" message="缺少产品或批号，请质量负责人核对原始单据"/> : <>
                <p>已识别客户 {recall.affectedCustomerCount} 家，另有 {recall.unidentifiedDeliveries} 张出库单缺客户编号。出库记录不代表已通知或已回收。</p>
                <Table size="small" rowKey="id" dataSource={recall.batches} columns={[
                  {title:'仓库',dataIndex:'warehouse_name'},{title:'库存数量',dataIndex:'quantity'},
                  {title:'锁定数量',dataIndex:'locked_qty'},{title:'质量状态',dataIndex:'quality_status',render:v=>v==='RECALLED'?'召回冻结':QUALITY_LABEL[v]||v},
                ]} locale={{emptyText:'未匹配库存，请仓库核对批号'}}/>
                <Table size="small" rowKey="delivery_id" dataSource={recall.customers} columns={[
                  {title:'出库单',dataIndex:'delivery_no'},{title:'销售单',dataIndex:'order_no'},
                  {title:'原单客户',dataIndex:'customer_name',render:v=>v?.trim()||'原单名称缺失'},
                  {title:'出库数量',dataIndex:'shipped_qty'},
                ]} locale={{emptyText:'没有匹配的有效出库单，请核对原始出库记录'}}/>
              </>}
            </>}
        </Drawer>
      </Card>
    </div>
  );
}
