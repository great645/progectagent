import { useCallback, useEffect, useState } from 'react';
import { Alert, App, Button, Form, Input, Modal, Radio, Select, Space, Table, Tag } from 'antd';
import { useSearchParams } from 'react-router-dom';
import { supplyApi } from '@/api/supplyApi';

const stages: Record<string, string> = {
  CREATED: '仓库待收货隔离', QUARANTINE: '仓库待检验', INSPECTED: '仓库待处置',
  RESTOCKED: '已回库 · 待财务复核', DESTROYED: '已销毁 · 待财务复核',
  REJECTED: '检验未通过 · 退货驳回', CLOSED: '已结案',
};
const financeStages: Record<string, string> = {
  REVERSED: '已红冲', RECOVERED: '已追回', WRITTEN_OFF: '已核销', PENDING: '待财务处理',
};
export const returnStage = (value: string) => stages[value] || value || '待核对';
export const financeStage = (row: any) => row.status === 'REJECTED' ? '无需红冲'
  : row.finance_status === 'PENDING' && !['RESTOCKED', 'DESTROYED', 'CLOSED'].includes(row.status)
    ? '等待仓库' : financeStages[row.finance_status] || '待核对';

export function ReturnFilter({ rows, children }: { rows: any[]; children: (filtered: any[]) => React.ReactNode }) {
  const [params, change] = useSearchParams();
  const q = params.get('returnQ') || '';
  const stage = params.get('returnStage') || '';
  const filter = (name: string, value?: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(name, value); else next.delete(name);
    change(next, { replace: true });
  };
  const filtered = rows.filter(r => (!stage || r.status === stage) &&
    [r.return_no, r.terminal, r.order_no, r.delivery_no, r.batch_no, r.invoice_no, r.finance_reference]
      .join(' ').toLowerCase().includes(q.trim().toLowerCase()));
  return <>
    <div className="filter-row mb-3">
      <Input value={q} allowClear placeholder="单号、客户或批号" aria-label="搜索退货" onChange={e => filter('returnQ', e.target.value)} />
      <Select value={stage || undefined} allowClear placeholder="全部退货进度" aria-label="退货进度" style={{minWidth:190}}
        onChange={v => filter('returnStage', v)} options={Object.entries(stages).map(([value,label]) => ({ value,label }))} />
      <span role="status">共 {filtered.length} 单</span>
      {(q || stage) && <Button type="link" onClick={() => {
        const next = new URLSearchParams(params); next.delete('returnQ'); next.delete('returnStage'); change(next);
      }}>清除筛选</Button>}
    </div>
    {children(filtered)}
  </>;
}

const actions: Record<string, { action: 'quarantine'|'inspect'|'dispose'; text: string }> = {
  CREATED: { action: 'quarantine', text: '收货隔离' },
  QUARANTINE: { action: 'inspect', text: '登记检验' },
  INSPECTED: { action: 'dispose', text: '登记处置' },
};

