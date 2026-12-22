// Only loaded by role-run.mjs in a newly initialized transient local cluster.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';

export async function verify(ctx) {
  const { origin, roles, sql, api } = ctx;
  assert.equal(origin, 'http://127.0.0.1:31949');
  assert.equal(sql("SELECT current_database() || ':' || inet_server_port()"), 'qa_leave:55483');
  assert.equal(sql("SELECT count(*) FROM sys_user WHERE id BETWEEN 920001 AND 920013 AND username LIKE 'qa_%'"), '13');
  const get = async (role, path, body, method) => {
    const response = await api(role,path,body,method);
    assert.ok(response.ok,role+' '+path+' unavailable HTTP '+response.status+' code '+response.code);
    return response.data;
  };
  const denied = async (code, role, path, body, method) => {
    const response = await api(role,path,body,method);
    assert.ok(!response.ok && (response.status === code || response.code === code),
      role+' '+path+' expected '+code+' got '+response.status+'/'+response.code);
  };
  const failures = [];
  const run = async (name, job) => {
    if (process.env.QA_CASES && !process.env.QA_CASES.split(',').includes(name)) return;
    try { await job(); console.log('PASS',name); }
    catch (e) {
      failures.push(name);
      console.log('FAILED',name, String(e.message).slice(0,300),String(e.stack).split('\n').filter(l=>l.includes('isolated/')).slice(0,3));
    }
  };
  const env = {...ctx,get,denied};
  await run('roles',async () => {
    for(const [key,role] of Object.entries(roles)){
      const self = await get(key,'/auth/me');
      assert.equal(self.role,role);
      assert.ok(self.permissions.pages.length > 0);
    }
  });
  await run('sales',()=>sales(env));
  await run('master',()=>master(env));
  await run('hr',()=>humanResources(env));
  await run('payroll',()=>payroll(env));
  assert.deepEqual(failures,[]);
}

