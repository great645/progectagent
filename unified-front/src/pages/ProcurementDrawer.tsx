import { useEffect, useRef, useState } from 'react';
import { Alert, App, Button, Descriptions, Drawer, Form, Input, InputNumber, Select, Space, Table, Tag } from 'antd';
import { supplyApi } from '@/api/supplyApi';
import { useDecision } from '@/components/enterprise/Decision';

export type ProcurementTask = { kind: 'new' } | { kind: 'order' | 'receipt'; id: number };
type Props = {
  task: ProcurementTask;
  canOperate: boolean;
  close: () => void;
  reload: () => void;
  navigate: (task: ProcurementTask) => void;
};

const required = [{ required: true, message: '请补齐此项' }];
const lineName = (line: any) => line.material_name || line.product_name || '未识别品项';
const remaining = (line: any) => Math.max(0, Number(line.quantity) - Number(line.received_qty || 0) - Number(line.pending_qty || 0));
const options = (rows: any[] = []) => rows.map(row => ({
  label: [row.name, row.code, row.unit, row.qualified === false && '资质不全或过期'].filter(Boolean).join(' · '),
  value: row.id, disabled: row.qualified === false,
}));
const quality: Record<string, string> = { PENDING: '待检', RELEASED: '已放行', REJECTED: '已驳回' };

