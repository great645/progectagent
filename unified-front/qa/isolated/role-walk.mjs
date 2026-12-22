import assert from 'node:assert/strict';
import { chromium } from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function browse({origin,password,roles,sql,api}) {
  assert.equal(origin,'http://127.0.0.1:31949');
  const browser=await chromium.launch({channel:'msedge',headless:true});
  const issues=[],sessions={},errors=[];
  let active;
  async function open(key,path) {
    if(!sessions[key]){
      const p=await browser.newPage({viewport:{width:1500,height:980}});
      p.setDefaultTimeout(9500);
      p.setDefaultNavigationTimeout(25000);
      await p.route('**/*',route=>{
        const req=route.request(),u=new URL(req.url());
        if(u.origin===origin && (req.method()==='GET'||(req.method()==='PUT'&&/^\/api\/v1\/org\/employees\/\d+$/.test(u.pathname))||(req.method()==='POST'&&/^\/api\/v1\/(org\/employees|sales\/orders|terminal-warning\/two-invoice\/tickets\/\d+\/(transfer|close)|terminal-warning\/two-invoice\/\d+\/review|auth\/login|oa\/requests(\/\d+\/approve)?)$/.test(u.pathname))))return route.continue();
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
      console.log('FAIL',label,e.message.split('\n').slice(0,3).join(' ').slice(0,210),String(e.stack).split('\n').find(l=>l.includes('browser.mjs')));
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
  };
  const pick=async(p,selector,term)=>{
    const input=p.locator(selector);
    await input.locator('xpath=ancestor::*[contains(@class,"ant-select-selector")][1]').click();
    await input.fill(term);
    await p.locator('.ant-select-item-option:visible').filter({hasText:term}).first().click();
  };
  try{
    await test('FIN_AP',async()=>{
      const p=await open('finance');
      await tab(p,'应收与应付');
      await visible(p,'应付未付');
      await btn(p.locator('main'),/应付与对账/).last().click();
      await p.waitForURL(u=>u.pathname==='/finance/ap-reconciliation');
      console.log('AP carries query',new URL(p.url()).search);
      await btn(p,/^三单匹配$/).click();
      await dialog(p).getByText('采购发票三单匹配').waitFor();
      console.log('AP input fields',await dialog(p).locator('label').allTextContents());
      await dialog(p).locator('.ant-modal-close').click();
      await tab(p,'批次发票关联');
      const fixture=sql("SELECT d.delivery_no||'|'||i.invoice_no FROM sc.outbound_delivery d JOIN fin_invoice i ON i.id=d.invoice_id AND i.outbound_delivery_id=d.id WHERE d.status<>'CANCELLED' LIMIT 1");
      const [dn,inv]=fixture.split('|');
      assert.ok(dn&&inv);
      await pick(p,'input[aria-label="出库单号"]',dn);
      await pick(p,'input[aria-label="发票号码"]',inv);
      await p.getByText('两张单据已关联，无需重复操作').waitFor();
      assert.equal((await api('boss','/finance/batch-links/options?kind=invoice')).status,403);
      console.log('AP searched business numbers, existing link detected');
      console.log('AP coverage',await p.locator('.ant-descriptions:visible').first().innerText().then(s=>s.replace(/\s+/g,' ').slice(0,112)));
    });
    await test('FIN_PAYSTOP',async()=>{
      const p=await open('finance','/finance');
      assert.equal(sql('SELECT current_database()'),'qa_leave');
      sql(`INSERT INTO fin.payroll_adjustment
        (adjustment_no,employee_id,period_month,adjustment_type,direction,amount,reason,status,source_type,source_id)
        VALUES ('QA-REVIEW-203108',930001,'2031-08-01','SALARY','INCOME',120,'合成核对','APPROVED','QA_ONLY',951000)`);
      const baseline=(await api('finance','/finance/payroll/batches')).data.length;
      await link(p,'/finance/payroll-payments');
      await p.getByLabel('支付期间',{exact:true}).fill('2031-08');
      await p.waitForURL(u=>u.searchParams.get('month')==='2031-08');
      await p.getByText(/实际期间 2031-08/).first().waitFor();
      await p.locator('.ant-table-row-expand-icon:visible').first().click();
      await p.getByText(/人员明细（/).first().waitFor();
      await btn(p,/核对明细.*生成并提交/).click();
      await dialog(p).getByText(/核对明细.*工资支付/).waitFor();
      assert.ok(await dialog(p).locator('button.ant-btn-primary').isDisabled());
      console.log('PAYSTOP checkbox',await dialog(p).getByRole('checkbox').isChecked(),'confirm-disabled',await dialog(p).locator('button.ant-btn-primary').isDisabled());
      await dialog(p).locator('.ant-modal-close').click();
      assert.equal((await api('finance','/finance/payroll/batches')).data.length,baseline);
      console.log('batches after', (await api('finance','/finance/payroll/batches')).data.length);
    });
    await test('HR_RECORD',async()=>{
      const p=await open('hr');
      await btn(p,/新增员工/).click();
      const m=dialog(p);
      await m.locator('#employeeNo').fill('QA-NEW-HR');
      await m.locator('#name').fill('QA新增档案');
      await btn(m,/创建员工/).click();
      await m.getByText('请选择所属部门').waitFor();
      await pick(p,'.ant-modal:visible #departmentId','验收部门');
      await pick(p,'.ant-modal:visible #managerId','qa_lead');
      await submitted(p,'/org/employees',()=>btn(m,/创建员工/).click());
      await p.reload();
      await p.getByPlaceholder('姓名 / 工号 / 部门 / 岗位 / 上级').fill('QA-NEW-HR');
      await btn(p,/QA新增档案/).click();
      await p.locator('.ant-drawer-content').filter({hasText:'QA-NEW-HR'}).waitFor();
      assert.equal(sql("SELECT department_id,manager_id FROM org.employee WHERE employee_no='QA-NEW-HR'"),'910001|930002');
      await btn(p,/维护组织关系/).click();
      await p.locator('.ant-drawer-content:visible').waitFor({state:'hidden'});
      await pick(p,'.ant-modal:visible #managerId','qa_head');
      const saved=p.waitForResponse(r=>r.request().method()==='PUT' && r.url().includes('/org/employees/'));
      await btn(m,/保存组织关系/).click();
      assert.equal((await saved).status(),200);
      assert.equal(sql("SELECT manager_id FROM org.employee WHERE employee_no='QA-NEW-HR'"),'930003');
      console.log('HR status, user null, department null, manager null',sql("SELECT status,user_id IS NULL,department_id IS NULL,manager_id IS NULL FROM org.employee WHERE employee_no='QA-NEW-HR'"));
    });
    await test('STAFF_ORG_RAW',async()=>{
      const p=await open('staff');
      await link(p,'/org');
      await p.getByPlaceholder('姓名 / 工号 / 部门 / 岗位 / 上级').fill('qa_head');
      await btn(p,/qa_head/).click();
      console.log('staff sees new employee button',await btn(p,/新增员工/).count());
      await p.locator('.ant-drawer-close:visible').click();
      assert.equal(await p.locator('a[href="/master-data"]').count(),0);
      const directory=(await api('staff','/org/overview')).data.employees;
      assert.ok(directory.length && directory.every(e=>!('user_id' in e || 'email' in e || 'login_name' in e || 'phone' in e || 'hire_date' in e)));
      assert.ok((await api('staff','/org/employees')).data.every(e=>!('user_id' in e || 'phone' in e)));
      assert.ok('user_id' in (await api('hr','/org/overview')).data.employees[0]);
      console.log('directory privacy and raw entry OK');
    });
    await test('REP_ORDER',async()=>{
      const p=await open('rep');
      await link(p,'/sales/tob');
      assert.equal((await api('rep','/sales/customers')).data.items.length,0);
      const customer=sql("SELECT id FROM public.md_customer WHERE status='ACTIVE' AND NOT coalesce(credit_hold,false) AND credit_limit>5000 ORDER BY id LIMIT 1");
      const product=sql("SELECT id FROM sales.product WHERE status='ACTIVE' AND unit_price>0 ORDER BY unit_price LIMIT 1");
      assert.match(customer,/^\d+$/);assert.match(product,/^\d+$/);
      // Test-only business attribution in this disposable cluster, without changing authentication roles.
      sql('INSERT INTO sales.customer_assignment(customer_id,rep_id,region_id,effective_from) SELECT '+customer+',920009,min(id),current_date-1 FROM sales.sales_region');
      await p.reload();
      await btn(p,/信用检查/).click();
      await dialog(p).getByText('客户信用检查').waitFor();
      await dialog(p).locator('.ant-tag').filter({hasText:'可下单'}).first().waitFor();
      console.log('credit tag',await dialog(p).locator('.ant-tag').filter({hasText:'可下单'}).first().innerText());
      await dialog(p).locator('.ant-modal-close').click();
      await btn(p,/为此客户下单/).click();
      const m=dialog(p);
      const sku=sql('SELECT sku_code FROM sales.product WHERE id='+product);
      const products=await api('rep','/sales/order-products?keyword='+encodeURIComponent(sku));
      assert.ok(products.data.some(item=>String(item.id)===product && !('cost' in item)));
      assert.equal((await api('hr','/sales/order-products')).status,403);
      await pick(p,'.ant-modal:visible #productId',sku);
      await m.getByText(/可下单.*可用额度/).waitFor();
      await m.locator('#quantity').fill('1');
      await m.getByPlaceholder('留空自动生成').fill('QA-ORDER-001');
      await submitted(p,'/sales/orders',()=>m.locator('button.ant-btn-primary').click());
      await p.waitForURL(u=>u.searchParams.get('tab')==='orders');
      await p.reload();
      console.log('order tab after reload',await p.getByRole('tab',{selected:true}).innerText());
      await tab(p,'销售订单');
      await row(p,'QA-ORDER-001').waitFor();
      console.log('ORDER status + owner',sql("SELECT status,rep_id=920009 FROM sales.sales_order WHERE order_no='QA-ORDER-001'"));
    });
    await test('ORDER_HANDOFF',async()=>{
      const regionCount=sql("SELECT count(distinct region_id) FROM sys_user WHERE id IN (920009,920010,920013)");
      assert.equal(regionCount,'2');
      for(const key of ['region','outside','sales','finance']){
        const p=await open(key);
        if(new URL(p.url()).pathname==='/sales/tob')await p.locator('a.home-link').click();
        await link(p,'/sales/tob');
        const request=p.waitForResponse(r=>new URL(r.url()).pathname.endsWith('/sales/orders'),{timeout:6000}).catch(()=>null);
        await tab(p,'销售订单');
        await p.locator('.ant-tabs-tabpane-active .ant-table-wrapper').first().waitFor();
        await request;
        await p.waitForTimeout(620);
        const canSee=await row(p,'QA-ORDER-001').isVisible();
        const orders=await api(key,'/sales/orders');
        const matches=orders.data.items.some(item=>item.order_no==='QA-ORDER-001');
        console.log('HANDOFF',key,'in first page API/UI',matches,canSee,'create',await btn(p,/创建订单/).isVisible(),'total',orders.data.total);
        assert.equal(canSee,matches);assert.equal(matches,key!=='outside');
      }
    });
    await test('SUPPLY_TRACE',async()=>{
      const p=await open('supply');
      await link(p,'/supply-chain/production');
      const table=p.locator('.ant-table-wrapper').filter({has:p.getByText('生产批号',{exact:true})}).first();
      const first=table.locator('tr.ant-table-row button').filter({hasText:'追溯'}).first();
      const batch=(await first.innerText()).split(' · ')[0].trim();
      await first.click();
      const input=p.getByPlaceholder(/输入生产批号/);
      await visible(p,'追溯链路');
      assert.equal(await input.inputValue(),batch);
      console.log('auto carry',batch);
      await input.fill('QA-NO-BATCH');
      await input.press('Enter');
      await p.getByText('未找到该批次的追溯记录').first().waitFor();
      const waitTrace=p.waitForResponse(res=>res.url().includes('/sc/trace/')&&!res.url().includes('QA-NO'));
      await input.fill(batch); await input.press('Enter');
      const t=(await (await waitTrace).json()).data;
      console.log('TRACE',t.found,t.productionReports?.length,t.inspections?.length,t.outbounds?.length,t.trace?.length);
      await visible(p,'追溯链路');
      await p.reload();await visible(p,'追溯链路');assert.equal(await input.inputValue(),batch);console.log('trace kept',batch);
    });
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
      assert.equal(await r.locator('main button').filter({hasText:'待补证'}).count(),0);
      assert.equal((await api('rep','/terminal-warning/two-invoice/'+sample.id+'/review',{status:'NEED_EVIDENCE',note:'QA'})).status,403);
      const p=await open('supply','/supply-chain');
      await link(p,'/terminal-review');
      await p.locator('.review-queue-item').filter({hasText:'QA无凭证'}).first().click();
      await p.getByText('发票链证据',{exact:true}).waitFor();
      await p.getByPlaceholder(/填写核查说明/).fill('QA验收缺发票，请补证');
      const action=p.locator('button:visible').filter({hasText:'待补证'}).first();
      assert.ok(await action.isDisabled());
      await p.locator('.ant-select-selector:visible').filter({hasText:'处置岗位'}).first().click();
      await p.locator('.ant-select-item-option:visible').filter({hasText:'销售'}).first().click();
      await p.getByPlaceholder('接收人姓名').fill('qa_rep');
      await action.click();
      await submitted(p,'/two-invoice/'+sample.id+'/review',()=>p.locator('.ant-modal-confirm-btns button.ant-btn-primary').click());
      await p.reload();
      await p.locator('.ant-segmented-item').filter({hasText:'已复核'}).click();
      await p.locator('.review-queue-item').filter({hasText:'QA无凭证'}).first().click();
      await p.getByText(/复核人.*QA验收缺发票/).first().waitFor();
      const ticket=(await api('supply','/terminal-warning/two-invoice/tickets?warningId='+sample.id)).data[0];
      assert.equal(ticket.assignee_name,'qa_rep');
      assert.equal(ticket.status,'OPEN');
      const handle=async(action,label,note)=>{
        await p.getByPlaceholder(/填写核查说明/).fill(note);
        await btn(p,label).click();
        await submitted(p,'/tickets/'+ticket.id+'/'+action,()=>p.locator('.ant-modal-confirm-btns button.ant-btn-primary').click());
      };
      await p.locator('.ant-select-selector:visible').filter({hasText:'处置岗位'}).first().click();
      await p.locator('.ant-select-item-option:visible').filter({hasText:'财务'}).first().click();
      await p.getByPlaceholder('接收人姓名').fill('qa_finance');
      await handle('transfer',/转派工单/,'QA转财务');
      await p.getByText(/财务 · qa_finance/).first().waitFor();
      await handle('close',/关闭工单/,'QA验证关闭');
      await p.getByText(/关闭原因.*QA验证关闭/).waitFor();
      assert.equal(sql('SELECT status FROM tw.disposal_ticket WHERE id='+ticket.id),'CLOSED');
      assert.equal(sql('SELECT count(*) FROM tw.review_history WHERE warning_id='+sample.id),'3');
      console.log('TICKET status, role, source, reviewer assigned',sql("SELECT status,assignee_role,assignee_source,assignee_name=created_by FROM tw.disposal_ticket WHERE warning_id="+sample.id));
      console.log('HISTORY',sql('SELECT count(*) FROM tw.review_history WHERE warning_id='+sample.id));
    });
    await test('REPORTS',async()=>{
      const p=await open('rep','/terminal-warning');
      const f=p.frameLocator('iframe');
      await f.locator('#detail-rows-nov .detail-main').first().click();
      await f.locator('#detail-rows-nov .detail-row').first().waitFor();
      console.log('warning expanded, snapshot label', (await f.locator('body').innerText()).includes('快照'));
      await link(p,'/terminal-ranking');
      await f.locator('#r1-rows .rk-row').first().waitFor();
      await f.locator('#r1-q').fill('QA_NO_MATCH');
      await f.locator('#r1-rows .rk-row').first().waitFor({state:'hidden'});
      await f.locator('#r1-q').fill('');
      await f.locator('#r1-order').selectOption({index:1});
      await f.locator('#r1-rows .rk-row').first().click();
      await f.locator('#r1-rows .rk-row.open').first().waitFor();
      console.log('ranking search clear sort expand');
      await link(p,'/terminal-sku');
      await f.locator('#r2-rows tr.rk-row td:nth-child(3)').first().click();
      await f.locator('#r2-detail-rows .rk-row').first().click();
      await f.locator('#r2-detail-rows .open').first().waitFor();
      console.log('SKU drill expanded');
    });
    await test('KB_DOC',async()=>{
      const p=await open('staff','/oa');
      await link(p,'/kb');await btn(p,/管理文档/).click();
      await p.waitForURL(u=>u.pathname==='/kb/940001/documents');
      await p.waitForTimeout(650);
      console.log('DOC', (await p.locator('main').innerText()).replace(/\s+/g,' ').slice(-160));
    });
    await test('GOV',async()=>{
      const p=await open('boss');
      await link(p,'/acceptance');
      await p.locator('.ant-table-row').first().waitFor();
      await p.locator('.filter-row .ant-select-selector').click();
      await p.locator('.ant-select-item-option').filter({hasText:'注意'}).click();
      await btn(p,/重新检查/).click();
      await p.waitForTimeout(800);
      await p.getByText(/数据库版本 V55/).waitFor();
      console.log('WARN rows',await p.locator('tr.ant-table-row').count());
      const h=await open('hr','/org');await link(h,'/audit');
      const input=h.getByPlaceholder('搜索用户 / 操作 / 资源 / 内容');
      await input.fill('销售订单创建');
      await row(h,'qa_rep').waitFor();
      await h.reload();
      await row(h,'qa_rep').waitFor();
      assert.equal(await input.inputValue(),'销售订单创建');
      for(const [operation,key] of [['ORG_EMPLOYEE_CREATE','qa_hr'],['TOB_ORDER_CREATE','qa_rep'],['TWO_INVOICE_REVIEW','qa_supply'],['OA_APPROVE','qa_lead']]){
        if(operation==='OA_APPROVE'&&process.argv.includes('--field'))continue;
        await input.fill(operation);
        await h.waitForTimeout(260);
        console.log('AUDIT',operation,await row(h,key).count());
      }
    });
    await test('NARROW_ROLE_TASKS',async()=>{
      for(const [key,path,selector] of [
        ['hr','/org','input[placeholder*="工号"]'], ['rep','/sales/tob','tr.ant-table-row'],
        ['staff','/oa','input[placeholder*="单号"]'], ['supply','/supply-chain/procurement','tr.ant-table-row'],
        ['finance','/finance/ap-reconciliation','input[placeholder*="应付单"]'],
        ['boss','/acceptance','tr.ant-table-row'], ['supply','/terminal-review','input[placeholder*="终端"]'],
        ['staff','/chat','textarea']
      ]){
        const p=await open(key);
        await p.setViewportSize({width:390,height:844});
        await p.goto(origin+path);
        await p.locator(selector+':visible').first().waitFor();
        const overflow=await p.evaluate(()=>document.documentElement.scrollWidth-innerWidth);
        console.log('NARROW',key,path,overflow);
        assert.ok(overflow<=1,path+' page overflow '+overflow);
      }
    });
    console.log('BROWSER END',issues,errors);
    assert.deepEqual(issues,[]);assert.deepEqual(errors,[]);
  }finally{await browser.close();}
}