async function sales({get,denied,sql}) {
  const customers='/sales/customers';
  const cust={name:'QA闭环测试客户',code:'QA-CUSTOMER-09',ownerId:920009,type:'TERMINAL'};
  await denied(403,'outside',customers,cust);
  const owner=await get('region',customers,cust);
  assert.ok(owner.id);
  const customerPath=customers+'/'+owner.id;
  await denied(403,'outside',customerPath+'/credit');
  await denied(403,'region',customerPath,{creditLimit:1000},'PUT');
  await get('finance',customerPath,{creditLimit:100000,paymentTermsDays:45},'PUT');
  assert.equal((await get('rep',customerPath+'/credit')).creditLimit,100000);
  const query='/sales/representatives?customerId='+owner.id;
  assert.deepEqual((await get('region',query)).map(x=>x.id),[920009]);
  sql('UPDATE sales.customer_assignment SET effective_from=CURRENT_DATE+2 WHERE customer_id='+owner.id);
  await denied(403,'rep',customerPath+'/credit');
  sql('UPDATE sales.customer_assignment SET effective_from=CURRENT_DATE WHERE customer_id='+owner.id);
  console.log('CUSTOMER authorized region, credit, effective date');

  const productId=Number(sql(`SELECT p.id FROM sales.product p JOIN public.sc_inventory i ON i.drug_id=p.id
    WHERE p.status='ACTIVE' AND p.unit_price>0 AND i.quantity-COALESCE(i.locked_qty,0)>=2
      AND i.expiry_date>CURRENT_DATE AND i.quality_status='AVAILABLE' AND i.status='AVAILABLE'
      AND EXISTS(SELECT 1 FROM sc.quality_inspection q WHERE q.batch_no=i.batch_no AND q.result='PASS')
      AND NOT EXISTS(SELECT 1 FROM sc.recall_task t WHERE t.batch_no=i.batch_no AND t.status<>'CLOSED')
    ORDER BY p.id LIMIT 1`));
  assert.ok(productId,'fresh cluster needs a released product fixture');
  const stock = () => Number(sql('SELECT SUM(quantity) FROM public.sc_inventory WHERE drug_id='+productId));
  const initial=stock();
  const order={customerId:owner.id,productId,quantity:2,idempotencyKey:randomUUID()};
  const created=await get('rep','/sales/orders',order);
  assert.ok(created.id);
  assert.equal((await get('rep','/sales/orders',order)).id,created.id);
  await denied(409,'rep','/sales/orders',{...order,quantity:1});
  const path='/sales/orders/'+created.id;
  await denied(403,'outside',path);
  await denied(409,'supply','/sc/fefo/allocate/'+created.id,{});
  await get('rep',path+'/transition',{status:'CONFIRMED'});
  assert.ok((await get('supply','/sc/fefo/orders')).some(o=>o.id===created.id));
  const delivery=await get('supply','/sc/fefo/allocate/'+created.id,{});
  assert.equal(stock(),initial-2);
  await denied(409,'rep',path+'/transition',{status:'CANCELLED'});
  const done=await get('rep',path+'/transition',{status:'COMPLETED'});
  assert.equal(done.deliveryId,delivery.id);
  assert.ok(done.invoiceId);
  assert.equal(stock(),initial-2);
  await denied(409,'supply','/sc/fefo/deliveries/'+delivery.id+'/cancel',{});
  const details=await get('rep',path);
  assert.equal(details.deliveryBatches.reduce((n,b)=>n+Number(b.remaining_qty),0),2);
  assert.equal(details.invoices.length,1);
  console.log('ORDER one shipment, one invoice, quantity -2');
  const unit=Number(created.amount)/2;
  for (const step of [1,2]) {
    const line=(await get('region',path)).deliveryBatches.find(b=>b.remaining_qty>0);
    const request={outboundBatchId:line.outbound_batch_id,reason:'合成退货 '+step,quantity:1,requestKey:randomUUID()};
    await denied(403,'rep',path+'/returns',request);
    const ret=await get('region',path+'/returns',request);
    assert.equal(ret.status,'CREATED');
    assert.equal((await get('region',path+'/returns',request)).returnId,ret.returnId);
    await denied(409,'region',path+'/returns',{...request,reason:'修改提交'});
    await denied(409,'region',path+'/returns',{...request,quantity:2,requestKey:randomUUID()});
    const w='/sc/returns/'+ret.returnId;
    const f='/finance/returns/'+ret.returnId+'/reversal';
    const credit={financeStatus:'REVERSED',refundAmount:unit,reason:'核对合成退货'};
    await denied(409,'finance',f,credit);
    await denied(403,'supply',w+'/finance',credit);
    await denied(403,'sales',w+'/quarantine',{});
    await get('supply',w+'/quarantine',{});
    await denied(422,'supply',w+'/inspect',{});
    await get('supply',w+'/inspect',{result:'PASS',note:'QA检验单 '+step});
    await denied(422,'supply',w+'/dispose',{});
    assert.equal(stock(),initial-3+step);
    await get('supply',w+'/dispose',{disposition:'RESTOCK'});
    await denied(409,'supply',w+'/dispose',{disposition:'RESTOCK'});
    assert.equal(stock(),initial-2+step);
    await denied(409,'finance',f,{...credit,refundAmount:unit+1});
    const evidence=await get('finance',f,credit);
    assert.ok(evidence.creditNoteNo);
    assert.equal((await get('finance',f,credit)).idempotent,true);
    assert.equal((await get('rep',path)).status,step===1?'COMPLETED':'REFUNDED');
    assert.equal((await get('rep',customerPath+'/credit')).usedCredit,step===1?unit:0);
    assert.equal(sql('SELECT count(*) FROM fin.credit_note WHERE return_order_id='+ret.returnId),'1');
    assert.equal(sql("SELECT count(*) FROM perf.bonus_clawback_ledger WHERE source_type='RETURN_ORDER' AND source_id="+ret.returnId),'1');
    assert.equal(sql("SELECT count(*) FROM audit.operation_log WHERE resource='sc.return_order' AND resource_id='"+ret.returnId+"'"),'5');
  }
  assert.equal(stock(),initial);
  console.log('RETURNS two partial returns, stock restored, outstanding 0, 2 credits each audited once');
}