export default function ProcurementDrawer({ task, canOperate, close, reload, navigate }: Props) {
  const { message } = App.useApp();
  const confirm = useDecision();
  const [form] = Form.useForm();
  const [state, setState] = useState<any>(null);
  const [failure, setFailure] = useState('');
  const [revision, setRevision] = useState(0);
  const [saving, setSaving] = useState(false);
  const busy = useRef(false);
  const itemType = Form.useWatch('itemType', form) || 'materials';
  const lineId = Form.useWatch('lineId', form);
  const qty = Form.useWatch('quantity', form);
  const cost = Form.useWatch('unitCost', form);
  const order = state?.order;
  const receipt = state?.receipt;
  const lines: any[] = state?.lines || [];
  const selected = lines.find(line => line.id === lineId);
  const open = order && !['CLOSED', 'CANCELLED', 'RECEIVED'].includes(order.status);
  const receiving = canOperate && open && order.approval_status === 'APPROVED' && lines.some(l => remaining(l) > 0);
  const inspection = canOperate && receipt?.status === 'RECEIVED' && receipt.quality_status === 'PENDING';
  const id = task.kind === 'new' ? 0 : task.id;
  const refresh = () => setRevision(n => n + 1);

  useEffect(() => {
    let active = true;
    setFailure('');
    setState(null);
    form.resetFields();
    const request = task.kind === 'new' ? supplyApi.procurementOptions()
      : task.kind === 'order' ? supplyApi.purchase(id) : supplyApi.receipt(id);
    request.then(res => {
      if (!active) return;
      const data = res.data.data;
      setState(data);
      if (data.order && data.lines.length === 1) form.setFieldValue('lineId', data.lines[0].id);
    }).catch(() => { if (active) setFailure('单据或可选资料加载失败，请重试。'); });
    return () => { active = false; };
  }, [form, id, task.kind, revision]);

  const run = async (action: () => Promise<any>, feedback: string) => {
    if (busy.current || !canOperate) return;
    busy.current = true;
    setSaving(true);
    try {
      const result = (await action()).data.data;
      message.success(feedback);
      reload();
      if (result.receipt) navigate({ kind: 'receipt', id: result.receipt.id });
      else navigate({ kind: 'order', id: result.order.id });
      refresh();
    } catch (error: any) {
      const reason = error?.response?.data?.message;
      if (reason && error.response.status < 500) message.error(reason);
      else setFailure('提交结果未确认，请先关闭并核对单据列表，避免重复登记。');
    } finally {
      busy.current = false;
      setSaving(false);
    }
  };

  const create = (values: any) => {
    const { itemType, itemId, supplierId, warehouseId, quantity, unitCost, expectedDate } = values;
    const label = (rows: any[], key: number) => rows.find(r => r.id === key)?.name;
    const product = itemType === 'materials' ? { materialId: itemId } : { drugId: itemId };
    confirm('创建采购单', <>{label(state.suppliers, supplierId)} · {label(state.warehouses, warehouseId)}
      <div>{label(state[itemType], itemId)} · {quantity} × ¥{unitCost}，预计 {expectedDate} 到货</div>
      创建后需另行审批，尚未收货。</>, () => run(() => supplyApi.createPurchase({
        supplierId, warehouseId, items: [{ ...product, quantity, unitCost, expectedDate }],
      }), '采购单已创建，等待审批'));
  };

  const receive = (values: any) => {
    if (!selected || !order.warehouse_id) return;
    const { batchNo, quantity, productionDate, expiryDate } = values;
    confirm('登记收货', <>{order.po_no} · {order.warehouse_name} · {lineName(selected)}
      <div>{batchNo} · 本次 {quantity} {selected.unit} · 有效期至 {expiryDate}</div>
      登记后进入待检，请核实实物批号与数量。</>, () => run(() => supplyApi.receive({
        purchaseOrderId: order.id, warehouseId: order.warehouse_id,
        lines: [{ poLineId: selected.id, batchNo: batchNo.trim(), quantity, productionDate, expiryDate }],
      }), '收货已登记，请核对待检入库单'));
  };

  const title = task.kind === 'new' ? '新建采购单' : task.kind === 'order' ? '采购与收货' : '入库验收';
  return <Drawer title={title} width={640} open onClose={() => { if (!saving) close(); }}>
    {failure ? <Alert type="error" message={failure} action={!state && <Button onClick={refresh}>重试</Button>} />
      : !state ? <span role="status">正在读取单据与可用资料…</span> :
      <Form form={form} layout="vertical" disabled={saving} initialValues={{ itemType: 'materials' }}
        onFinish={task.kind === 'new' ? create : receive}>
        {task.kind === 'new' && <>
          <Form.Item name="supplierId" label="供应商" rules={required} extra="仅可选资质有效的供应商。资质异常请先核对首营资料。">
            <Select showSearch optionFilterProp="label" options={options(state.suppliers)} />
          </Form.Item>
          <Form.Item name="warehouseId" label="收货仓库" rules={required}>
            <Select showSearch optionFilterProp="label" options={options(state.warehouses)} />
          </Form.Item>
          <Form.Item name="itemType" label="采购类别">
            <Select options={[{ label: '原料', value: 'materials' }, { label: '成品', value: 'products' }]}
              onChange={() => { form.resetFields(['itemId', 'unitCost']); }} />
          </Form.Item>
          <Form.Item name="itemId" label="品项" rules={required}>
            <Select showSearch optionFilterProp="label" options={options(state[itemType])} />
          </Form.Item>
          <Space wrap>
            <Form.Item name="quantity" label="采购数量" rules={required}><InputNumber min={1} precision={0} /></Form.Item>
            <Form.Item name="unitCost" label="单价（元）" rules={required}><InputNumber min={0.01} precision={2} /></Form.Item>
            <Form.Item name="expectedDate" label="预计到货日" rules={required}><Input type="date" /></Form.Item>
          </Space>
          <p className="mb-3">本单金额 ¥{((qty || 0) * (cost || 0)).toFixed(2)} · 每次创建一个品项，可分批收货。</p>
          <Button type="primary" htmlType="submit" loading={saving}>核对采购单</Button>
        </>}
        {(order || receipt) && <>
          <Descriptions bordered size="small" column={1}>
            <Descriptions.Item label="采购单">{(order || receipt).po_no || '未关联'}</Descriptions.Item>
            <Descriptions.Item label="供应商">{(order || receipt).supplier_name}</Descriptions.Item>
            <Descriptions.Item label="收货仓库">{(order || receipt).warehouse_name || '未指定'}</Descriptions.Item>
            {order && <Descriptions.Item label="审批">{order.approval_status === 'APPROVED'
              ? '已通过 · ' + (order.approved_by || '—') : open ? '待审批' : '已结束'}</Descriptions.Item>}
            {receipt && <Descriptions.Item label="验收">{receipt.receipt_no} · {quality[receipt.quality_status] || receipt.quality_status} {receipt.reject_reason}</Descriptions.Item>}
          </Descriptions>
          <Table size="small" className="my-4" rowKey="id" dataSource={lines} pagination={false} scroll={{x: 570}}
            columns={[
              { title: '品项', render: (_, l: any) => lineName(l) },
              { title: order ? '订购' : '到货', dataIndex: 'quantity' },
              { title: '单价', dataIndex: 'unit_cost' },
              ...(order ? [
                { title: '已收', dataIndex: 'received_qty' }, { title: '待检', dataIndex: 'pending_qty' },
                { title: '可登记', render: (_: unknown, l: any) => remaining(l) },
              ] : [{ title: '批次', dataIndex: 'batch_no' }, { title: '有效期', dataIndex: 'expiry_date' }]),
            ]} />
        </>}
        {order && state.receipts.map((r: any) => <Button key={r.id} type="link"
          onClick={() => navigate({kind:'receipt', id:r.id})}>{r.receipt_no} · {quality[r.quality_status] || r.quality_status}</Button>)}
        {canOperate && open && order.approval_status === 'PENDING' &&
          <div className="mt-3"><Button type="primary" onClick={() => confirm('批准采购', <>
            {order.po_no} · {order.supplier_name} · 共 {lines.length} 行，合计 ¥{lines.reduce((s,l) => s + l.quantity*l.unit_cost,0).toFixed(2)}
            <div>通过后可登记收货。请核对明细和供应商资质。</div></>,
            () => run(() => supplyApi.approvePurchase(order.id), '采购已通过，可按实物批次登记收货'))}>批准采购</Button></div>}
        {receiving && !order.warehouse_id && <Alert type="warning" message="采购单未指定仓库，请先核对收货仓库。" />}
        {receiving && order.warehouse_id && <>
          <Form.Item name="lineId" label="本次收货品项" rules={required}>
            <Select options={lines.map(l => ({value:l.id, label:l.line_no + ' · ' + lineName(l) + ' · 可登记 ' + remaining(l), disabled: !remaining(l)}))} />
          </Form.Item>
          <Form.Item name="batchNo" label="实物批号" rules={[{ required: true, whitespace: true }]}><Input maxLength={64} /></Form.Item>
          <Space wrap>
            <Form.Item name="quantity" label="本次收货" rules={[...required, { type: 'number', max: selected ? remaining(selected) : 0, message: '不能超过可登记数量' }]}>
              <InputNumber min={1} precision={0} />
            </Form.Item>
            <Form.Item name="productionDate" label="生产日期" rules={required}><Input type="date" /></Form.Item>
            <Form.Item name="expiryDate" label="有效期至" rules={required}><Input type="date" /></Form.Item>
          </Space>
          <Button type="primary" htmlType="submit" disabled={!selected}>登记收货</Button>
        </>}
        {inspection && <>
          <Alert type="warning" message="放行会更新库存与采购进度，并触发应付生成。请先核对每一批的验收结果。" />
          <Space wrap className="mt-3">
            <Button type="primary" onClick={() => confirm('验收放行',
              <>{receipt.receipt_no} · {receipt.warehouse_name} · 全单 {lines.length} 行
                <div>批次 {lines.map(l => l.batch_no).join('、')}。确认验收合格后将更新库存并触发应付生成。</div></>,
              () => run(() => supplyApi.release(receipt.id), '已放行，请财务按入库单号核对应付'))}>验收放行</Button>
            <Button danger onClick={() => confirm('驳回入库', receipt.receipt_no + ' · 驳回后本单不可放行，请说明原因。', reason => {
              if (!reason.trim()) { message.warning('驳回必须说明原因'); return; }
              return run(() => supplyApi.rejectReceipt(receipt.id, reason.trim()), '入库单已驳回');
            }, true)}>驳回入库</Button>
          </Space>
        </>}
        {receipt && <div className="mt-4">
          {receipt.quality_status === 'RELEASED' && <Tag color="green">已放行，请财务按入库单号核对应付</Tag>}
          {receipt.purchase_order_id && <Button onClick={() => navigate({ kind: 'order', id: receipt.purchase_order_id })}>返回采购单</Button>}
        </div>}
      </Form>}
  </Drawer>;
}