export default function ReturnWorkflow({ canOperate, onStockChange }: { canOperate: boolean; onStockChange: () => void }) {
  const { message } = App.useApp();
  const [rows, setRows] = useState<any[]>([]);
  const [state, setState] = useState<'ready'|'loading'|'error'>('loading');
  const [target, setTarget] = useState<any>(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [form] = Form.useForm();
  const disposition = Form.useWatch('disposition', form);
  const result = Form.useWatch('result', form);
  const next = actions[target?.status];
  const load = useCallback(async () => {
    setState('loading');
    try {
      setRows((await supplyApi.returns()).data.data);
      setState('ready');
    } catch { setRows([]); setState('error'); }
  }, []);
  useEffect(() => { void load(); }, [load]);
  const save = async () => {
    if (!next || saving) return;
    try {
      const values = await form.validateFields();
      setSaving(true); setError('');
      const receipt = (await supplyApi.handleReturn(target.id, next.action, values)).data.data;
      message.success(receipt.return_no + ' · ' + returnStage(receipt.status));
      setTarget(null);
      await load();
      if (receipt.status === 'RESTOCKED') onStockChange();
    } catch (e: any) {
      if (!e?.errorFields) setError(e.response?.data?.message || e.message || '登记未确认，请刷新原退货单核对');
    } finally { setSaving(false); }
  };
  return <>
    <Space wrap className="mb-3">
      <span>按原出库批次收货。隔离和检验均不增加可用库存，处置完成后交财务复核。</span>
      <Button loading={state === 'loading'} onClick={load}>刷新退货</Button>
    </Space>
    {!canOperate && <p>当前岗位仅可查阅，处置由供应链岗位办理。</p>}
    {state === 'error' ? <Alert type="error" showIcon message="退货清单读取失败，请重试" action={<Button onClick={load}>重试</Button>}/> :
      <ReturnFilter rows={rows}>{items =>
        <Table rowKey="id" size="small" loading={state === 'loading'} dataSource={items} scroll={{x:1220}}
          pagination={{pageSize:10,showSizeChanger:false}} locale={{emptyText:'当前筛选下没有退货单'}}
          columns={[
            {title:'退货单 / 出库单',render:(_,r) => <>{r.return_no}<br/>{r.delivery_no || '待核对'}</>},
            {title:'客户 / 产品',render:(_,r) => <>{r.terminal}<br/>{r.product_name}</>},
            {title:'批号 / 仓库',render:(_,r) => <>{r.batch_no}<br/>{r.warehouse_name}</>},
            {title:'件数',dataIndex:'quantity',align:'right'},
            {title:'退货原因 / 检验依据',render:(_,r) => <>{r.reason}<br/>{r.note}</>},
            {title:'进度',render:(_,r) => <><Tag>{returnStage(r.status)}</Tag><br/>{r.finance_reference || financeStage(r)}</>},
            {title:'处理',fixed:'right',width:108,render:(_,r) => canOperate && actions[r.status] ?
              <Button size="small" onClick={() => { form.resetFields(); setError(''); setTarget(r); }}>{actions[r.status].text}</Button> : '—'},
          ]}/>
      }</ReturnFilter>}
    <Modal open={!!target} title={next?.text} confirmLoading={saving} okText={'确认' + (next?.text || '')}
      onOk={save} onCancel={() => !saving && setTarget(null)} okButtonProps={{danger: disposition === 'DESTROY' || result === 'FAIL'}}>
      <p>{target?.return_no} · {target?.terminal}</p>
      <p>{target?.product_name} · 批号 {target?.batch_no} · {target?.warehouse_name} · {target?.quantity} 件</p>
      <p>退货原因　{target?.reason}</p>
      {target?.note && <p>检验依据　{target.note}</p>}
      {next?.action === 'quarantine' && <Alert type="info" message="请核对实物、数量和批号并完成物理隔离后再登记。" />}
      <Form form={form} layout="vertical" preserve={false}>
        {next?.action === 'inspect' && <>
          <Form.Item label="检验结果" name="result" rules={[{required:true,message:'请选择实际检验结果'}]}>
            <Radio.Group options={[{value:'PASS',label:'合格，待处置'},{value:'FAIL',label:'不合格，驳回退货'}]} />
          </Form.Item>
          <Form.Item label="检验依据" name="note" rules={[{required:true,whitespace:true,message:'请填写检验单号或结论依据'}]}>
            <Input.TextArea rows={3} maxLength={300} showCount />
          </Form.Item>
        </>}
        {next?.action === 'dispose' && <>
          <Form.Item label="处置方式" name="disposition" rules={[{required:true,message:'请选择实际处置方式'}]}>
            <Radio.Group options={[{value:'RESTOCK',label:'回原批次库存'},{value:'DESTROY',label:'登记已销毁'}]} />
          </Form.Item>
          <Alert showIcon type="warning" message={disposition === 'DESTROY' ?
            '仅在已按公司流程完成销毁后登记。登记后无法在此撤回。' : '回库会增加原库存。请选择已核对的处置方式，登记后交财务复核。'}/>
        </>}
      </Form>
      {error && <Alert type="error" message={error} showIcon/>}
    </Modal>
  </>;
}
