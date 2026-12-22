import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';

const roles={staff:'MEMBER',lead:'DEPT_MANAGER',head:'DEPT_MANAGER',hr:'HR',peer:'MEMBER',supply:'SUPPLY_CHAIN',finance:'FINANCE',sales:'SALES_DIRECTOR',rep:'SALES_REP',region:'SALES_MANAGER',boss:'MANAGEMENT',admin:'ADMIN'};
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
    SELECT id+10000,'QA-'||id,id,username,910001,'ACTIVE','P6' FROM sys_user WHERE id BETWEEN 920001 AND 920012;
  UPDATE org.employee SET manager_id=930002 WHERE id=930001;
  UPDATE md_department SET leader_employee_id=930003 WHERE id=910001;
  -- The isolated demo HR seat points at a newly-created test employee. No rule or role is changed.
  UPDATE org.approval_route_step SET approver_employee_id=930004
    WHERE approver_type='HR' AND route_id=(SELECT id FROM org.approval_route WHERE request_type='LEAVE' AND status='ACTIVE' ORDER BY priority,id LIMIT 1);
  INSERT INTO kb_knowledge_base(id,name,created_by,department_id,is_public,is_deleted,created_at,updated_at)
    VALUES(940001,'QA公开制度',920004,'QAISO',true,false,now(),now()),
      (940010,'QA空库',920004,'QAISO',true,false,now(),now()),
      (940011,'QA私有',920004,'QAISO',false,false,now(),now());
  INSERT INTO kb_eval_dataset(id,kb_id,question,expected_answer,expected_chunk_ids,created_by,created_at)
    VALUES(940001,940001,'验收问题','验收答案',ARRAY[1,2]::bigint[],920004,now()),
          (940002,940001,'验收无引用',NULL,NULL,920004,now()),
          (940003,940001,'验收空数组','',ARRAY[]::bigint[],920004,now());
  COMMIT;`);
}

export async function run({origin,sql,logs}){
  assert.equal(origin,'http://127.0.0.1:31949');
  seed(sql);
  const tokens={};
  async function api(role,path,body){
    if(body)assert.equal(path,'/auth/login');
    assert.ok(path.startsWith('/')&&!path.startsWith('//'));
    const r=await fetch(origin+'/api/v1'+path,{method:body?'POST':'GET',redirect:'error',headers:{'Content-Type':'application/json',...(role?{Authorization:'Bearer '+tokens[role]}:{})},body:body?JSON.stringify(body):undefined});
    const json=await r.json().catch(()=>({code:null}));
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
  console.log('AUTH 12 synthetic logins, 10 distinct roles verified');

  const captured=logs().length;
  for(const role of ['staff','admin']){
    for(const path of ['/eval/datasets','/eval/940001/dataset']){
      const r=await api(role,path);
      assert.equal(r.status,200);
      if(path.endsWith('/datasets')){
        assert.equal(r.data.find(x=>x.kbId===940001)?.questionCount,3);
        assert.equal(r.data.find(x=>x.kbId===940010)?.questionCount,0);
        assert.equal(r.data.some(x=>x.kbId===940011),role==='admin');
        assert.ok(r.data.every(x=>!('question' in x || 'expectedAnswer' in x)));
      } else assert.equal(r.data.length,3);
      console.log('EVAL',role,path,r.status,r.code,Array.isArray(r.data)?r.data.length:'-');
    }
  }
  assert.equal((await api('staff','/eval/940010/dataset')).data.length,0);
  assert.equal((await api('staff','/eval/940011/dataset')).status,403);
  assert.equal((await api('staff','/eval/qa-no-resource')).status,404);
  console.log('EVAL private excluded, empty dataset and missing route OK');
  console.log('LIST server diagnostics',logs().slice(captured).split('\n').filter(l=>l.includes('Exception:')||l.includes('No static resource')).slice(0,4).map(l=>l.slice(0,160)));
  for(const file of ['terminal-warning.html','terminal-ranking.html']){
    const get=async k=>{
      const r=await fetch(origin+'/api/v1/reports/'+file,{headers:{Authorization:'Bearer '+tokens[k]},redirect:'error'});
      assert.equal(r.status,200);
      const html=await r.text(); assert.ok(html.includes('<body'));
      return html;
    };
    const rep=await get('rep'), other=await get('sales');
    console.log('SNAPSHOT',file,'representative and director HTML equal',rep===other);
  }
  await browse({origin,password,roles,sql,api});
}

import { chromium } from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function browse({origin,password,roles,sql,api}) {
  assert.equal(origin,'http://127.0.0.1:31949');
  const browser=await chromium.launch({channel:'msedge',headless:true});
  const issues=[],sessions={},errors=[];
  let active;
  async function open(key,path) {
    if(!sessions[key]){
      const p=await browser.newPage({viewport:{width:1500,height:980}});
      p.setDefaultTimeout(8000);
      p.setDefaultNavigationTimeout(25000);
      await p.route('**/*',route=>{
        const req=route.request(),u=new URL(req.url());
        if(u.origin===origin && (req.method()==='GET'||(req.method()==='POST'&&/^\/api\/v1\/(terminal-warning\/two-invoice\/\d+\/review|sc\/purchase-orders(\/\d+\/approve)?|sc\/inbound-receipts(\/\d+\/release)?|auth\/login)$/.test(u.pathname))))return route.continue();
        console.log('BLOCK',req.method(),u.pathname.slice(0,70));
        return route.abort();
      });
      p.on('response',r=>{if(r.url().includes('/api/v1/')){const u=new URL(r.url()); if(!u.pathname.includes('auth')) console.log('REQ',key,r.status(),u.pathname);}});
      p.on('pageerror',e=>errors.push(key+' '+e.message.slice(0,120)));
      p.on('response',r=>{if(r.status()>=400) console.log('HTTP',key,r.status(),new URL(r.url()).pathname)});
      active=p;
      await p.goto(origin+'/login');
      await p.locator('#username').fill('qa_'+key);
      await p.locator('#password').fill(password);
      await p.locator('button[type=submit]').click();
      await p.waitForFunction(want=>JSON.parse(localStorage.user||'null')?.role===want,roles[key]);
      await p.waitForURL(u=>u.pathname!=='/login');
      sessions[key]=p;
      console.log('LOGIN',key,roles[key],new URL(p.url()).pathname);
    }
    active=sessions[key];
    if(path)await active.goto(origin+path);
    return active;
  }
  async function test(label,fn){
    try{ await fn(); console.log('PASS',label); }
    catch(e){
      issues.push(label);
      console.log('FAIL',label,e.message.split('\n').slice(0,3).join(' ').slice(0,210),String(e.stack).split('\n').find(l=>l.includes('supplement.mjs')));
      if(active)console.log('UI',new URL(active.url()).pathname,await active.locator('.ant-message-notice').allTextContents());
    }
  }
  const row=(p,text)=>p.locator('tr.ant-table-row:visible').filter({hasText:text}).first();
  const link=async(p,path)=>{await p.locator('a[title][href="'+path+'"]').first().click();await p.waitForURL(u=>u.pathname===path);};
  const btn=(p,name)=>p.getByRole('button',{name}).first();
  const tab=(p,name)=>p.getByRole('tab',{name}).first().click();
  const visible=(p,s)=>p.locator('main').getByText(s,{exact:true}).first().waitFor();
  const dialog=p=>p.locator('.ant-modal:visible').last();
  const submitted=async(p,end,click)=>{
    const pending=p.waitForResponse(res=>res.request().method()==='POST'&&res.url().endsWith(end));
    await click();
    const res=await pending,json=await res.json();
    console.log('SUBMIT',end,res.status(),json.code,json.code===200?'':json.message);
    assert.equal(json.code,200);
    return json.data;
  };
  try{
    await test('INVOICE_DISPOSITION',async()=>{
      const list=(await api('supply','/terminal-warning/two-invoice')).data;
      const sample=list.find(v=>v.actionable&&v.verdict==='COMPLIANT'&&v.review_status==='UNREVIEWED');
      assert.ok(Number.isSafeInteger(sample.id));
      // Synthetic missing evidence: distinct product, no matching invoice chain. Let the real engine decide.
      sql("UPDATE public.terminal_warning_record SET product='QA无凭证' WHERE id="+sample.id);
      const warning=(await api('supply','/terminal-warning/two-invoice')).data.find(v=>v.id===sample.id);
      console.log('engine verdict',warning.verdict,warning.invoice_chain?.length);
      assert.equal(warning.verdict,'DATA_GAP');
      const r=await open('rep','/terminal-warning');
      await link(r,'/terminal-review');
      await r.locator('.review-queue-item').filter({hasText:'QA无凭证'}).first().click();
      console.log('REP review button visible',await btn(r,/待补证/).isVisible());
      assert.equal(await r.getByPlaceholder(/填写核查说明/).count(),0);
      await r.getByText(/仅可查看证据和处置进度/).waitFor();
      assert.equal(sql('SELECT review_status FROM public.terminal_warning_record WHERE id='+sample.id),'UNREVIEWED');
      const p=await open('supply','/supply-chain');
      await link(p,'/terminal-review');
      await p.locator('.review-queue-item').filter({hasText:'QA无凭证'}).first().click();
      await p.getByText('发票链证据',{exact:true}).waitFor();
      await p.getByPlaceholder(/填写核查说明/).fill('QA验收缺发票，请补证');
      await p.locator('.ant-select-selector:visible').filter({hasText:'处置岗位'}).first().click();
      await p.locator('.ant-select-item-option:visible').filter({hasText:'销售'}).first().click();
      await p.getByPlaceholder('接收人姓名').fill('qa_rep');
      const act=p.locator('button:visible').filter({hasText:'待补证'}).first();
      console.log('REVIEW visible accessible label', (await act.ariaSnapshot()).slice(0,90));
      await act.click();
      await submitted(p,'/two-invoice/'+sample.id+'/review',()=>p.locator('.ant-modal-confirm-btns button.ant-btn-primary').click());
      await p.reload();
      await p.locator('.ant-segmented-item').filter({hasText:'已复核'}).click();
      await p.locator('.review-queue-item').filter({hasText:'QA无凭证'}).first().click();
      await p.getByText(/复核人.*QA验收缺发票/).first().waitFor();
      await btn(p,/转派工单/).waitFor();
      console.log('TICKET status, role, source, reviewer assigned',sql("SELECT status,assignee_role,assignee_source,assignee_name=created_by FROM tw.disposal_ticket WHERE warning_id="+sample.id));
      const ticket=(await api('supply','/terminal-warning/two-invoice/tickets?warningId='+sample.id)).data;
      console.log('TICKET API',ticket.length,ticket[0]?.status,'transfer/close buttons',await p.locator('main button').filter({hasText:/转派|关闭工单/}).count());
      assert.equal(ticket[0].assignee_name,'qa_rep');
      assert.equal(ticket.length,1);assert.equal(ticket[0].status,'OPEN');
      console.log('HISTORY',sql('SELECT count(*) FROM tw.review_history WHERE warning_id='+sample.id));
      const h=await open('hr');await link(h,'/audit');
      await h.getByPlaceholder('搜索用户 / 操作 / 资源 / 内容').fill('TWO_INVOICE_REVIEW');
      await row(h,'qa_supply').waitFor();
      console.log('AUDIT review matched HR log');
    });
    await test('PROCUREMENT_TO_AP',async()=>{
      // Read-only comparison using a synthetic, already-linked partial receipt.
      // These three records do not execute procurement, payment, or inventory actions.
      assert.equal(sql('SELECT current_database()'),'qa_leave');
      console.log('BASE AP grouped (has PO, has receipt, count)',sql('SELECT purchase_order_id IS NOT NULL,grn_id IS NOT NULL,count(*) FROM fin.ap_payable GROUP BY 1,2 ORDER BY 1,2'));
      sql(`BEGIN;
        INSERT INTO public.sc_purchase_order (id,po_no,supplier_id,drug_id,quantity,unit_cost,order_date,expected_date,received_qty,status)
          SELECT 980001,'QA-PO-001',supplier_id,drug_id,10,20,current_date-2,current_date+7,6,'PARTIAL' FROM public.sc_purchase_order WHERE drug_id IS NOT NULL ORDER BY id LIMIT 1;
        INSERT INTO sc.purchase_order_line(id,po_id,line_no,line_type,drug_id,quantity,unit_cost,received_qty,status)
          SELECT 980002,id,1,'FINISHED',drug_id,10,20,6,'PARTIAL' FROM public.sc_purchase_order WHERE id=980001;
        INSERT INTO sc.inbound_receipt(id,receipt_no,supplier_id,purchase_order_id,warehouse_id,receipt_date,status,quality_status)
          SELECT 980003,'QA-GRN-001',supplier_id,id,(SELECT min(id) FROM public.md_warehouse),current_date,'RECEIVED','RELEASED' FROM public.sc_purchase_order WHERE id=980001;
        INSERT INTO sc.inbound_receipt_line(id,receipt_id,po_line_id,drug_id,batch_no,quantity,unit_cost,accepted_qty,quality_status)
          SELECT 980004,980003,id,drug_id,'QA-BATCH',6,20,6,'RELEASED' FROM sc.purchase_order_line WHERE id=980002;
        INSERT INTO fin.ap_payable(id,payable_no,supplier_id,purchase_order_id,grn_id,grn_line_id,po_line_id,grn_qty,amount,paid_amount,due_date,status,match_status)
          SELECT 980005,'QA-AP-001',supplier_id,id,980003,980004,980002,6,120,0,current_date+21,'OPEN','PENDING_INVOICE' FROM public.sc_purchase_order WHERE id=980001;
        COMMIT;`);
      const p=await open('supply','/supply-chain');
      await link(p,'/supply-chain/procurement');
      const data=(await api('supply','/sc/overview')).data;
      const list=(await api('finance','/finance/ap/payables')).data;
      const links=list.filter(a=>a.grn_id && a.purchase_order_id && data.inboundReceipts.some(r=>r.id===a.grn_id)&&data.purchaseOrders.some(o=>o.id===a.purchase_order_id));
      console.log('PO/receipt/AP',data.purchaseOrders.length,data.inboundReceipts.length,list.length,'same receipt + PO',links.length,'AP with receipt',list.filter(a=>a.grn_id).length);
      await tab(p,'原料与入库');
      await p.locator('.ant-tabs-tabpane-active tr.ant-table-row').first().waitFor();
      console.log('receipts actions',await p.locator('.ant-tabs-tabpane-active button:visible').allTextContents());
      const a=links.find(a=>data.purchaseOrders.findIndex(o=>o.id===a.purchase_order_id)<6 && list.indexOf(a)<10)||links[0];
      assert.equal(a?.id,980005);
      const po=(await api('supply','/sc/purchase-orders/'+a.purchase_order_id)).data;
      const grn=(await api('supply','/sc/inbound-receipts/'+a.grn_id)).data;
      const ap=(await api('finance','/finance/ap/payables/'+a.id)).data;
      console.log('LINK',po.order.po_no===a.po_no,po.receipts.some(r=>r.id===a.grn_id),grn.receipt.receipt_no===a.receipt_no,grn.receipt.quality_status,a.match_status,a.status,ap.payments?.length);
      assert.equal(grn.receipt.purchase_order_id,a.purchase_order_id);
      console.log('units ordered, received, billed quantity, AP, paid',po.order.quantity,grn.lines[0].accepted_qty,ap.grn_qty,ap.amount,ap.paid_amount);
      assert.equal(Number(po.order.quantity),10);assert.equal(Number(grn.lines[0].accepted_qty),6);
      assert.equal(Number(ap.grn_qty),6);assert.equal(Number(ap.amount),120);assert.equal(Number(ap.paid_amount),0);
      await row(p,a.receipt_no).waitFor();
      console.log('GRN visible, PO number shown on receipt', (await row(p,a.receipt_no).innerText()).includes(a.po_no));
      await tab(p,'采购与供应商');
      if(data.purchaseOrders.findIndex(o=>o.id===a.purchase_order_id)>=6)await p.locator('.ant-tabs-tabpane-active .ant-pagination-next button').click();
      await row(p,a.po_no).waitFor();
      await row(p,a.po_no).getByText(/查收货/).click();
      await p.waitForURL(u=>u.searchParams.get('po')===a.po_no);
      await p.reload();
      await row(p,a.receipt_no).waitFor();
      assert.ok((await row(p,a.receipt_no).innerText()).includes(a.po_no));
      const f=await open('finance'); await link(f,'/finance/ap-reconciliation');
      await f.locator('tr.ant-table-row').first().waitFor();
      const search=f.getByPlaceholder('采购单、入库单、应付单或供应商');
      await search.fill(a.receipt_no);
      await f.waitForURL(u=>u.searchParams.get('q')===a.receipt_no);
      await f.reload();
      assert.equal(await search.inputValue(),a.receipt_no);
      const apRow=row(f,a.payable_no);await apRow.waitFor();
      const txt=await apRow.innerText();
      assert.ok(txt.includes(a.receipt_no)&&txt.includes(a.po_no));
      await btn(apRow,/三单匹配/).click();
      await dialog(f).getByText('采购发票三单匹配').waitFor();
      console.log('prepopulated match qty and amount',await dialog(f).locator('#invoiceQty').inputValue(),await dialog(f).locator('#invoiceAmount').inputValue());
      await dialog(f).locator('.ant-modal-close').click();
      assert.equal(sql('SELECT paid_amount=0 FROM fin.ap_payable WHERE id=980005'),'t');
      console.log('UI navigated PO → receipts and filtered payable by receipt, refreshed');
    });
    await test('NEW_PO_TO_AP',async()=>{
      assert.equal(sql('SELECT current_database()'),'qa_leave');
      assert.equal((await api('boss','/sc/procurement-options')).status,403);
      // Ensure one active supplier has in-date synthetic qualifications even as the fixture ages.
      sql("UPDATE sc.supplier_qualification SET expiry_date=current_date+365 WHERE supplier_id=(SELECT min(s.id) FROM md_supplier s JOIN sc.supplier_qualification q ON s.id=q.supplier_id WHERE s.status='ACTIVE')");
      const p=await open('supply','/supply-chain/procurement');
      const catalog=(await api('supply','/sc/procurement-options')).data;
      const supplier=catalog.suppliers.find(s=>s.qualified);
      assert.ok(supplier && catalog.warehouses.length && catalog.materials.length);
      const drawer=p.locator('.ant-drawer-content:visible').last();
      const choose=async(id,term)=>{
        const input=drawer.locator('#'+id);
        await input.locator('xpath=ancestor::*[contains(@class,"ant-select-selector")][1]').click();
        await input.fill(term);
        await p.locator('.ant-select-item-option:visible:not(.ant-select-item-option-disabled)').filter({hasText:term}).first().click();
      };
      const confirm=async(label,path)=>{
        await btn(drawer,label).click();
        await p.locator('.ant-modal-confirm-btns button.ant-btn-primary').waitFor();
        return submitted(p,path,()=>p.locator('.ant-modal-confirm-btns button.ant-btn-primary').click());
      };
      await btn(p,/新建采购单/).click();
      await choose('supplierId',supplier.code);
      await choose('warehouseId',catalog.warehouses[0].name);
      await choose('itemId',catalog.materials[0].code);
      await drawer.locator('#quantity').fill('10');
      await drawer.locator('#unitCost').fill('20');
      await drawer.locator('#expectedDate').fill(sql('select current_date+7'));
      const created=await confirm(/核对采购单/,'/sc/purchase-orders');
      const po=created.order;
      assert.equal(po.approval_status,'PENDING');
      await confirm(/批准采购/,'/sc/purchase-orders/'+po.id+'/approve');
      await drawer.locator('#batchNo').fill('QA-FRESH-001');
      await drawer.locator('#quantity').fill('6');
      await drawer.locator('#productionDate').fill(sql('select current_date-2'));
      await drawer.locator('#expiryDate').fill(sql('select current_date+365'));
      const pending=await confirm(/登记收货/,'/sc/inbound-receipts');
      const grn=pending.receipt;
      assert.equal(grn.quality_status,'PENDING');
      const waiting=(await api('supply','/sc/purchase-orders/'+po.id)).data;
      assert.equal(Number(waiting.lines[0].pending_qty),6);
      assert.equal(sql('SELECT count(*) FROM fin.ap_payable WHERE grn_id='+grn.id),'0');
      const released=await confirm(/验收放行/,'/sc/inbound-receipts/'+grn.id+'/release');
      assert.equal(released.receipt.quality_status,'RELEASED');
      await btn(drawer,/返回采购单/).click();
      await drawer.getByText(/可登记 4/).first().waitFor();
      const updated=(await api('supply','/sc/purchase-orders/'+po.id)).data;
      assert.equal(updated.order.status,'PARTIAL');
      assert.equal(Number(updated.lines[0].received_qty),6);
      assert.equal(Number(updated.lines[0].pending_qty),0);
      const payables=(await api('finance','/finance/ap/payables')).data.filter(r=>r.grn_id===grn.id);
      assert.equal(payables.length,1);
      const ap=payables[0];
      assert.equal(ap.purchase_order_id,po.id);
      assert.equal(Number(ap.amount),120);
      assert.equal(Number(ap.paid_amount),0);
      const f=await open('finance','/finance/ap-reconciliation');
      await f.getByPlaceholder('采购单、入库单、应付单或供应商').fill(grn.receipt_no);
      await row(f,ap.payable_no).waitFor();
      console.log('FRESH linked',po.po_no,grn.receipt_no,ap.payable_no,'ordered 10, received 6, remaining 4, AP 120, paid 0');
    });
    await test('SALES_CREDIT_VIEW',async()=>{
      const p=await open('rep','/terminal-warning');await link(p,'/sales/tob');
      const customer=sql("SELECT id FROM public.md_customer WHERE status='ACTIVE' AND NOT coalesce(credit_hold,false) AND credit_limit>5000 ORDER BY id LIMIT 1");
      assert.match(customer,/^\d+$/);
      sql('INSERT INTO sales.customer_assignment(customer_id,rep_id,region_id,effective_from) SELECT '+customer+',920009,min(id),current_date-1 FROM sales.sales_region');
      await p.reload();
      const response=p.waitForResponse(res=>res.url().endsWith('/sales/customers/'+customer+'/credit'));
      await btn(p,/信用检查/).click();
      const result=(await (await response).json()).data;
      const m=dialog(p);
      await m.locator('.ant-tag').filter({hasText:/^(不可下单|可下单)$/}).waitFor();
      console.log('CREDIT decision after load',result.canCreateOrder,'UI',await m.locator('.ant-tag').filter({hasText:/^(不可下单|可下单)$/}).innerText());
    });
    await test('DATASET_AND_CHAT',async()=>{
      const p=await open('staff'); const paths=new Set();
      p.on('request',req=>{if(req.url().includes('/api/v1/eval/'))paths.add(new URL(req.url()).pathname);});
      await link(p,'/eval');
      await tab(p,/评估数据集/);
      await p.locator('main .ant-select-selector:visible').first().click();
      await p.locator('.ant-select-item-option').filter({hasText:'QA公开制度'}).click();
      for(const text of ['验收问题','验收空数组','验收无引用'])await row(p,text).waitFor();
      console.log('EVAL_UI',Array.from(paths).join(','),'rows',await p.locator('tr.ant-table-row:visible').count());
      await link(p,'/chat');
      const input=p.getByPlaceholder(/问文档或销售数据/);
      await input.fill('QA离线失败验证');
      // POST /chat/stream is always blocked by the local request guard. Never call the model.
      await btn(p,/发\s*送/).click();
      await p.getByText('生成失败',{exact:true}).first().waitFor();
      assert.equal(await input.inputValue(),'QA离线失败验证');
      console.log('SIMULATED network failure; input retained',!!(await input.inputValue()),'retry buttons',await p.locator('main button').filter({hasText:/重试|重新生成/}).count());
    });
    await test('MANAGEMENT_INVENTORY',async()=>{
      const p=await open('boss');
      await link(p,'/supply-chain/inventory');
      await p.getByPlaceholder('产品、仓库或批号').waitFor();
      await p.locator('tr.ant-table-row').first().waitFor();
      console.log('manager inventory actions',await p.locator('main button:visible').evaluateAll(bs=>Array.from(new Set(bs.map(b=>b.textContent.trim()))).slice(0,10)));
      assert.equal(await p.locator('main button:visible').filter({hasText:/^关\s*闭$|出库|分配/}).count(),0);
      console.log('management inventory write buttons visible',await p.locator('main button:visible').filter({hasText:/^关\s*闭$|出库|分配/}).count());
    });
    await test('ROLE_ENTRY_POINTS',async()=>{
      for(const [key,path,endpoint] of [
        ['finance','/terminal-review','/terminal-warning/two-invoice'],
        ['sales','/approval-center','/approvals/center'],
        ['sales','/finance/bonus','/finance/bonus/overview']
      ]){
        const p=await open(key);
        const response=p.waitForResponse(r=>new URL(r.url()).pathname==='/api/v1'+endpoint);
        await link(p,path);
        const res=await response;
        assert.equal(res.status(),200);
        assert.equal((await res.json()).code,200);
        console.log('ENTRY',key,path,res.status());
      }
    });
    await test('SIMULATED_PAYROLL_PERIOD_GUARD',async()=>{
      const p=await open('finance');
      const path='**/api/v1/finance/payroll/overview*';
      const count=sql('SELECT COUNT(*) FROM fin.payroll_batch');
      // Inject a fallback only into the browser response. No payroll writes allowed.
      await p.route(path,async route=>{
        assert.equal(new URL(route.request().url()).origin,origin);
        assert.equal(route.request().method(),'GET');
        const response=await route.fetch({maxRedirects:0});
        const json=await response.json();
        json.data.demoFallback=true;
        await route.fulfill({response,json});
      });
      try{
        await link(p,'/finance/payroll-payments');
        await p.getByText(/回退或期间不一致/).waitFor();
        const buttons=p.locator('main button').filter({hasText:/核对明细.*生成并提交|核对已有草稿|查看进行中批次/});
        assert.ok(await buttons.count());
        for(const button of await buttons.all()) assert.ok(await button.isDisabled());
        assert.equal(sql('SELECT COUNT(*) FROM fin.payroll_batch'),count);
      }finally{await p.unroute(path);}
    });
    console.log('REVIEW END',issues,errors);
    assert.deepEqual(issues,[]);assert.deepEqual(errors,[]);
  }finally{await browser.close();}
}