async function master({ get,denied }) {
  const base='/master-data/';
  const primary={code:'QA-BASE-97',name:'QA主数据测试',type:'TERMINAL',creditLimit:54321,paymentTermsDays:47,creditHold:true};
  await denied(403,'rep',base+'customers',primary);
  const a=await get('admin',base+'customers',primary);
  const b=await get('admin',base+'customers',{...primary,code:'QA-BASE-98',name:'QA主数据对照'});
  assert.ok(a.id&&b.id);
  const view=async()=> (await get('admin',base+'customers?keyword=QA-BASE-97')).items[0];
  const previous=await view();
  assert.ok(previous.version);
  await get('admin',base+'customers/'+a.id,{name:'QA主数据修改',version:previous.version},'PUT');
  const updated=await view();
  assert.equal(updated.credit_limit,54321);
  assert.equal(updated.credit_hold,true);
  assert.equal(updated.payment_terms_days,47);
  await denied(409,'admin',base+'customers/'+a.id,{name:'QA过时更新',version:previous.version},'PUT');
  const alias={aliasName:'QA主档别名',partnerId:a.id};
  await get('admin',base+'terminal-aliases',alias);
  await denied(409,'admin',base+'terminal-aliases',{...alias,partnerId:b.id});
  const resolve=base+'terminal-aliases/resolve?terminal='+encodeURIComponent(alias.aliasName);
  assert.equal((await get('admin',resolve)).id,a.id);
  await denied(403,'rep',resolve);
  for (const page of ['suppliers','products','terminal-aliases','product-aliases']) {
    const list=await get('admin',base+page+'?size=3');
    assert.ok(Array.isArray(list.items) && list.items.length<=3,page+' page');
  }
  console.log('MASTER partial write keeps credit, terms, hold. Version guard, alias conflict, scope, 5 lists.');
}

async function requestAndApprove({sql,roles,get,denied},payload,submit) {
  const base='/oa/requests';
  sql(`UPDATE org.approval_route_step SET approver_employee_id=CASE approver_type
    WHEN 'HR' THEN 930004 WHEN 'FINANCE' THEN 930007 WHEN 'IT_ADMIN' THEN 930012
    WHEN 'CEO' THEN 930011 WHEN 'MANAGEMENT' THEN 930011 ELSE approver_employee_id END
    WHERE route_id IN (SELECT id FROM org.approval_route WHERE status='ACTIVE'
      AND request_type IN ('SALARY_ADJUST','PERMISSION','OTHER'))`);
  let body={title:'QA'+payload.requestType,content:'QA隔离审批检查',submissionKey:randomUUID(),...payload};
  if(submit) body=await submit(body);
  const request=await get('staff',base,body);
  assert.ok(request.route?.length);
  assert.equal((await get('staff',base,body)).id,request.id);
  await denied(409,'staff',base,{...body,title:'QA修改'});
  const action=base+'/'+request.id+'/approve';
  const approval={decision:'APPROVED',comment:'合成审批意见'};
  await denied(403,'peer',action,approval);
  const steps=[];
  for(const person of request.route){
    const key=Object.keys(roles)[person.approverId-930001];
    assert.ok(key && key!=='staff','unexpected isolated approver for '+body.requestType+' '+person.stepType);
    steps.push(key);
    await get(key,action,approval);
  }
  const stored=(await get('staff',base+'?scope=my')).find(r=>r.id===request.id);
  assert.equal(stored.status,'APPROVED');
  assert.equal(stored.history.length,steps.length);
  console.log('OA',body.requestType,steps.join('>'),stored.writeback_status);
  return stored;
}

async function bind(ctx){
  if(ctx.bound) return ctx.bound;
  const {get,sql,denied}=ctx;
  // A fresh unbound test account, no existing employee or permission changes.
  sql(`INSERT INTO sys_user(id,username,display_name,role,department_id,password_hash,created_at,updated_at,pending_promotion)
    SELECT 920014,'qa_bind','QA核对姓名','MEMBER','QAISO',crypt('${ctx.password}',gen_salt('bf',6)),now(),now(),false`);
  const base='/org/employees';
  const record={employeeNo:'QA-BIND-014',name:'QA核对姓名',departmentId:910001,managerId:930002};
  await denied(403,'staff',base,record);
  const created=await get('hr',base,record);
  assert.ok(created.id);
  const employee=base+'/'+created.id;
  await denied(403,'hr',employee+'/accounts');
  await denied(403,'hr',employee,{userId:920014},'PUT');
  assert.deepEqual((await get('admin',employee+'/accounts')).map(a=>a.id),[920014]);
  await get('admin',employee,{userId:920014},'PUT');
  assert.equal(sql('SELECT user_id FROM org.employee WHERE id='+created.id),'920014');
  assert.equal((await get('admin',employee+'/accounts')).length,0);
  console.log('HR profile created, ADMIN matching unbound account only, HR write denied on binding');
  ctx.bound=created;
  return created;
}

