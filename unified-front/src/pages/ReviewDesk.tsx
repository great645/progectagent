import { useState } from 'react';
import { App, Alert, Button, Card, Descriptions, Drawer, Input, InputNumber, Popconfirm, Select, Space, Table, Tabs, Tag } from 'antd';
import request from '@/api/request';

const titles:Record<string,string>={CHECK:'月结差异整改',AR:'回款认领与核销',CLOSE:'月结与期间锁定',CORRECT:'锁定期更正申请',RETURN:'退货奖金复核',HANDOVER:'异动交接',COUNT:'库存盘点',LOSS:'报损',TRACE:'批次追踪'};
const domains={FINANCE:['AR','CHECK','CLOSE','CORRECT','RETURN'],HR:['HANDOVER'],SUPPLY_CHAIN:['COUNT','LOSS','TRACE']};
const states:Record<string,string>={ASSIGNED:'待接单',ACTIVE:'处理中',REVIEW:'待复核',CLOSED:'已关闭',CANCELLED:'已撤销'};
const verbs:Record<string,string>={SIGN:'接收人签收',ASSIGN:'派单',TAKE:'接单',SUBMIT:'提交整改',SEND_BACK:'退回补充',CLOSE:'复核关闭',CANCEL:'撤销'};
const names:Record<string,string>={month:'期间',locked:'锁定',exceptions:'差异',documents:'单据',kind:'类别',document:'单据号',related:'关联单据',delivery:'发货',status:'状态',id:'编号',amount:'金额',balance:'净未收',paid_amount:'已收',credits:'贷项合计',received:'流水合计',receipts:'流水',order_no:'订单',customer_id:'客户编号',invoice_no:'发票',delivery_no:'发货单',issue_date:'开票日',quantity:'数量',production:'生产用料',quality:'质检',recalls:'召回',shipments:'发货与退货',locked_qty:'锁定数',warehouse_id:'仓库',drug_id:'产品',batch_no:'批号',quality_status:'质量状态',unit_cost:'单位成本',expiry_date:'有效期',employee_no:'工号',linked:'绑定账号',customers:'客户',reports:'下属人数',subordinates:'下属',approvals:'审批',routes:'固定节点',departments:'负责部门',pending:'在途单据',payroll:'工资审批',return_no:'退货单',refund_amount:'退款',credit:'贷项',credit_status:'贷项状态',ledger_status:'追回状态',clawback_amount:'台账金额',applied_amount:'已扣',action:'动作',actor:'操作人编号',note:'说明',created_at:'时间',material_batch_no:'物料批',inspection_no:'质检单',recall_no:'召回单',document_no:'单号',compared:'对照值',related_no:'关联号',customer_name:'客户',result:'结果'};
function Evidence({data}:{data:any}){
  const fields=Object.entries(data).filter(([k,v])=>k!=='version'&&!Array.isArray(v));
  return <>
    <Descriptions bordered size="small" column={{xs:1,sm:2}} items={fields.map(([k,v])=>({key:k,label:names[k]||k,children:typeof v==='boolean'?(v?'是':'否'):String(v??'—')}))}/>
    {Object.entries(data).map(([k,v])=>Array.isArray(v)&&<div key={k} className="my-3">
      <b>{names[k]||k} · {v.length}</b>
      {v.length>0&&<Table size="small" scroll={{x:'max-content'}} dataSource={v.map((r,i)=>({...r,key:i}))} pagination={{pageSize:5,hideOnSinglePage:true}}
        columns={Object.keys(v[0]).map(field=>({title:names[field]||field,dataIndex:field,render:(x:any)=>field==='action'?verbs[x]:String(x??'—')}))}/>}
    </div>)}
  </>;
}

