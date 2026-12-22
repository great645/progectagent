import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {browse} from './role-walk.mjs';
const roles={staff:'MEMBER',lead:'DEPT_MANAGER',head:'DEPT_MANAGER',hr:'HR',peer:'MEMBER',supply:'SUPPLY_CHAIN',finance:'FINANCE',sales:'SALES_DIRECTOR',rep:'SALES_REP',region:'SALES_MANAGER',boss:'MANAGEMENT',admin:'ADMIN',outside:'SALES_MANAGER'};
const password='Qa'+randomUUID().replaceAll('-','').slice(0,21)+'8';
function seed(sql){
  assert.equal(sql('SELECT current_database()'),'qa_leave');
  sql(`BEGIN;
  CREATE EXTENSION IF NOT EXISTS pgcrypto;
  INSERT INTO md_department(id,code,name,type) VALUES(910001,'QAISO','验收部门','IT');
  INSERT INTO sys_user(id,username,display_name,role,department_id,password_hash,created_at,updated_at,pending_promotion)
    SELECT id,login,login,role,'QAISO',crypt('${password}',gen_salt('bf',6)),now(),now(),false FROM (VALUES
    ${Object.entries(roles).map(([key,role],i)=>"("+(920001+i)+",'qa_"+key+"','"+role+"')").join(',')}) AS account(id,login,role);
  UPDATE sys_user SET region_id=(SELECT min(id) FROM sales.sales_region) WHERE id IN (920008,920009,920010);
  INSERT INTO org.employee(id,employee_no,user_id,name,department_id,status,job_level)
    SELECT id+10000,'QA-'||id,id,username,910001,'ACTIVE','P6' FROM sys_user WHERE id BETWEEN 920001 AND 920013;
  UPDATE sys_user SET region_id=(SELECT max(id) FROM sales.sales_region) WHERE id=920013;
  UPDATE org.employee SET manager_id=930002 WHERE id=930001;
  UPDATE md_department SET leader_employee_id=930003 WHERE id=910001;
  -- The isolated demo HR seat points at a newly-created test employee. No rule or role is changed.
  UPDATE org.approval_route_step SET approver_employee_id=930004
    WHERE approver_type='HR' AND route_id=(SELECT id FROM org.approval_route WHERE request_type='LEAVE' AND status='ACTIVE' ORDER BY priority,id LIMIT 1);
  INSERT INTO kb_knowledge_base(id,name,created_by,department_id,is_public,is_deleted,created_at,updated_at)
    VALUES(940001,'QA公开制度',920004,'QAISO',true,false,now(),now());
  INSERT INTO kb_eval_dataset(id,kb_id,question,expected_answer,expected_chunk_ids,created_by,created_at)
    VALUES(940001,940001,'验收问题','验收答案',ARRAY[1,2]::bigint[],920004,now()),
          (940002,940001,'验收无引用',NULL,NULL,920004,now()),
          (940003,940001,'验收空数组','',ARRAY[]::bigint[],920004,now());
  COMMIT;`);
}
const leave={requestType:'LEAVE',title:'QA接口请假',content:'合成请假事由',startDate:'2027-01-11',endDate:'2027-01-12',days:2,submissionKey:randomUUID()};
export async function run({origin,sql,logs,initPassword}){
  seed(sql);
  const tokens={};
  async function api(role,path,body,method){
    assert.ok(path.startsWith('/')&&!path.startsWith('//'));
    const r=await fetch(origin+'/api/v1'+path,{method:method || (body?'POST':'GET'),redirect:'error',headers:{'Content-Type':'application/json',...(role?{Authorization:'Bearer '+tokens[role]}:{})},body:body?JSON.stringify(body):undefined});
    const json=await r.json();
    const ok=r.ok && json.code===200;
    if(!ok)console.log('NON-2XX',role,path,'HTTP',r.status,'code',json.code,String(json.message||'').slice(0,100));
    return {ok,status:r.status,...json};
  }
  for(const key of Object.keys(roles)){
    const res=await api(null,'/auth/login',{username:'qa_'+key,password});
    if(!res.ok)console.log(logs().split('\n').filter(l=>l.includes('Exception:')).slice(-3).map(l=>l.slice(0,150)));
    assert.ok(res.ok&&res.data?.token,key+' login failed');
    assert.equal(res.data.role,roles[key]); tokens[key]=res.data.token;
  }
  console.log('AUTH 13 synthetic logins, 10 distinct roles verified');
  const stages = {
    '--login-check':['login-check'], '--ux':['ux'], '--cycle': ['cycle'], '--delta': ['delta'], '--balance': ['balance'], '--m1': ['m1'], '--remaining': ['remaining'], '--later-only': ['later'],
    '--m10': ['m1','remaining','later'], '--trial': ['trial'], '--trial-check': ['trial']
  };
  const selected = Object.keys(stages).find(flag => process.argv.includes(flag));
  if (selected) {
    assert.equal(origin, 'http://127.0.0.1:31949');
    try {
      for(const stage of stages[selected]){
        const {verify}=await import('./'+stage+'.mjs');
        await verify({api,sql,origin,password,initPassword});
      }
    } finally {
      console.log('SQL diagnostics',logs().split('\n').filter(l=>l.includes('PSQLException:')).slice(-3));
    }
    return;
  }
  if (process.argv.includes('--closure')) {
    assert.equal(origin, 'http://127.0.0.1:31949');
    const { verify } = await import('./closure.mjs');
    try { await verify({origin, password, roles, sql, api, bindSession(token){ tokens.bind=token; }}); }
    finally {
      const errors = logs().split('\n').filter(l => /PSQLException:|SQLState|Caused by: .*Exception|ERROR .*Exception/.test(l));
      console.log('SQL diagnostics',errors.slice(-6).map(l=>l.slice(0,200)));
    }
    return;
  }
  const requests='/oa/requests';
  const create=body=>api('staff',requests,body);
  const decide=(role,id)=>api(role,requests+'/'+id+'/approve',{decision:'APPROVED',comment:'验收'+role});
  const inspect=async()=>{
    const failures=[];
    for(const [key,path] of [['supply','/terminal-warning/two-invoice'],['sales','/sales-perf/overview'],['finance','/finance/overview'],['supply','/sc/overview'],['hr','/org/overview'],['staff','/kb'],['staff','/eval/940001/dataset'],['hr','/audit/logs?limit=300'],['staff','/approvals/center']]){
      const r=await api(key,path);
      if(path==='/approvals/center'?r.status!==403:!r.ok)failures.push(path);
      if(path==='/eval/940001/dataset' && r.data?.length!==3)failures.push('dataset count');
      console.log('READ',roles[key],path,r.status,r.code,Array.isArray(r.data)?r.data.length:r.data?.rows?.length??r.data?.inventory?.length??r.data?.employees?.length??(r.data?.month||'-'));
    }
    return failures;
  };
  try{
    const failures=await inspect();
    if(!process.argv.includes('--field') && !process.argv.includes('--menus')) {
    const bad=await create({...leave,submissionKey:randomUUID(),endDate:'2027-01-01'});
    console.log('INVALID date',bad.status,bad.code);
    assert.ok(!bad.ok);
    const [a,b]=await Promise.all([create(leave),create(leave)]);
    console.log('RETRY',a.status,a.code,b.status,b.code,'created',sql("SELECT count(*) FROM oa.request WHERE applicant_id=920001"),'same id',Boolean(a.data?.id&&a.data.id===b.data?.id));
    assert.equal(bad.status,400);
    assert.ok(a.ok&&b.ok);
    assert.equal(sql('SELECT count(*) FROM oa.request WHERE applicant_id=920001'),'1');
    const id=Number(a.data.id);
    console.log('ROUTE',a.data.route.map(x=>x.stepType).join(' > '));
    const denied=await decide('peer',id);
    console.log('WRONG APPROVER',denied.status,denied.code);
    assert.equal((await decide('head',id)).status,403);
    assert.equal((await decide('staff',id)).status,403);
    const future=(await api('head',requests)).data.find(x=>x.id===id);
    assert.equal(future.can_approve,false);
    assert.ok(!(await api('peer',requests)).data.some(x=>x.id===id));
    assert.equal(sql('SELECT current_step FROM oa.request WHERE id='+id),'1');
    console.log('DENIAL peer, later manager and applicant; no state change');
    for (const key of ['lead','head','hr']){
      const list=await api(key,'/approvals/center');
      const event=list.data?.find?.(r=>r.source==='OA'&&r.sourceId===id);
      console.log('INBOX',key,list.status,list.code,'actionable',event?.canApprove,'dates',!!event?.startDate);
      assert.ok(event?.canApprove && event.startDate===leave.startDate);
      const result=await decide(key,id);
      console.log('STEP',key,result.status,result.code,result.data?.status);
      assert.equal(result.data.status,key==='hr'?'APPROVED':'PENDING');
    }
    const read=await api('staff',requests);
    const row=read.data?.find?.(r=>r.id===id);
    console.log('APPLICANT',row?.status,row?.writeback_status,'history',row?.history?.length??'absent');
    console.log('DB',sql("SELECT status,writeback_status,(SELECT count(*) FROM oa.request_step WHERE request_id="+id+" AND decided_at IS NOT NULL) FROM oa.request WHERE id="+id));
    assert.equal(a.data.id,b.data.id);
    assert.equal(denied.status,403);
    assert.equal(row.status,'APPROVED');
    assert.equal(row.writeback_status,'RECORDED');
    assert.deepEqual(row.history.map(s=>s.comment),['验收lead','验收head','验收hr']);
    assert.ok(!('submission_key' in row));
    const audit=sql("SELECT operation,count(*) FROM audit.operation_log WHERE resource='oa.request' AND resource_id='"+id+"' GROUP BY operation ORDER BY operation");
    console.log('AUDIT',audit);
    assert.equal(audit,'OA_APPROVE|3\nOA_LEAVE_RECORD|1\nOA_SUBMIT|1');
    assert.equal((await create({...leave,title:'改动内容'})).status,409);
    const retry=await create(leave);
    assert.equal(retry.data.id,id);
    assert.equal(retry.data.status,'APPROVED');
    const another=await create({...leave,submissionKey:randomUUID()});
    assert.ok(another.ok&&another.data.id!==id);
    assert.equal(sql('SELECT count(*) FROM oa.request WHERE applicant_id=920001'),'2');
    console.log('RETRY after completion OK; new key + identical form allowed');
    assert.ok(!('history' in (await api('head',requests)).data.find(x=>x.id===id)));
    const rejected=await api('lead',requests+'/'+another.data.id+'/approve',{decision:'REJECTED',comment:'合成驳回'});
    assert.equal(rejected.data.status,'REJECTED');
    const declined=(await api('staff',requests)).data.find(x=>x.id===another.data.id);
    assert.equal(declined.history.length,1);
    assert.equal(declined.history[0].comment,'合成驳回');
    assert.notEqual(declined.writeback_status,'RECORDED');
    assert.equal((await decide('head',another.data.id)).status,409);
    console.log('REJECT persisted, no recorded writeback, later decision blocked');
    }
    for(const [key,paths] of Object.entries({
      finance:['finance/overview','finance/ap/payables','finance/batch-links/coverage','finance/payroll/batches','finance/payroll/payment-schedule','finance/income-statement','finance/budget/overview'],
      hr:['org/overview'],staff:['org/overview','master-data/raw-tables'],supply:['sc/overview','terminal-warning/two-invoice'],
      sales:['sales-perf/overview','sales/customers','sales/orders'],region:['sales-perf/overview','sales/orders','finance/bonus/overview'],rep:['sales-perf/overview','sales/customers','sales/orders'],lead:['approvals/center'],boss:['approvals/center'],admin:['audit/logs?limit=300']
    }))for(const path of paths){
      const r=await api(key,'/'+path);
      const fields=Object.entries(r.data||{}).filter(([k,v])=>Array.isArray(v)).map(([k,v])=>k+'='+v.length);
      console.log('SCOPE',key,path,r.status,r.code,Array.isArray(r.data)?r.data.length:fields.join(','),r.data?.demoFallback??'-');
    }
    const entry=process.argv.includes('--menus')?(await import('./role-browser.mjs')).browse:browse;
    await entry({origin,password,roles,sql,api});
    assert.deepEqual(failures,[]);
  }finally{
    console.log('SQL diagnostics',logs().split('\n').filter(line=>/PSQLException:|SQLState|Caused by: .*Exception|ERROR .*Exception/.test(line)).map(l=>l.slice(0,180)).slice(-9));
  }
}