async function humanResources(ctx){
  const {sql,get}=ctx;
  const base='/org/employees';
  await bind(ctx);
  sql("UPDATE org.employee SET job_level='P3' WHERE id=930001");
  const target=Number(sql("SELECT id FROM org.position WHERE job_level='P4' AND status='ACTIVE' ORDER BY id LIMIT 1"));
  assert.ok(target,'active P4 position fixture required');
  const promotion=await requestAndApprove(ctx,{requestType:'PROMOTION',targetPositionId:target,targetJobLevel:'P4'});
  assert.equal(promotion.writeback_status,'APPLIED');
  assert.equal(sql('SELECT job_level FROM org.employee WHERE id=930001'),'P4');
  assert.equal((await get('hr',base+'/930001/promotions')).length,1);
  const permission=await requestAndApprove(ctx,{requestType:'PERMISSION',permissionCode:'REPORT_VIEW'});
  assert.equal(permission.writeback_status,'RECORDED');
  assert.equal((await get('staff','/auth/me')).role,'MEMBER');
  assert.equal((await requestAndApprove(ctx,{requestType:'OTHER'})).writeback_status,'RECORDED');
}

async function payroll(ctx) {
  const employee=await bind(ctx);
  const { chromium }=await import('../../node_modules/.ui-check/node_modules/playwright-core/index.mjs');
  const browser=await chromium.launch({channel:'msedge',headless:true});
  try {
    const p=await browser.newPage({viewport:{width:1440,height:980},serviceWorkers:'block'});
    p.setDefaultTimeout(12500);
    await p.route('**/*',r=>{
      const req=r.request(),u=new URL(req.url());
      if(u.origin===ctx.origin&&(req.method()==='GET'||(req.method()==='POST'&&
          /^\/api\/v1\/(auth\/login|oa\/requests)$/.test(u.pathname))))return r.continue();
      return r.abort();
    });
    await p.goto(ctx.origin+'/login');
    await p.locator('#username').fill('qa_bind');
    await p.locator('#password').fill(ctx.password);
    const login=p.waitForResponse(r=>r.url().endsWith('/api/v1/auth/login'));
    await p.locator('button[type=submit]').click();
    const account=(await (await login).json()).data;
    assert.equal(account.role,'MEMBER');
    assert.ok(account.token);
    ctx.bindSession(account.token);
    await p.waitForURL(u=>u.pathname!=='/login');
    await p.goto(ctx.origin+'/oa');
    const asEmployee=fn=>(role,...args)=>fn(role==='staff'?'bind':role,...args);
    const same={...ctx,get:asEmployee(ctx.get),
      denied:(code,role,...args)=>ctx.denied(code,role==='staff'?'bind':role,...args)};
    const submit=async body=>{
      await p.getByRole('button',{name:'发起申请'}).click();
      const dialog=p.getByRole('dialog');
      async function choose(field,option){
        await dialog.locator('#'+field).locator('xpath=ancestor::div[contains(@class,"ant-select-selector")]').click();
        await p.locator('.ant-select-item-option-content:visible').filter({hasText:option}).first().click();
      }
      await choose('requestType','调薪申请');
      await dialog.locator('#title').fill(body.title);
      await dialog.locator('#content').fill(body.content);
      await dialog.locator('#targetAmount').fill(String(body.targetAmount));
      await choose('adjustmentType','工资补发');
      await dialog.locator('#periodMonth').fill(body.periodMonth);
      const sent=p.waitForResponse(r=>r.url().endsWith('/api/v1/oa/requests')&&r.request().method()==='POST');
      await dialog.getByRole('button',{name:'提交审批'}).click();
      const response=await sent;
      assert.equal((await response.json()).code,200);
      console.log('EDGE bound member login and OA submission OK');
      const submitted=response.request().postDataJSON();
      assert.equal(submitted.requestType,'SALARY_ADJUST');
      assert.ok(submitted.submissionKey);
      assert.equal(ctx.sql('SELECT count(*) FROM oa.request WHERE applicant_id=920014'),'1');
      return submitted;
    };
    const check=async text=>{
      await p.reload();
      const row=p.locator('tr.ant-table-row').filter({hasText:'QASALARY_ADJUST'}).first();
      await row.locator('.ant-table-row-expand-icon').click();
      await p.getByText(text,{exact:false}).first().waitFor();
    };
    await payBound(same,employee,submit,check,browser);
  } finally { await browser.close(); }
}

