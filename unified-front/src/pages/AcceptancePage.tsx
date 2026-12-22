import { Link } from 'react-router-dom';
import { useApprovalFilter } from '@/utils/useApprovalFilter';
import { useEffect, useState } from 'react';
import { App, Button, Select, Card, Col, Row, Table, Tag } from 'antd';
import { acceptanceApi } from '@/api/acceptanceApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const followUp: Record<string, [string, string]> = {
  FIN_BATCH_COVERAGE: ['财务 · 批次发票关联', '/finance/ap-reconciliation?tab=batch'],
  FIN_BATCH_COST_MATCH: ['财务 · 批次发票关联', '/finance/ap-reconciliation?tab=batch'],
  FIN_RECONCILE: ['财务 · 总览', '/finance'],
  SC_OUTBOUND_QTY: ['仓管 · 库存', '/supply-chain/inventory'],
  SC_STOCK_NON_NEGATIVE: ['仓管 · 库存', '/supply-chain/inventory'],
  PERF_FINANCE_ALIGN: ['销售 · 绩效', '/sales-performance'],
  TW_EVIDENCE: ['合规 · 发票证据', '/terminal-review'],
  SC_QUALIFICATION: ['采购 · 供应商资质', '/supply-chain/procurement?tab=suppliers'],
  ORG_BASE: ['人事 · 员工档案', '/org'],
};

const STATUS: Record<string, { color: string; label: string }> = {
  PASS: { color: 'green', label: '通过' },
  WARN: { color: 'orange', label: '注意' },
  FAIL: { color: 'red', label: '失败' },
};

export default function AcceptancePage() {
  const { message } = App.useApp();
  const [data, setData] = useState<any>(null);
  const [loading, setLoading] = useState(true);

  const [filter, setFilter] = useApprovalFilter<string>('result', '');
  const [failed, setFailed] = useState(false);
  const [month,setMonth] = useApprovalFilter<string>('month','');
  const [receipt,setReceipt] = useApprovalFilter<string>('compareReceipt','');
  const [recording,setRecording] = useState(false);
  const record = async () => {
    setRecording(true);
    try {
      const result = (await acceptanceApi.recheck(data.month)).data.data;
      setData(result);
      setFailed(false);
      message.success('已记录复查结果，可在操作日志按回执查询');
    } catch {message.error('未确认复查记录，请先刷新核对最近回执');}
    finally {setRecording(false);}
  };
  const [reload, setReload] = useState(0);
  useEffect(() => {
    let active = true;
    setLoading(true);
    setFailed(false);
    acceptanceApi.overview(receipt,month)
      .then(res => { if (active) setData(res.data.data); })
      .catch(() => { if (active) { setData(null); setFailed(true); message.error('验收数据加载失败'); } })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [message, reload, receipt, month]);

  return (
    <div>
      <PageHeader
        title="全局验收"
        subtitle="优先核查失败项，再查看需要注意的数据边界。"
        extra={<Tag color={data?.overall === 'PASS' ? 'green' : data?.overall === 'WARN' ? 'orange' : 'red'}>{loading ? '检查中' : STATUS[data?.overall]?.label || '未获取结果'}</Tag>}
      />
      {failed && <p role="alert">未能获取检查结果，请重新检查。不能据此判定通过。</p>}
      {data && <div role="status" className="mb-3">前端接口版本 operations-1　服务接口版本 {data.serviceContract || '未知'}　数据库版本 {data.schemaVersion ? 'V' + data.schemaVersion : '未知'}
        {(data.serviceContract !== 'operations-1' || !(data.schemaVersion >= 57)) &&
          <strong className="text-amber-700">　版本尚未核实，请先联系发布负责人核对环境。</strong>}</div>}
      <Row gutter={[14, 14]}>
        <Col xs={12} lg={6}><MetricCard label="检查项" value={data?.summary?.total ?? 0} /></Col>
        <Col xs={12} lg={6}><MetricCard label="通过" value={data?.summary?.pass ?? 0} tone="green" /></Col>
        <Col xs={12} lg={6}><MetricCard label="注意" value={data?.summary?.warn ?? 0} tone="amber" /></Col>
        <Col xs={12} lg={6}><MetricCard label="失败" value={data?.summary?.fail ?? 0} tone="red" /></Col>
      </Row>
      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <div className="filter-row">
          <label>毛利与绩效月份 <input type="month" disabled={recording} value={month||data?.month||''}
            onChange={e=>{setReceipt('');setMonth(e.target.value);}}/></label>
          <span>回款勾稽及其余检查覆盖全部记录。仅对照同月留档。</span>
          <Select value={filter} onChange={setFilter} style={{ width: 140 }}
            options={[{ label: '全部检查项', value: '' }, ...Object.entries(STATUS).map(([value,s]) => ({ value, label: s.label }))]} />
          <Button loading={loading} disabled={recording} onClick={() => setReload(n => n + 1)}>重新检查</Button>
          <Select showSearch allowClear optionFilterProp="label" aria-label="选择对照回执" style={{width:340}}
            placeholder="选择历史留档，默认最近一次" value={receipt || undefined} disabled={loading || recording}
            onChange={v=>setReceipt(v || '')} options={(data?.receipts||[]).map((r:any)=>({
              value:r.resource_id,label:String(r.created_at).slice(0,19)+' · '+r.username+' · '+r.resource_id
            }))}/>
          {receipt && !loading && !data?.previous?.length && <span>找不到对照回执，请重新选择</span>}
          <Button disabled={loading || !data || !!receipt} title={receipt?'请先清除历史对照再留档':'生成本次检查回执'} loading={recording} onClick={record}>复查并留档</Button>
          {data?.receipt && <span role="status">本次回执 {data.receipt}</span>}
          {data?.previous?.length > 0 && <span>对照留档 {data.previous[0].username} · {String(data.previous[0].created_at).slice(0,19)} · {data.previous[0].resource_id}</span>}
        </div>
        <Table scroll={{ x: 900 }}
          size="small"
          rowKey="key"
          loading={loading}
          dataSource={(data?.checks || []).filter((item: any) => !filter || item.status === filter)}
          pagination={false}
          columns={[
            { title: '检查项', dataIndex: 'label', width: 240 },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={STATUS[v]?.color || 'default'}>{STATUS[v]?.label || v}</Tag> },
            { title: '对照留档',width:180,render:(_,item:any)=>{
              const previous=data?.previous?.find((v:any)=>v.key===item.key);
              return previous ? (STATUS[previous.status]?.label || previous.status) + ' · ' + previous.value : '无留档';
            }},
            { title: '结果', dataIndex: 'value', width: 220 },
            { title: '说明', dataIndex: 'detail' },
            { title: '建议核对岗位与入口', width: 190, render: (_, item: any) => {
              const target = followUp[item.key];
              return target ? <Link to={target[1]}>{target[0]}</Link> : '请联系平台管理员';
            } },
          ]}
        />
        <div className="text-xs text-slate-400 mt-3">
          “注意”标识需核对的边界情况。“失败”项需修复后重新检查。留档记录复查人和当次结果，不代表派单或关单。
        </div>
      </Card>
    </div>
  );
}