export default function ReviewDesk({area,month,onChange}:{area:keyof typeof domains;month?:string;onChange?:()=>void}){
  const {message}=App.useApp();
  const [show,setShow]=useState(false),[busy,setBusy]=useState(false);
  const [data,setData]=useState<any>(),[view,setView]=useState<any>(),[current,select]=useState<any>();
  const [tab,setTab]=useState('list'),[note,setNote]=useState(''),[label,setLabel]=useState<string>();
  const [customer,setCustomer]=useState<number|null>(),[matches,setMatches]=useState<any[]>();
  const initial=()=>({kind:domains[area][0],month:month||new Date().toLocaleDateString('sv-SE').slice(0,7)});
  const [draft,setDraft]=useState<any>(initial);
  const update=(v:any)=>{setDraft({...draft,...v});setView(undefined);setMatches(undefined)};
  const run=async(fn:()=>Promise<void>)=>{
    setBusy(true);
    try{await fn()}catch(e:any){message.error(e.response?.data?.message||e.message||'操作失败')}finally{setBusy(false)}
  };
  const load=async()=>{setData((await request.get('/reviews',{params:{area}})).data.data)};
  const choose=(r?:any)=>{select(r);setNote('');setLabel(undefined)};
  const act=(action:string)=>run(async()=>{
    await request.post('/reviews/'+current.id,{action,note,diagnosis:label});
    message.success(verbs[action]+'成功');choose();onChange?.();await load();
  });
  const mine=current?.assignee===data?.me;
  const options=current?.state==='ASSIGNED'&&mine?['TAKE']:current?.state==='ACTIVE'&&mine?['SUBMIT']:current?.state==='REVIEW'&&!mine?['SEND_BACK','CLOSE']:[];
  if(current&&current.creator===data.me&&!['CLOSED','CANCELLED'].includes(current.state))options.push('CANCEL');
  const amount:Record<string,string>={COUNT:'实盘数量',LOSS:'报损数量',AR:'本次到账金额',RETURN:'批准追回金额'};
  const feedback=(a:any)=><Alert className="my-3" type="info" message={a.prediction?'本地 AI 建议 · '+data.labels[a.prediction]:'相似案例不足或意见分散，以下仅为核对清单'}
    description={<>{a.draft}<div>{a.neighbors.map((n:any)=>' #'+n.id+' '+data.labels[n.label]+' · 距离 '+n.distance.toFixed(2)).join(' / ')}</div></>}/>;
  const newCase=<Space direction="vertical" className="w-full">
    <Space wrap>
      <Select style={{width:185}} value={draft.kind} options={domains[area].map(value=>({value,label:titles[value]}))}
        onChange={kind=>{setDraft({...initial(),kind});setView(undefined);setMatches(undefined)}}/>
      <Input type="month" aria-label="复核期间" value={draft.month} onChange={e=>update({month:e.target.value})}/>
      {!['CLOSE','CORRECT'].includes(draft.kind)&&<Input value={draft.key||''} placeholder={draft.kind==='CHECK'?'差异单号':draft.kind==='AR'?'发票号':draft.kind==='RETURN'?'退货单号':area==='HR'?'工号':'库存行编号'} onChange={e=>update({key:e.target.value})}/>}
      {amount[draft.kind]&&<InputNumber style={{width:155}} min={0} placeholder={amount[draft.kind]} value={draft.proposed??null} onChange={proposed=>update({proposed})}/>}
      <Button type="primary" disabled={!draft.month||(!['CLOSE','CORRECT'].includes(draft.kind)&&!draft.key?.trim())} loading={busy} onClick={()=>run(async()=>{setView(undefined);setView((await request.post('/reviews/preview',draft)).data.data)})}>查证与分析</Button>
    </Space>
    {draft.kind==='AR'&&<details>
      <summary className="cursor-pointer text-blue-700 mb-2">不知道发票号？按客户和金额查找</summary>
      <Space wrap>
        <InputNumber style={{width:180}} placeholder="付款客户编号" value={customer} onChange={v=>{setCustomer(v);setMatches(undefined)}}/>
        <Button disabled={!customer||!draft.proposed} loading={busy} onClick={()=>run(async()=>{
          setMatches((await request.get('/reviews/matches',{params:{customer,amount:draft.proposed}})).data.data)
        })}>按到账金额找发票</Button>
      </Space>
      {matches&&<Table size="small" rowKey="invoice_no" dataSource={matches} pagination={{pageSize:4}} columns={[
        {title:'候选发票',dataIndex:'invoice_no'},{title:'到期日',dataIndex:'due_date'},{title:'未收',dataIndex:'balance'},
        {title:'核销后余额',dataIndex:'difference'},{title:'操作',render:(_,r:any)=><Button disabled={r.difference<0} onClick={()=>update({key:r.invoice_no})}>选择核对</Button>}
      ]}/>}
    </details>}
    {view&&<>
      <Evidence data={view.source}/>{feedback(view.advice)}
      <Space wrap>
        <Select showSearch optionFilterProp="label" style={{width:200}} placeholder="接单人" value={draft.assignee} options={data.people.map((u:any)=>({value:u.id,label:u.display_name+' #'+u.id}))} onChange={assignee=>setDraft({...draft,assignee})}/>
        <Input maxLength={40} placeholder={draft.kind==='AR'?'唯一到账流水号':'依据或批准凭证编号'} value={draft.reference||''} onChange={e=>setDraft({...draft,reference:e.target.value})}/>
        {draft.kind==='HANDOVER'&&<>
          <Input placeholder="接收人工号" value={draft.recipientNo||''} onChange={e=>setDraft({...draft,recipientNo:e.target.value})}/>
          <Input.TextArea maxLength={500} placeholder="交接清单（接收人可见）" value={draft.items||''} onChange={e=>setDraft({...draft,items:e.target.value})}/>
        </>}
        <Button onClick={()=>setDraft({...draft,note:view.advice.draft})}>采用核查草稿</Button>
      </Space>
      <Input.TextArea className="my-2" maxLength={500} placeholder="处理要求与凭证说明" value={draft.note||''} onChange={e=>setDraft({...draft,note:e.target.value})}/>
      <Button type="primary" disabled={!draft.reference?.trim()||!draft.assignee||!draft.note?.trim()||(amount[draft.kind]&&draft.proposed==null)||(draft.kind==='HANDOVER'&&(!draft.recipientNo?.trim()||!draft.items?.trim()))} loading={busy} onClick={()=>run(async()=>{
        await request.post('/reviews',{...draft,snapshot:view.snapshot});
        message.success('已派单');setView(undefined);setDraft(initial());setMatches(undefined);setTab('list');choose();await load();
      })}>确认派单</Button>
    </>}
  </Space>;
  return <>
    <Button loading={busy&&!show} onClick={()=>run(async()=>{await load();setDraft(initial());setShow(true)})}>{{HR:'异动交接',FINANCE:'财务复核',SUPPLY_CHAIN:'库存复核'}[area]}</Button>
    <Drawer rootClassName="review-desk" width="min(850px, 100vw)" title="业务复核与 AI 建议" open={show} onClose={()=>{setShow(false);setCustomer(undefined);setMatches(undefined);choose();setView(undefined);setDraft(initial());setTab('list')}} >
      {data&&<>
        <Alert type="warning" message={data.posting?'复核关闭将执行核销、锁账、库存或追回变更。更正申请、交接与追踪仅留档。':'核销、锁账、库存与奖金执行未启用。更正申请、交接与追踪仅留档。'}/>
        <Tabs activeKey={tab} onChange={setTab} items={[{key:'list',label:'办理与历史',children:<>
          <Table size="small" rowKey="id" scroll={{x:560}} pagination={{pageSize:5,hideOnSinglePage:true}} dataSource={data.cases} columns={[
            {title:'编号',dataIndex:'id'},{title:'任务',render:(_,r:any)=>titles[r.kind]},{title:'原单',dataIndex:'source_key'},
            {title:'接单人编号',dataIndex:'assignee'},{title:'进度',render:(_,r:any)=><Tag>{states[r.state]}</Tag>},
            {title:'操作',render:(_,r:any)=><Button type="link" onClick={()=>choose(current?.id===r.id?undefined:r)}>{current?.id===r.id?'收起':'查看'}</Button>}
          ]}/>
          {current&&<Card size="small" title={'#'+current.id+' · '+titles[current.kind]+' · '+current.source_key}>
            <p>{current.period}　依据 {current.reference}　{amount[current.kind]} {current.proposed}</p>
            {current.kind==='HANDOVER'&&<p>接收人 #{current.recipient} · {current.signed_at||'待签收'} · {current.handover_items}</p>}
            {feedback(JSON.parse(current.advice))}
            <Evidence data={{...JSON.parse(current.evidence),处理记录:JSON.parse(current.events)}}/>
            {options.length>0&&<Space wrap>
              <Input placeholder="处理说明或签收凭证" maxLength={500} value={note} onChange={e=>setNote(e.target.value)}/>
              {options.includes('CLOSE')&&<Select style={{width:240}} placeholder="实际核查方向" value={label} onChange={setLabel} options={Object.keys(data.labels).map(value=>({value,label:data.labels[value]}))}/>}
              {options.map(v=><Popconfirm key={v} title={verbs[v]+' #'+current.id+'？'} onConfirm={()=>act(v)}><Button disabled={!note.trim()||(v==='CLOSE'&&!label)} danger={v==='CANCEL'} loading={busy}>{verbs[v]}</Button></Popconfirm>)}
            </Space>}
          </Card>}
        </>},{key:'new',label:'查原单与派单',children:newCase}]}/>
      </>}
    </Drawer>
  </>;
}

export function DocumentDrill({period}:{period:string}){
  const [data,setData]=useState<any>();
  const [filter,setFilter]=useState<string>();
  const {message}=App.useApp();
  const groups=[...new Set<string>((data?.documents||[]).map((r:any)=>r.kind))];
  const docs=(kind?:string)=>(data?.documents||[]).filter((r:any)=>!kind||r.kind===kind);
  return <>
    <Button onClick={async()=>{
      try{setFilter(undefined);setData((await request.get('/reviews/documents',{params:{period}})).data.data)}
      catch{message.error('未取得本期单据')}
    }}>查原单</Button>
    {data&&<Drawer title={period+' · '+(data?.locked?'已锁定':'未锁定')} open={!!data} onClose={()=>setData(undefined)} width="min(800px, 100vw)">
      <p>按单据日期汇总，含各状态原始金额。选择分类核对来源，账面损益以财务总览为准。</p>
      <Space wrap>
        <Button onClick={()=>setFilter(undefined)}>全部</Button>
        {groups.map(k=><Button key={k} type={filter===k?'primary':'default'} onClick={()=>setFilter(k)}>
          {k} · {(docs(k).reduce((a:number,r:any)=>a+Math.round(Number(r.amount)*100),0)/100).toFixed(2)}
        </Button>)}
      </Space>
      <Evidence key={filter} data={{documents:docs(filter)}}/>
    </Drawer>}
  </>
}