async function payBound(ctx,employee,submitForm,check,browser) {
  const {get,sql,denied}=ctx;
  const period='2025-04';
  const source=await requestAndApprove(ctx,{requestType:'SALARY_ADJUST',targetAmount:120,periodMonth:period,adjustmentType:'SALARY'},submitForm);
  assert.equal(sql('SELECT applicant_id,applicant_employee_id FROM oa.request WHERE id='+source.id),'920014|'+employee.id);
  assert.ok(!(await get('peer','/oa/requests?scope=my')).some(x=>x.id===source.id));
  const base='/finance/payroll/';
  const adj=Number(sql("SELECT id FROM fin.payroll_adjustment WHERE source_type='OA' AND source_id="+source.id));
  assert.ok(adj);
  assert.equal(sql('SELECT employee_id FROM fin.payroll_adjustment WHERE id='+adj),String(employee.id));
  const status=()=>sql('SELECT status FROM fin.payroll_adjustment WHERE id='+adj);
  const submit=base+'adjustments/'+adj+'/';
  console.log('PAY adjustment',status());
  assert.equal(status(),'PENDING_DIRECT_MANAGER');
  await denied(403,'peer',submit+'direct-approve',{});
  await get('lead',submit+'direct-approve',{});
  assert.equal(status(),'PENDING_DEPT_MANAGER');
  await get('head',submit+'dept-approve',{});
  assert.equal(status(),'PENDING_FINANCE');
  await denied(403,'boss',submit+'finance-approve',{});
  await get('finance',submit+'finance-approve',{});
  assert.equal(status(),'APPROVED');
  const mine=async()=> (await get('staff','/oa/requests?scope=my')).find(r=>r.id===source.id).payroll;
  assert.equal((await mine()).adjustment_status,'APPROVED');
  const entries=await get('finance',base+'candidates?month='+period);
  const lines=entries.map(r=>({sourceId:r.adjustment_id,employeeId:r.employee_id,payee:r.employee_name,amount:r.amount}));
  assert.equal(lines.length,1);
  assert.deepEqual(lines[0],{sourceId:adj,employeeId:employee.id,payee:'QA核对姓名',amount:120});
  const batches=base+'batches';
  const create=batches+'?month='+period;
  const wrong=[{...lines[0],employeeId:930002}];
  await denied(409,'finance',create,wrong);
  const draft=await get('finance',create,lines);
  assert.equal(draft.created,true);
  const archive=batches+'/'+draft.batchId;
  await denied(409,'finance',archive+'/submit',wrong);
  await get('finance',archive+'/cancel',{reason:'QA归档测试'});
  const old=await get('finance',archive);
  assert.ok(old.archived&&old.lines.length===1);
  assert.equal(old.status,'CANCELLED');
  assert.equal(old.schedule.month,period);
  assert.equal(old.lines[0].source_id,adj);
  assert.equal(old.lines[0].employee_id,employee.id);
  assert.equal(old.lines[0].amount,120);
  const batch=await get('finance',create,lines);
  assert.equal(batch.created,true);
  const path=batches+'/'+batch.batchId;
  await get('finance',path+'/submit',lines);
  await get('finance',path+'/finance-approve',{});
  await get('finance',path+'/dispatch',{});
  const receipt={reference:'QA-SIMULATED-00001',amount:120};
  await denied(422,'finance',path+'/mark-paid',{});
  await denied(422,'finance',path+'/mark-paid',{...receipt,amount:119});
  const pending=await get('finance',path);
  assert.equal(pending.receipt_reference,null);
  assert.equal(pending.lines.length,1);
  assert.equal(pending.lines[0].source_id,adj);
  assert.equal(pending.lines[0].payee,'QA核对姓名');
  assert.equal(pending.lines[0].employee_id,employee.id);
  assert.equal((await mine()).batch_status,'DISPATCHED');
  await check('已登记投送，待回执');
  console.log('EDGE pending receipt: empty or wrong amount refused');
  assert.equal((await get('finance',path)).status,'DISPATCHED');
  await registerReceipt(browser,ctx,period,batch,receipt);
  assert.equal((await get('finance',path+'/mark-paid',receipt)).replayed,true);
  await denied(409,'finance',path+'/mark-paid',{...receipt,reference:'TEST-002'});
  const posted=await mine();
  assert.equal(posted.batch_status,'PAID');
  assert.equal(posted.receipt_recorded,true);
  assert.ok(!('receipt_reference' in posted));
  const finalBatch=await get('finance',path);
  assert.equal(finalBatch.receipt_amount,120);
  assert.equal(finalBatch.receipt_reference,receipt.reference);
  assert.equal(finalBatch.receipt_user_id,920007);
  assert.equal(sql("SELECT count(*) FROM fin.payroll_batch_line WHERE source_type='ADJUSTMENT' AND source_id="+adj),'1');
  await check('已登记支付回执');
  console.log('EDGE one employee, one OA source, one adjustment, one active line, PAID visible on reload');
  assert.equal((await get('finance',base+'candidates?month='+period)).length,0);
  console.log('PAY approved once, cancellation archived, same-total change denied, simulated receipt replay, applicant sees status');
}

