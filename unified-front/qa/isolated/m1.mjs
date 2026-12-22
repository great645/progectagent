import {randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';
export async function verify({api,sql,origin,password}) {
  assert.equal(sql('select current_database()'),'qa_leave');
  const today=sql('select current_date');
  sql(`insert into sys_user(id,username,display_name,role,region_id,password_hash,created_at,updated_at,pending_promotion)
    select 920014,'qa_next','合成接任','SALES_REP',region_id,password_hash,now(),now(),false from sys_user where id=920009;
    insert into md_customer(id,code,name,type,status) values(991001,'QA-HAND','合成交接客户','TERMINAL','ACTIVE');
  `);
  const path='/sales/customers/991001/handoff';
  assert.equal((await api('sales',path)).code,409);
  sql(`insert into sales.customer_assignment(customer_id,rep_id,region_id,effective_from)
    select 991001,id,region_id,current_date-3 from sys_user where id=920009`);
  const owner=(await api('region',path)).data.owner;
  const body={assignmentId:owner.id,ownerId:920014,effectiveFrom:today,reason:'合成区域交接'};
  for(const role of ['outside','rep','staff']) assert.equal((await api(role,path,body)).code,403);
  assert.equal((await api('region',path,{...body,effectiveFrom:'2000-01-01'})).code,409);
  assert.ok((await api('region',path,body)).ok);
  assert.equal((await api('region',path,body)).code,409);
  assert.equal(sql(`select string_agg(rep_id::text,',' order by offset_day) from generate_series(-1,1) offset_day
    join sales.customer_assignment on current_date+offset_day between effective_from and coalesce(effective_to,'infinity')
    where customer_id=991001`),'920009,920014,920014');
  assert.equal(sql("select count(*) from audit.operation_log where operation='TOB_CUSTOMER_HANDOFF' and detail->>'code'='QA-HAND'"),'1');
  assert.equal((await api('rep','/sales/customers?keyword=QA-HAND')).data.items.length,0);
  console.log('PASS M1 handoff -1/0/+1 = 920009/920014/920014, replay blocked, audit=1');
  const hr='/org/employees/';
  const put=(role,path,body)=>api(role,path,body,'PUT');
  assert.equal((await api('staff',hr+'930002/impact')).code,403);
  assert.equal((await api('hr',hr+'930002/impact')).data.reports,1);
  assert.equal((await put('hr',hr+'930002',{status:'RESIGNED',leaveDate:today,reason:'离职'})).code,409);
  assert.equal((await put('hr',hr+'930005',{status:'RESIGNED',leaveDate:today,reason:'离职'})).code,409);
  sql(`insert into md_department(id,code,name,type) values(910002,'QAOTHER','合成调入部门','IT');
    insert into org.employee(id,employee_no,name,department_id,status)
    values(931001,'QA-MOVE-A','合成同名',910001,'ACTIVE'),(931002,'QA-MOVE-B','合成同名',910001,'ACTIVE')`);
  const change={departmentId:910002,reason:'合成调动'};
  assert.equal((await put('hr',hr+'930005',change)).code,409);
  assert.ok((await put('hr',hr+'931001',change)).ok);
  assert.ok((await put('hr',hr+'931001',change)).ok);
  assert.equal(sql("select string_agg(department_id::text,',' order by id) from org.employee where id in (931001,931002)"),'910002,910001');
  assert.equal(sql("select count(*) from audit.operation_log where detail->>'employeeNo'='QA-MOVE-A'"),'1');
  assert.ok((await api('staff','/oa/requests',{requestType:'OTHER',title:'合成待办',content:'仅用于异动拦截',submissionKey:randomUUID()})).ok);
  assert.ok((await api('hr',hr+'930002/impact')).data.approvals>0);
  assert.equal((await put('hr',hr+'930002',{managerId:930003,reason:'审批未结'})).code,409);
  console.log('PASS M1 HR same name, transfer, duplicate, pending OA, linked account, reports and role denial');
  const productId=Number(sql(`select p.id from sales.product p join sc_inventory i on i.drug_id=p.id
    where p.status='ACTIVE' and p.unit_price>0 and i.quantity-coalesce(i.locked_qty,0)>=2
    and i.expiry_date>current_date and i.quality_status='AVAILABLE' and i.status='AVAILABLE' order by p.id limit 1`));
  sql("update md_customer set credit_limit=100000 where id=991001");
  const order=async()=> {
    const r=await api('sales','/sales/orders',{customerId:991001,repId:920014,productId,quantity:1,idempotencyKey:randomUUID()});
    assert.ok(r.ok); return r.data.id;
  };
  const old=await order();
  sql(`insert into fin_invoice(invoice_no,customer_id,drug_id,amount,issue_date,due_date,status,sales_order_id,invoice_type)
    select 'QA-HIST',customer_id,product_id,amount,current_date,current_date+30,'ISSUED',id,'AR' from sales.sales_order where id=${old}`);
  sql(`insert into sc.outbound_delivery(delivery_no,sales_order_id,invoice_id)
      select 'QA-OUT',sales_order_id,id from fin_invoice where invoice_no='QA-HIST';
    insert into sc.outbound_delivery_batch(delivery_id,inventory_id,batch_no,quantity,unit_cost)
      select d.id,i.id,i.batch_no,1,10 from sc.outbound_delivery d cross join sc_inventory i
      where d.delivery_no='QA-OUT' and i.drug_id=${productId} and i.batch_no is not null limit 1;
    insert into sc.return_order(return_no,original_delivery_id,outbound_batch_id,terminal,product_id,batch_no,quantity,status)
      select 'QA-BACK',d.id,b.id,o.customer_name,o.product_id,b.batch_no,1,'CLOSED'
      from sc.outbound_delivery d join sc.outbound_delivery_batch b on b.delivery_id=d.id
      join sales.sales_order o on o.id=d.sales_order_id where d.delivery_no='QA-OUT'`);
  const snapshot=()=>sql(`select row_to_json(o),row_to_json(i),row_to_json(d),row_to_json(b),row_to_json(r),row_to_json(inv)
    from sales.sales_order o join fin_invoice i on i.sales_order_id=o.id
    join sc.outbound_delivery d on d.invoice_id=i.id join sc.outbound_delivery_batch b on b.delivery_id=d.id
    join sc.return_order r on r.outbound_batch_id=b.id join sc_inventory inv on inv.id=b.inventory_id
    where o.id=${old} and r.return_no='QA-BACK'`);
  const original=snapshot();
  assert.ok(original.includes('QA-HIST'));
  assert.ok((await put('sales','/sales/customers/991001',{name:'合成新名称',phone:'private-qa-phone',reason:'合成更名'})).ok);
  const fresh=await order();
  assert.equal(snapshot(),original);
  const orders=(await api('sales','/sales/orders?customerId=991001')).data.items;
  assert.equal(orders.find(o=>o.id===old).customer_name,'合成交接客户');
  assert.equal(orders.find(o=>o.id===fresh).customer_name,'合成新名称');
  const finance=(await api('finance','/finance/overview?month='+today.slice(0,7))).data;
  assert.equal(finance.invoices.find(i=>i.invoice_no==='QA-HIST').customer_name,'合成交接客户');
  console.log('PASS M1 history old/new order names, invoice snapshot and order/invoice/delivery/return/batch/inventory rows unchanged',old,fresh);
  assert.equal((await api('staff','/audit/logs?businessKey=QA-HAND')).code,403);
  const logs=(await api('admin','/audit/logs?businessKey=QA-HAND')).data;
  const log=logs.find(r=>r.operation==='TOB_CUSTOMER_UPDATE');
  assert.equal(JSON.parse(log.detail).before.name,'合成交接客户');
  assert.equal(JSON.parse(log.detail).after.name,'合成新名称');
  assert.equal(log.username,'qa_sales');
  assert.ok(!JSON.stringify(logs).includes('private-qa-phone'));
  assert.equal((await api('hr','/audit/logs?businessKey=QA-MOVE-A')).data.length,1);
  console.log('PASS M1 audit search, before/after, operator, masked phone, role denial');
  const detail=(await api('sales','/sales/orders/'+old)).data;
  assert.equal(detail.customer_name,'合成交接客户');
  assert.equal(detail.returns[0].return_no,'QA-BACK');
  assert.equal(detail.invoices[0].invoice_no,'QA-HIST');
  const amount=detail.invoices[0].amount;
  assert.equal(Number(finance.invoices.find(i=>i.invoice_no==='QA-HIST').amount),Number(amount));
  console.log('PASS sales/finance agree on invoice QA-HIST, amount',amount,'return',detail.returns[0].return_no);
  await pages(origin,password);
  sql("update sales.sales_order set customer_name='' where id="+fresh);
  assert.equal((await api('sales','/sales/orders?customerId=991001')).data.items.find(o=>o.id===fresh).customer_name,'原单名称缺失');
  const later={...body,ownerId:920009,assignmentId:(await api('sales',path)).data.owner.id,effectiveFrom:sql('select current_date+1')};
  assert.ok((await api('sales',path,later)).ok);
  assert.equal((await api('sales',path,later)).code,409);
  assert.equal(sql("select rep_id from sales.customer_assignment where customer_id=991001 and current_date between effective_from and effective_to"),'920014');
  console.log('PASS M1 missing evidence, scheduled transfer and conflict');
  if(process.argv.includes('--next') || process.argv.includes('--m10')) await (await import('./next.mjs')).verify({api,sql,origin,password});

}

async function pages(origin,password) {
  const {chromium}=await import('../../node_modules/.ui-check/node_modules/playwright-core/index.mjs');
  const browser=await chromium.launch({channel:'msedge',headless:true});
  try {
    for(const [role,path] of [['sales','/sales/tob?tab=customers&customer=QA-HAND'],['hr','/org'],['admin','/audit']]){
      const page=await browser.newPage({viewport:{width:1500,height:980}});
      page.setDefaultTimeout(15000);
      await page.route('**/*',r=>new URL(r.request().url()).origin===origin?r.continue():r.abort());
      await page.goto(origin+'/login');
      await page.locator('#username').fill('qa_'+role);
      await page.locator('#password').fill(password);
      await page.locator('button[type=submit]').click();
      await page.waitForURL(u=>u.pathname!=='/login');
      await page.goto(origin+path);
      if(role==='sales'){
        await page.getByText('合成新名称',{exact:true}).first().waitFor();
        await page.getByRole('button',{name:'客户交接'}).first().click();
        await page.getByText(/原代表.*合成接任/).waitFor();
      } else if(role==='hr'){
        await page.getByPlaceholder('姓名 / 工号 / 部门 / 岗位 / 上级').fill('QA-920002');
        await page.getByText('qa_lead',{exact:true}).first().click();
        await page.getByText('维护组织关系',{exact:true}).click();
        await page.getByText(/原审批人办结 OA 1 件/).waitFor();
      } else {
        const search=page.getByPlaceholder('全库查工号或业务编号');
        await search.fill('QA-HAND');
        await search.press('Enter');
        await page.getByText(/合成更名/).first().waitFor();
        await page.reload();
        await page.getByText(/合成更名/).first().waitFor();
      }
      console.log('PASS Edge',role,path);
      await page.close();
    }
  } finally {await browser.close();}
}
