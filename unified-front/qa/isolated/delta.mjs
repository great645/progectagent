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
  async function test(label,fn) {
    try {await fn();console.log('PASS',label);}
    catch(e){errors.push(label);console.log('FAIL',label,e.message.slice(0,350),e.stack.split('\n').filter(s=>s.includes('delta.mjs')).slice(0,2));}
  }
  try {
    const submit=title=>ok('staff','/oa/requests',{title,requestType:'OTHER',content:'合成异动路由',submissionKey:randomUUID()});
    let first;
    await test('M2 same-page tray refresh and interrupted inbox recovery',async()=>{
      const p=await open('lead','/approval-center');
      await p.getByText(/匹配 .*条/).first().waitFor();
      first=await submit('主管变更前');
      await p.getByRole('button',{name:'我的工作'}).click();
      await p.locator('.ant-drawer a').filter({hasText:first.requestNo}).first().click();
      await p.locator('tr').filter({hasText:first.requestNo}).first().waitFor();
      let offline=true;
      await p.route('**/api/v1/approvals/center*',r=>offline?r.abort():r.continue());
      await p.reload();
      await p.getByText('待办数量暂不可用').waitFor();
      offline=false;
      await p.getByText('重试加载待办').click();
      await p.locator('tr').filter({hasText:first.requestNo}).first().waitFor();
    });
    await test('M3 employee manager change routes only new requests',async()=>{
      first ||= await submit('主管变更前');
      await ok('lead','/oa/requests/'+first.id+'/approve',{decision:'REJECTED',comment:'调整前处理'});
      const snapshot=()=>sql('select row_to_json(s) from oa.request_step s where request_id='+first.id+' order by step_no');
      const before=snapshot();
      const moved=await ok('hr','/org/employees/930001',{managerId:930003,reason:'合成汇报关系调整'},'PUT');
      assert.equal(moved.manager_no,'QA-920003');
      const next=await submit('主管变更后');
      const path='/oa/requests/'+next.id+'/approve';
      assert.equal(sql('select approver_id from oa.request_step where request_id='+next.id+' and step_no=1'),'930003');
      assert.equal((await api('lead',path,{decision:'APPROVED',comment:'旧主管'})).code,403);
      await ok('head',path,{decision:'REJECTED',comment:'新主管核对'});
      assert.equal(snapshot(),before);
      console.log('M3',first.requestNo,'930002 ->',next.requestNo,'930003');
    });
    const month=sql("select to_char(current_date,'YYYY-MM')");
    const ledger=()=>sql("select row_to_json(i),row_to_json(r),row_to_json(c) from fin_invoice i join fin.credit_note c on c.invoice_id=i.id join sc.return_order r on r.id=c.return_order_id where i.invoice_no='DX-INV'");
    let original;
    await test('M4 linked credit and discrepancy',async()=>{
      sql(`insert into md_customer(id,code,name,type,status) values(991010,'DX-C','客户现名','TERMINAL','ACTIVE');
      insert into sales.sales_order(id,order_no,rep_id,product_id,region_id,customer_name,customer_id,quantity,unit_price,amount,cost,profit,status,order_date,created_at,updated_at,data_source)
        select 991010,'DX-SO',920009,1,region_id,'原单名称',991010,5,10,50,30,20,'COMPLETED',current_date,now(),now(),'TOB' from sys_user where id=920009;
      insert into fin_invoice(id,invoice_no,customer_id,drug_id,amount,issue_date,due_date,status,sales_order_id,invoice_type,cost_amount,paid_amount)
        values(991010,'DX-INV',991010,1,50,current_date,current_date+5,'PARTIAL',991010,'AR',29,7);
      insert into fin_payment(payment_no,invoice_id,amount,payment_date) values('DX-PMT',991010,6,current_date);
      insert into sc.outbound_delivery(id,delivery_no,sales_order_id,invoice_id) values(991010,'DX-OUT',991010,991010);
      update fin_invoice set outbound_delivery_id=991010 where id=991010;
      insert into sc.return_order(id,return_no,original_delivery_id,terminal,product_id,quantity,status,refund_amount)
        values(991010,'DX-RET',991010,'原单名称',1,2,'CLOSED',20);
      insert into fin.credit_note(credit_note_no,return_order_id,invoice_id,delivery_id,customer_id,amount,credit_date)
        values('DX-CN',991010,991010,991010,991010,19,current_date);`);
      original=ledger();
      const order=await ok('rep','/sales/orders/991010');
      assert.equal(order.returns[0].credit_check,'MISMATCH');
      assert.equal(order.returns[0].credit_note_no,'DX-CN');
      assert.equal((await api('outside','/sales/orders/991010')).code,403);
      const p=await open('rep','/sales/tob?tab=orders');
      await p.locator('tr').filter({hasText:'DX-SO'}).getByText('回款核对').click();
      await p.getByText('金额不符，请财务核对贷项').waitFor();
    });
    await test('M5 ambiguous batch blocked, product-specific recall drill',async()=>{
      sql(`insert into sc_inventory(id,warehouse_id,drug_id,batch_no,quantity,unit_cost,expiry_date,quality_status)
          values(991010,1,1,'DX-SAME',15,1,current_date+90,'AVAILABLE'),(991011,1,2,'DX-SAME',99,2,current_date+90,'AVAILABLE');
        insert into sc.outbound_delivery_batch(delivery_id,inventory_id,batch_no,quantity,unit_cost)
          values(991010,991010,'DX-SAME',5,6);
        insert into sc.recall_task(id,recall_no,product_id,batch_no,reason) values(991010,'DX-RECALL',1,'DX-SAME','合成批次复查');`);
      const detail=await ok('supply','/sc/recalls/991010');
      assert.equal(detail.batches.length,1);assert.equal(detail.batches[0].quantity,15);
      assert.equal(detail.affectedCustomerCount,1);
      assert.equal(detail.customers[0].customer_name,'原单名称');
      const deny=await api('supply','/sc/recalls',{batchNo:'DX-SAME',reason:'合成冲突'});
      assert.equal(deny.code,409);assert.match(deny.message,/不唯一/);
      assert.equal(sql("select count(*) from sc_inventory where batch_no='DX-SAME' and quality_status='AVAILABLE'"),'2');
      const p=await open('supply','/supply-chain/planning');
      await p.getByText('DX-RECALL',{exact:true}).first().click();
      await p.reload();
      await p.locator('.ant-drawer').getByText('DX-OUT').waitFor();
    });
    await test('M6 five monthly exceptions without corrections',async()=>{
      sql(`insert into fin_invoice(invoice_no,customer_id,drug_id,amount,issue_date,due_date,status,sales_order_id,invoice_type)
        values('DX-GAP',991010,1,23,current_date,current_date+10,'ISSUED',991010,'AR');
        insert into fin.ap_payable(id,payable_no,amount,paid_amount,status) values(991010,'DX-AP',120,45,'PARTIAL');
        insert into fin.ap_payment(payment_no,payable_id,amount,reference) values('DX-PAY',991010,40,'DX-REF')`);
      const url='/finance/overview?month='+month;
      const list=(await ok('finance',url)).monthReview.filter(x=>x.document_no.startsWith('DX-'));
      console.log('M6',list);
      assert.deepEqual(list.map(r=>[r.kind,r.amount,r.compared]),[['COST',29,30],['CREDIT',19,20],['LINK',23,null],['PAYABLE',45,40],['RECEIPT',7,6]]);
      assert.equal(ledger(),original);
      const p=await open('finance','/finance?tab=arap');
      await p.getByText('DX-AP',{exact:true}).first().waitFor();
    });
    await (await import('./delta-later.mjs')).verify({api,ok,sql,test,open,month,ledger,original});
  }finally{await browser.close();}
  assert.deepEqual(errors,[]);
}