async function registerReceipt(browser,{origin,password},month,batch,receipt){
  const p=await browser.newPage({viewport:{width:1440,height:980},serviceWorkers:'block'});
  const endpoint='/api/v1/finance/payroll/batches/'+batch.batchId+'/mark-paid';
  p.setDefaultTimeout(11000);
  let posted=0;
  await p.route('**/*',r=>{
    const req=r.request(),u=new URL(req.url());
    if(u.origin!==origin) return r.abort();
    if(req.method()==='GET'||(req.method()==='POST'&&u.pathname==='/api/v1/auth/login')) return r.continue();
    if(req.method()==='POST'&&u.pathname===endpoint) {
      posted++;
      const body=req.postDataJSON();
      if(body.reference===receipt.reference&&Number(body.amount)===receipt.amount) return r.continue();
    }
    return r.abort();
  });
  await p.goto(origin+'/login');
  await p.locator('#username').fill('qa_finance');
  await p.locator('#password').fill(password);
  await p.locator('button[type=submit]').click();
  await p.waitForURL(u=>u.pathname!=='/login');
  await p.goto(origin+'/finance/payroll-payments?month='+month);
  const row=p.locator('tr.ant-table-row').filter({hasText:batch.batchNo}).first();
  const modal=p.locator('.ant-modal:visible').last();
  const details=async text=>{
    await row.locator('button').filter({hasText:/明\s*细/}).first().click();
    await modal.getByText(text,{exact:true}).first().waitFor();
    await modal.getByText('QA核对姓名',{exact:true}).first().waitFor();
    await modal.locator('.ant-modal-close').click();
    await p.locator('.ant-modal:visible').waitFor({state:'hidden'});
  };
  await details('尚未登记');
  await row.getByRole('button',{name:'登记回执'}).click();
  await modal.getByRole('button',{name:'确认登记'}).click();
  await modal.getByText(/请核对回执编号/).waitFor();
  assert.equal(posted,0);
  await modal.getByLabel('回执编号').fill(receipt.reference);
  await modal.getByLabel(/回执实付金额/).fill(receipt.amount.toFixed(2));
  const sent=p.waitForResponse(r=>r.url().endsWith(endpoint));
  await modal.getByRole('button',{name:'确认登记'}).click();
  assert.equal((await (await sent).json()).code,200);
  assert.equal(posted,1);
  await p.reload();
  await row.getByText('回执已登记').waitFor();
  await details(receipt.reference);
  console.log('EDGE finance payment page: pending, empty form blocked, simulated receipt once, detail persisted');
}
