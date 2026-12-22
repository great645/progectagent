import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {chromium} from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function verify({api,sql,origin,password}) {
  assert.equal(origin,'http://127.0.0.1:31949');
  assert.equal(sql('select current_database()'),'qa_leave');
  const ok=async(...args)=>{const r=await api(...args);assert.ok(r.ok,args[1]+' '+r.message);return r.data};
  const browser=await chromium.launch({channel:'msedge',headless:true});
  const errors=[];
  const pages=new Map();
  async function open(role,path) {
    if(!pages.has(role)){
      const page=await browser.newPage({viewport:{width:1480,height:920}});
      page.setDefaultTimeout(10000);
      await page.route('**/*',r=>new URL(r.request().url()).origin===origin?r.continue():r.abort());
      page.on('pageerror',e=>errors.push(role+' '+e.message.slice(0,120)));
      await page.goto(origin+'/login');
      await page.locator('#username').fill('qa_'+role);
      await page.locator('#password').fill(password);
      await page.locator('button[type=submit]').click();
      await page.waitForURL(u=>u.pathname!=='/login');
      pages.set(role,page);
    }
    const page=pages.get(role);
    await page.goto(origin+path);
    return page;
  }

  const month=sql("select to_char(current_date,'YYYY-MM')");
  const root='/reviews', preview=async(role,d)=>ok(role,root+'/preview',{month,...d});
  const ids={finance:920007,supply:920006,hr:920004};
  async function assign(role,d){
    const view=await preview(role,d);
    const body={month,note:view.advice.draft,reference:'QA-'+randomUUID(),assignee:ids[role],...d,snapshot:view.snapshot};
    const {id}=await ok(role,root,body);
    return {id,body,view};
  }
  const step=(role,id,action)=>ok(role,root+'/'+id,{action,note:'QA '+action,diagnosis:'AMOUNT'});
  async function pending(role,d){
    const task=await assign(role,d);
    await step(role,task.id,'TAKE');
    await step(role,task.id,'SUBMIT');
    return task;
  }
  async function close(role,d){
    const task=await pending(role,d);
    await step('admin',task.id,'CLOSE');
    return task;
  }
  const deny=async(code,...args)=>assert.equal((await api(...args)).code,code);
  try {
    sql(`insert into md_customer(id,code,name,type,status) values(991010,'DX-C','客户现名','TERMINAL','ACTIVE');
      insert into sales.sales_order(id,order_no,rep_id,product_id,region_id,customer_name,customer_id,quantity,unit_price,amount,cost,profit,status,order_date,created_at,updated_at,data_source)
        select 991010,'DX-SO',920009,1,region_id,'原单名称',991010,5,10,50,30,20,'COMPLETED',current_date,now(),now(),'TOB' from sys_user where id=920009;
      insert into fin_invoice(id,invoice_no,customer_id,drug_id,amount,issue_date,due_date,status,sales_order_id,invoice_type,cost_amount,paid_amount)
        values(991010,'DX-INV',991010,1,50,current_date,current_date+5,'PARTIAL',991010,'AR',30,0);
      insert into sc.outbound_delivery(id,delivery_no,sales_order_id,invoice_id,status) values(991010,'DX-OUT',991010,991010,'DELIVERED');
      update fin_invoice set outbound_delivery_id=991010,rep_id=920009 where id=991010;
      insert into perf.sales_target_plan(period_month,rep_id,region_id,target_revenue)
        select date_trunc('month',current_date),id,region_id,100 from sys_user where id=920009;
      insert into sc.return_order(id,return_no,original_delivery_id,terminal,product_id,quantity,status,refund_amount)
        values(991010,'DX-RET',991010,'原单名称',1,2,'DESTROYED',20);
      update sc.return_order set batch_no='DX-A' where id=991010;`);

    sql(`insert into sc_inventory(id,warehouse_id,drug_id,batch_no,quantity,unit_cost,expiry_date,quality_status,locked_qty)
      values(991010,1,1,'DX-A',15,6,current_date+90,'AVAILABLE',2);
      insert into sc.production_order(order_no,product_id,planned_qty,reported_qty) values ('DX-PRO',1,20,20);
      insert into sc.production_report(id,order_no,product_id,batch_no,report_qty,report_date) values (991010,'DX-PRO',1,'DX-A',20,current_date);
      insert into sc.production_report_material(report_id,material_batch_no,quantity) values (991010,'DX-RAW',20);
      insert into sc.quality_inspection(inspection_no,batch_no,product_id,result) values ('DX-Q', 'DX-A',1,'PASS');
      insert into sc.outbound_delivery_batch(delivery_id,inventory_id,batch_no,quantity,unit_cost) values(991010,991010,'DX-A',5,6);
      insert into sc.recall_task(recall_no,product_id,batch_no,reason) values('DX-RECALL',1,'DX-A','合成追查');
      insert into fin_invoice(invoice_no,customer_id,drug_id,amount,issue_date,due_date,status,invoice_type)
        select 'DX-AI'||i,991010,1,100,current_date,current_date+5,'ISSUED','AR' from generate_series(1,5) i;
      insert into fin_invoice(invoice_no,customer_id,drug_id,amount,issue_date,due_date,status,invoice_type)
        values ('DX-OLD',991010,1,100,'2001-03-05','2001-03-30','ISSUED','AR');`);
    const credit=await ok('finance','/finance/returns/991010/reversal',{reason:'QA return',refundAmount:20});
    assert.equal(credit.clawbackInserted,1);
    assert.equal(sql("select status from perf.bonus_clawback_ledger where source_type='RETURN_ORDER' and source_id=991010"),'REVIEW');
    console.log('PASS live return reversal',credit.creditNoteNo,'held for review');
    const ar={kind:'AR',key:'DX-INV',proposed:30,reference:'DX-RECEIPT'};
    await deny(403,'rep',root+'/preview',{month,...ar});
    const match=await ok('finance',root+'/matches?customer=991010&amount=30');
    assert.equal(match[0].invoice_no,'DX-INV');assert.equal(match[0].difference,0);
    assert.equal((await preview('finance',ar)).advice.prediction,'');
    const task=await pending('finance',ar);
    assert.equal(task.view.source.balance,30);
    await deny(409,'finance',root+'/'+task.id,{action:'CLOSE',note:'self',diagnosis:'MATCH'});
    await step('admin',task.id,'SEND_BACK'); await step('finance',task.id,'SUBMIT'); await step('admin',task.id,'CLOSE');
    await deny(409,'admin',root+'/'+task.id,{action:'CLOSE',note:'twice',diagnosis:'MATCH'});
    assert.equal((await preview('finance',ar)).source.balance,0);
    assert.equal(sql("select count(*) from fin_payment where payment_no='DX-RECEIPT'"),'1');
    console.log('PASS AR 50 - credit 20 - receipt 30 = 0; 6 events, self review and replay blocked');
    for(let i=1;i<=3;i++) await close('finance',{kind:'AR',key:'DX-AI'+i,proposed:50});
    const ai=await preview('finance',{kind:'AR',key:'DX-AI4',proposed:50});
    assert.equal(ai.advice.prediction,'AMOUNT'); assert.equal(ai.advice.neighbors.length,3);
    console.log('PASS KNN',ai.advice.neighbors,ai.advice.draft);
    const trace=await close('supply',{kind:'TRACE',key:'991010'});
    const b=trace.view.source;
    assert.deepEqual([b.production[0].material_batch_no,b.quality[0].inspection_no,b.shipments[0].delivery_no,b.recalls[0].recall_no],['DX-RAW','DX-Q','DX-OUT','DX-RECALL']);
    await close('supply',{kind:'COUNT',key:'991010',proposed:14});
    await close('supply',{kind:'LOSS',key:'991010',proposed:2});
    const bad=await pending('supply',{kind:'LOSS',key:'991010',proposed:11});
    await deny(409,'admin',root+'/'+bad.id,{action:'CLOSE',note:'test',diagnosis:'QUALITY'});
    assert.equal(sql('select quantity from sc_inventory where id=991010'),'12');
    await step('supply',bad.id,'CANCEL');
    console.log('PASS raw -> production -> QC -> shipment -> recall; count 15 -> 14 loss 2 -> 12, floor protected');
    await close('finance',{kind:'RETURN',key:'DX-RET',proposed:3});
    assert.equal(sql("select status||':'||clawback_amount from perf.bonus_clawback_ledger where source_type='RETURN_ORDER' and source_id=991010"),'PENDING:3.00');
    const perf=(await ok('rep','/sales-perf/overview?month='+month)).rows.find(r=>r.repId===920009);
    assert.deepEqual([perf.salesAmount,perf.creditTotal,perf.netSalesComparison],[50,20,30]);
    assert.equal(perf.creditDetails[0].return_no,'DX-RET');
    assert.ok(!(await ok('outside','/sales-perf/overview?month='+month)).rows.some(r=>r.repId===920009));
    console.log('PASS refund 20 reviewed clawback 3; sales 50 -> comparison 30, outside region excluded');
    await deny(403,'rep','/reports/current/summary');
    await deny(403,'region','/reports/current/summary');
    const check={kind:'CHECK',key:'DX-AI4'};
    sql("update fin_invoice set paid_amount=1 where invoice_no='DX-AI4'");
    const issue=await pending('finance',check);
    assert.match(issue.view.advice.draft,/应收流水/);
    await deny(409,'admin',root+'/'+issue.id,{action:'CLOSE',note:'early',diagnosis:'SOURCE'});
    sql("insert into fin_payment(payment_no,invoice_id,amount,payment_date) select 'DX-LATE',id,1,current_date from fin_invoice where invoice_no='DX-AI4'");
    await step('admin',issue.id,'CLOSE');
    console.log('PASS discrepancy held until synthetic missing receipt supplied');
    const hand={kind:'HANDOVER',key:'QA-920005',recipientNo:'QA-920001',items:'QA 客户资料交接'};
    const h=await pending('hr',hand);
    const sign=root+'/handover/'+h.id;
    await deny(409,'admin',root+'/'+h.id,{action:'CLOSE',note:'early',diagnosis:'AUTH'});
    await deny(409,'peer',sign,{note:'wrong recipient'});
    assert.equal((await ok('staff',root+'/handover'))[0].handover_items,hand.items);
    assert.equal((await ok('peer',root+'/handover')).length,0);
    await ok('staff',sign,{note:'received'});
    await deny(409,'staff',sign,{note:'again'});
    await step('admin',h.id,'CLOSE');
    const blocked=await pending('hr',{...hand,key:'QA-920002'});
    await ok('staff',root+'/handover/'+blocked.id,{note:'received'});
    await deny(409,'admin',root+'/'+blocked.id,{action:'CLOSE',note:'test',diagnosis:'AUTH'});
    await deny(403,'finance',root+'?area=HR');
    console.log('PASS HR clearance vs direct reports pending, history scoped');
    const old={kind:'CLOSE',month:'2001-03'};
    sql(`update fin_invoice set paid_amount=100,status='PAID' where invoice_no='DX-OLD';
      insert into fin_payment(payment_no,invoice_id,amount,payment_date) select 'OLD-P',id,100,'2001-03-15' from fin_invoice where invoice_no='DX-OLD';
      insert into fin.payroll_batch(batch_no,period_month,total_amount,status) values ('QA-OLD-B','2001-03-01',30,'PAID');
      insert into fin.payroll_batch_line(batch_id,amount,payee,source_type) select id,30,'QA','QA' from fin.payroll_batch where batch_no='QA-OLD-B';
      insert into fin.ap_payable(payable_no,amount,paid_amount,status,created_at) values('QA-OLD-AP',20,20,'PAID','2001-03-01');
      insert into fin.ap_payment(payment_no,payable_id,amount,payment_date) select 'QA-OLD-O',id,20,'2001-03-20' from fin.ap_payable where payable_no='QA-OLD-AP';`);
    const period=await close('finance',old);
    assert.equal(period.view.source.documents.length,5);
    assert.throws(()=>sql("delete from fin.payroll_batch_line where batch_id=(select id from fin.payroll_batch where batch_no='QA-OLD-B')"),/23514|财务期间|check_batch_period/);
    assert.throws(()=>sql("insert into fin_payment(payment_no,invoice_id,amount,payment_date) values('BAD-P',991010,1,'2001-03-25')"),/23514|财务期间|check_period/);
    console.log('PASS locked invoice + receipt 100, AP + payment 20, payroll 30; insert and deletion blocked');
    assert.throws(()=>sql("update fin_invoice set issue_date=current_date where invoice_no='DX-OLD'"),/23514|财务期间|check_period/);
    await close('finance',{...old,kind:'CORRECT'});
    assert.equal(sql("select issue_date from fin_invoice where invoice_no='DX-OLD'"),'2001-03-05');
    console.log('PASS closed period prevents move; correction reviewed, original unchanged');
    const docs=(await ok('boss',root+'/documents?period='+month)).documents;
    await deny(403,'staff',root+'/documents?period='+month);
    assert.equal(docs.find(x=>x.document==='DX-INV').related,'DX-SO');
    console.log('PASS drill',docs.filter(d=>d.document?.startsWith('DX-')));
    sql("update sys_user set role='MEMBER' where id=920007");
    await deny(403,'finance',root+'?area=FINANCE');
    sql("update sys_user set role='FINANCE' where id=920007");
    console.log('PASS stale session denied');
    const page=await open('finance','/finance');
    await page.getByText('查原单',{exact:true}).click();
    await page.locator('.ant-drawer').getByText(/^收款 ·/).first().waitFor();
    await page.locator('.ant-drawer-close').first().click();
    await page.locator('.ant-drawer').first().waitFor({state:'detached'});
    await page.getByText('财务复核',{exact:true}).first().click();
    const drawer=page.locator('.ant-drawer:visible');
    await drawer.getByText('查原单与派单').click();
    await drawer.getByPlaceholder('发票号').fill('DX-AI5');
    await drawer.getByPlaceholder('本次到账金额').fill('50');
    await drawer.getByText('查证与分析').click();
    await drawer.getByText(/本地 AI 建议/).first().waitFor();
    await drawer.getByText('采用核查草稿').click();
    assert.match(await drawer.locator('textarea').inputValue(),/复算数量/);
    await drawer.getByText('办理与历史').click();
    await drawer.getByText('查看',{exact:true}).first().click();
    await drawer.getByText(/处理记录/).first().waitFor();
    const salesPage=await open('rep','/sales-performance');
    const summary=salesPage.locator('summary').filter({hasText:'/'});
    await summary.first().click();
    await salesPage.getByText(/DX-INV.*DX-RET/).first().waitFor();
    console.log('PASS Edge sales invoice -> credit -> return');
    assert.deepEqual(errors,[]);
    console.log('PASS Edge finance history');
  } finally {await browser.close()}
}
