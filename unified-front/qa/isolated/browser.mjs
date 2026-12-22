import assert from 'node:assert/strict';
import { chromium } from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function browse({origin,password,roles,sql}) {
  assert.equal(origin,'http://127.0.0.1:31949');
  const browser=await chromium.launch({channel:'msedge',headless:true});
  const issues=[],sessions={},errors=[];
  let active;
  async function open(key,path) {
    if(!sessions[key]){
      const p=await browser.newPage({viewport:{width:1500,height:980}});
      p.setDefaultTimeout(7500);
      p.setDefaultNavigationTimeout(25000);
      await p.route('**/*',route=>{
        const req=route.request(),u=new URL(req.url());
        if(u.origin===origin && (req.method()==='GET'||(req.method()==='POST'&&/^\/api\/v1\/(auth\/login|oa\/requests(\/\d+\/approve)?)$/.test(u.pathname))))return route.continue();
        console.log('BLOCK',req.method(),u.pathname.slice(0,70));
        return route.abort();
      });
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
    await active.goto(origin+path);
    return active;
  }
  async function test(label,fn){
    try{ await fn(); console.log('PASS',label); }
    catch(e){
      issues.push(label);
      console.log('FAIL',label,e.message.split('\n').slice(0,3).join(' ').slice(0,210),String(e.stack).split('\n').find(l=>l.includes('browser.mjs')));
      if(active)console.log('UI',new URL(active.url()).pathname,(await active.locator('body').innerText({timeout:1000}).catch(()=>'' )).replace(/\s+/g,' ').slice(-220));
    }
  }
  const row=(p,text)=>p.locator('tr.ant-table-row:visible').filter({hasText:text}).first();
  const query='单号、标题、申请人或类型', search='搜索审批单/标题/申请人/当前审批人';
  try{
    await test('OA submit + 3 approvals + refresh',async()=>{
      const p=await open('staff','/oa');
      const title='QA页面请假';
      const count=()=>sql("SELECT count(*) FROM oa.request WHERE applicant_id=920001 AND title='QA页面请假'");
      await p.getByRole('button',{name:/发起申请/}).click();
      const modal=p.locator('.ant-modal:visible');
      await modal.locator('.ant-select-selector').first().click();
      await p.locator('.ant-select-item-option').filter({hasText:/^请假$/}).click();
      await modal.getByText(/不同步考勤/).waitFor();
      await modal.locator('#title').fill(title);
      await modal.locator('#content').fill('合成测试说明');
      const submit=modal.getByRole('button',{name:'提交审批'});
      await submit.click();
      await modal.getByText('请选择开始日期',{exact:true}).waitFor();
      assert.equal(count(),'0');
      for(const [field,date] of [['startDate','2027-02-01'],['endDate','2027-02-02']]){
        const input=modal.locator('#'+field);
        await input.click();
        await input.fill(date);
        await input.press('Enter');
      }
      let sends=0;
      p.on('request',r=>{if(r.method()==='POST'&&r.url().endsWith('/oa/requests'))sends++});
      await submit.evaluate(button=>{button.click();button.click()});
      await row(p,title).waitFor();
      assert.equal(sends,1);
      assert.equal(count(),'1');
      const id=Number(sql("SELECT id FROM oa.request WHERE applicant_id=920001 AND title='QA页面请假'"));
      console.log('FORM validation and double click: sends',sends,'rows',count());
      await p.getByPlaceholder(query).fill(title);
      await p.locator('.filter-row .ant-select-selector').click();
      await p.locator('.ant-select-item-option:visible').filter({hasText:'已通过'}).click();
      await row(p,title).waitFor({state:'hidden'});
      for(const key of ['lead','head','hr']){
        const a=await open(key,'/approval-center');
        await a.getByText('待我审批',{exact:true}).click();
        await a.getByPlaceholder(search).fill(title);
        const r=row(a,title);
        await r.waitFor();
        await a.reload();
        assert.equal(await a.getByPlaceholder(search).inputValue(),title);
        await a.locator('.ant-segmented-item-selected').filter({hasText:'待我审批'}).waitFor();
        await r.waitFor();
        assert.match(await r.innerText(),/2027-02-01 至 2027-02-02 · 2 天/);
        await r.getByRole('button',{name:/审批链/}).click();
        await a.locator('.ant-drawer-content:visible').filter({hasText:'2027-02-01'}).waitFor();
        await a.locator('.ant-drawer-close:visible').click();
        const action=async(comment)=>{
          await r.getByRole('button',{name:/^通\s*过$/}).click();
          await a.getByLabel('审批意见').fill(comment);
          const response=a.waitForResponse(res=>res.url().endsWith('/oa/requests/'+id+'/approve'));
          await a.getByRole('button',{name:'确认通过'}).click();
          return await response;
        };
        if(key==='lead'){
          const failed=await action('长'.repeat(501));
          assert.equal(failed.status(),400);
          await a.getByText(/审批意见不能超过/).first().waitFor();
          assert.equal(await a.locator('.ant-message-success').count(),0);
          assert.equal(sql('SELECT current_step FROM oa.request WHERE id='+id),'1');
          console.log('FAILED decision HTTP 400, no success toast, step 1 unchanged');
        }
        const res=await action('页面验收'+key);
        assert.equal(res.status(),200);
        assert.equal((await res.json()).data.status,key==='hr'?'APPROVED':'PENDING');
        await r.waitFor({state:'hidden'});
        console.log('INBOX UI',key,'filters restored, drawer and approval OK');
      }
      await p.reload();
      assert.equal(await p.getByPlaceholder(query).inputValue(),title);
      await p.locator('.filter-row .ant-select-selection-item').filter({hasText:'已通过'}).waitFor();
      await row(p,title).locator('.ant-table-row-expand-icon').click();
      const result=await p.locator('.ant-table-expanded-row:visible').innerText();
      for(const t of ['审批历史','页面验收lead','页面验收head','页面验收hr','已记录','不同步考勤'])assert.ok(result.includes(t),t);
      assert.equal(sql("SELECT status,writeback_status FROM oa.request WHERE id="+id),'APPROVED|RECORDED');
      assert.equal(count(),'1');
      console.log('APPLICANT UI status filter, search, record-only notice, 3 comments and database verified');
    });
    await test('two invoice search and evidence',async()=>{
      const p=await open('supply','/terminal-review');
      await p.getByText('全部可适用',{exact:true}).click();
      const item=p.locator('.review-queue-item').nth(1);
      const terminal=await item.locator('span.truncate').innerText();
      await p.getByPlaceholder('搜索终端 / 产品 / 原因').fill(terminal.trim());
      await p.locator('.review-queue-item').first().click();
      await p.locator('.review-queue-item.is-active').filter({hasText:terminal.trim()}).waitFor();
      await p.getByText('发票链证据',{exact:true}).waitFor();
      await p.getByText('该记录无须人工复核',{exact:true}).waitFor();
      assert.equal(await p.getByPlaceholder('填写核查说明、证据说明或处置意见').count(),0);
      assert.equal(await p.locator('main button').filter({hasText:'待补证'}).count(),0);
    });
    await test('sales rep filter and formula',async()=>{
      const p=await open('sales','/sales-performance');
      const matches=p.getByRole('status').filter({hasText:/匹配 \d+ \/ [1-9]\d* 条/});
      await matches.waitFor();
      await p.locator('.ant-select').filter({hasText:'全部销售代表'}).locator('.ant-select-selector').click();
      await p.locator('.ant-select-item-option:visible').first().click();
      const filtered=await matches.innerText();
      assert.ok(!filtered.includes('全部代表') && filtered.includes('匹配 1 /'),filtered);
      console.log('SALES',filtered.split(' · ').at(-1));
      await p.getByRole('button',{name:/公式说明/}).click();
      await p.getByText('绩效评分与奖金公式说明').waitFor();
    });
    await test('finance budget execution',async()=>{
      const p=await open('finance','/finance');
      await p.getByRole('tab',{name:'预算执行'}).click();
      await p.getByText('预算执行口径',{exact:true}).waitFor();
      await p.locator('.ant-tabs-tabpane-active tr.ant-table-row').first().waitFor();
    });
    await test('inventory batch filter',async()=>{
      const p=await open('supply','/supply-chain/inventory');
      const input=p.getByPlaceholder('产品、仓库或批号');
      const table=p.locator('.ant-table-wrapper:visible').filter({has:p.getByText('批号',{exact:true})}).first();
      await table.locator('tr.ant-table-row').first().waitFor();
      const column=(await table.locator('thead th').allTextContents()).findIndex(t=>t.includes('批号'));
      const batch=await table.locator('tr.ant-table-row').first().locator('td').nth(column).innerText();
      assert.ok(batch.trim()&&batch!=='—');
      await input.fill('QA-NO-BATCH-TEST');
      await table.locator('tr.ant-table-row').first().waitFor({state:'hidden'});
      await input.fill(batch);
      await row(p,batch).waitFor();
    });
    await test('HR employee drawer',async()=>{
      const p=await open('hr','/org');
      await p.getByPlaceholder('姓名 / 工号 / 部门 / 岗位 / 上级').fill('qa_staff');
      await p.getByRole('button',{name:'qa_staff',exact:true}).click();
      await p.locator('.ant-drawer-content').filter({hasText:'员工档案'}).filter({hasText:'qa_staff'}).waitFor();
    });
    await test('eval dataset read',async()=>{
      const p=await open('staff','/eval');
      await p.getByRole('tab',{name:/评估数据集/}).click();
      await p.locator('main .ant-select-selector:visible').first().click();
      await p.locator('.ant-select-item-option').filter({hasText:'QA公开制度'}).click();
      for(const label of ['验收问题','验收空数组','验收无引用'])await row(p,label).waitFor();
    });
    await test('audit OA approvals',async()=>{
      const p=await open('hr','/audit');
      await p.getByPlaceholder('搜索用户 / 操作 / 资源 / 内容').fill('OA_APPROVE');
      await row(p,'qa_lead').waitFor();
      await row(p,'qa_hr').waitFor();
    });
    console.log('UI errors',errors.slice(0,5));
    assert.deepEqual(issues,[]);
    assert.deepEqual(errors,[]);
  }finally{await browser.close();}
}
