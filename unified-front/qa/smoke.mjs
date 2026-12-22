// Run from unified-front with node qa/smoke.mjs. No backend is used.
import { createServer } from 'vite';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import { chromium } from '../node_modules/.ui-check/node_modules/playwright-core/index.mjs';
const server = await createServer({
  server: { host: '127.0.0.1', port: 31947, strictPort: true, hmr: false },
  plugins: [{ name: 'block-proxy', configureServer(dev) {
    dev.middlewares.use((req, res, next) => {
      if (/^\/(api|auth|agent)\b/.test(req.url)) { res.statusCode = 503; res.end(); }
      else next();
    });
  }}],
});
await server.listen();
const origin = 'http://127.0.0.1:31947';
const paths = [...readFileSync('src/utils/navigation.ts','utf8').matchAll(/path: '(.*?)'/g)].map(m=>m[1].replace(':kbId','1'));
const user = { userId: 1, username: '模拟员工', role: 'ADMIN', token: 'ui-test' };
const col = [{name:'name',display:'名称',typeName:'文本'}];
const data = {
  '/auth/login': user, '/auth/me':user,
  '/master-data/raw-tables': [{key:'demo',displayName:'演示源表',rowCount:45}],
  '/org/overview': { departments:[{id:1,name:'演示部'}], employees:[{id:1,name:'样例员工',employee_no:'E1',department_id:1,department_name:'演示部'}] },
  '/oa/requests':[{id:1,title:'模拟请假',request_no:'OA-01',request_type:'LEAVE',status:'PENDING'}],
  '/approvals/center':[{id:1,sourceId:1,approvalNo:'OA-01',title:'模拟请假',status:'PENDING',canApprove:true,source:'OA'}],
  '/sc/overview': {inventory:[{id:1,product_name:'演示产品',batch_no:'S1'}],inventoryAlerts:[{id:2,alert_no:'A1',message:'模拟预警',status:'OPEN'}]},
  '/stats/tokens':{totalTokens:2000,embeddingTokens:300,contextTokens:1000,generationTokens:700,estimatedCostCny:0.42},
  '/kb':[{id:1,name:'演示制度库',isPublic:true}],
  '/kb/1/documents':[], '/audit/logs':[], '/chat/conversations':[], '/chat/sessions':[],
  '/finance/payroll/adjustments':[], '/finance/payroll/batches':[], '/finance/payroll/candidates':[],
  '/finance/ap/payables':[], '/finance/returns/credits':[], '/finance/expenses':[], '/finance/bonus/department':[],
  '/terminal-warning/two-invoice':[{id:1,terminal:'演示终端',product:'演示产品',actionable:true,verdict:'EXCEEDED',review_status:'UNREVIEWED'}],
  '/sales/orders': {items:[],total:0}, '/sales/returns':{items:[],total:0},
};
let browser, page, failures=0, writes=[], fail='', delay=0;
try {
  browser = await chromium.launch({channel:'msedge',headless:true});
  page = await browser.newPage({viewport:{width:1440,height:900},serviceWorkers:'block'});
  page.setDefaultTimeout(6000);
  page.on('pageerror',e=>{ console.log('error',e.message.slice(0,140)); failures++; });
  await page.route('**/*', async route=>{
    const req=route.request(), url=new URL(req.url());
    if(url.origin !== origin) return route.abort();
    if(!/^\/(api|auth|agent)\b/.test(url.pathname)) return route.continue();
    const key=url.pathname.replace(/^\/api\/v1/,'');
    if(req.method()!=='GET' && key!=='/auth/login') { writes.push(key); return route.abort(); }
    if(fail===key) return route.fulfill({status:503,json:{message:'模拟失败'}});
    if(/^\/reports\/terminal-(warning|ranking|email)\.html$/.test(key))
      return route.fulfill({contentType:'text/html; charset=utf-8',body:readFileSync('../platform-server/src/main/resources'+key)});
    let value=data[key] ?? {};
    if(key==='/master-data/raw/demo'){
      if(delay) await new Promise(r=>setTimeout(r,delay));
      const start=Number(url.searchParams.get('offset'));
      value={rowCount:45,columns:col,rows:Array.from({length:Math.min(45-start,Number(url.searchParams.get('limit')))},(_,i)=>({name:'样本记录'+(i+1+start)}))};
    }
    if(key==='/sales/customers'){
      const start=Number(url.searchParams.get('page'))*10;
      const empty=url.searchParams.get('keyword');
      value={total:empty?0:21,items:empty?[]:Array.from({length:Math.min(21-start,10)},(_,i)=>({id:i+1+start,code:'C'+(i+1+start),name:'模拟客户'+(i+1+start)}))};
    }
    return route.fulfill({json:{code:200,data:value}});
  });
  const goto=async path=>{
    await page.goto(origin+path,{timeout:60000});
    await page.locator('main').first().waitFor({timeout:30000});
  };
  const test=async (name,fn)=>{
    try {await fn();console.log('PASS',name);}
    catch(e){failures++; console.log('FAIL',name,e.message.slice(0,420));}
  };
  const see=async text=>page.getByText(text,{exact:true}).first().waitFor();
  const click=async text=>page.getByText(new RegExp('^'+[...text].join('\\s*')+'$')).first().click();
  const frame=()=>page.frameLocator('iframe');
  const checkBrand=async (frame, name, width)=>{
    const svg=frame.locator('header.cover > .cover-inner > .report-identity > svg');
    await svg.waitFor();
    assert.equal(await svg.count(),1);
    assert.equal(await svg.locator('text').textContent(),'中华人康');
    const stats=await svg.evaluate(node=>{
      const rect=node.getBoundingClientRect(), info=node.closest('.cover').querySelector('.meta-grid').getBoundingClientRect();
      const bounds=node.querySelector('text').getBBox();
      return {left:rect.left,top:rect.top,width:rect.width,height:rect.height,clear:rect.right<=info.left || rect.bottom<=info.top,
        fullText:bounds.x+bounds.width<=node.viewBox.baseVal.width,overflow:document.body.scrollWidth-document.body.clientWidth,
        hash:location.hash, images:node.querySelectorAll('image,script,foreignObject').length};
    });
    assert.ok(stats.left>=0 && stats.left<24 && stats.top>=0 && stats.top<=32 && stats.width>=125 && stats.height>=30, JSON.stringify(stats));
    assert.ok(stats.clear && stats.fullText && stats.overflow<=2 && stats.images===0,JSON.stringify(stats));
    assert.equal(stats.hash,{warning:'',ranking:'#panel=panel-rank&only=1',sku:'#panel=panel-sku&only=1'}[name]);
    await page.emulateMedia({media:'print'});
    try { assert.equal(await svg.isVisible(),false); } finally { await page.emulateMedia({media:'screen'}); }
    await svg.waitFor();
    if(name==='ranking') {
      await frame.locator('#r1-rows .rk-row').first().waitFor();
      await page.waitForTimeout(350);
      await page.screenshot({path:'qa/zhonghua-renkang-report-'+width+'.png',animations:'disabled'});
    }
  };
  await page.setViewportSize({width:390,height:844});
  await goto('/login');
  await test('mobile login',async()=>{
    assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
    await page.locator('summary').click();
    await page.locator('details button').first().click();
    assert.ok(await page.locator('#username').inputValue());
    await page.locator('summary').click();
  });
  await page.setViewportSize({width:1440,height:900});
  await page.locator('#username').fill('demo');
  await page.locator('#password').fill('ui-test');
  await page.locator('button[type=submit]').click();
  await page.waitForURL('**/terminal-warning');
  console.log('PASS login');
  if(process.argv[2]!=='flows'){
    for(const width of [1440,390]){
      await page.setViewportSize({width,height:860});
      for(const path of paths) await test(width+' '+path,async()=>{
        await goto(path);
        await page.waitForTimeout(320);
        if(path.startsWith('/terminal-')&&!path.endsWith('review')) await frame().locator('body').waitFor();
        if(path.startsWith('/terminal-')&&!['/terminal-email','/terminal-review'].includes(path)) {
          const overflow=await frame().locator('body').evaluate(b=>b.scrollWidth-b.clientWidth);
          if(overflow>2) throw Error('inner report overflow '+overflow);
        }
        const info=await page.locator('main').evaluate(el=>[el.scrollWidth-el.clientWidth,el.innerText.slice(0,84),document.documentElement.scrollWidth-innerWidth]);
        if(info[0]>2||info[2]>2||/页面出现异常|无权访问此页面|页面不存在/.test(info[1])) throw Error(JSON.stringify(info));
      });
    }
  }
  await page.setViewportSize({width:1440,height:900});
  for(const width of [1440,390]){
    await page.setViewportSize({width,height:860});
    await test('warning '+width,async()=>{
      await goto('/terminal-warning');
      const f=frame();
      await checkBrand(f,'warning',width);
      await f.locator('#detail-rows-nov .detail-main').first().click();
      await f.locator('#detail-rows-nov .detail-row').first().waitFor();
      await f.locator('#detail-rows-nov .detail-main').first().click();
      await f.locator('#detail-rows-nov .detail-row').first().waitFor({state:'hidden'});
      assert.equal(await f.locator('.cover').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(255, 255, 255)');
    });
    await test('ranking '+width,async()=>{
      await goto('/terminal-ranking');
      const f=frame();
      await checkBrand(f,'ranking',width);
      await f.locator('#r1-rows .rk-row').first().waitFor();
      await f.locator('#r1-q').fill('guaranteed-empty-demo-value');
      await f.locator('#r1-rows .rk-row').first().waitFor({state:'hidden'});
      await f.locator('#r1-q').fill('');
      await f.locator('#r1-order').selectOption({index:1});
      await f.locator('#r1-rows .rk-row').first().click();
      await f.locator('#r1-rows .rk-row.open').first().waitFor();
      await f.locator('#r1-rows .rk-row.open').first().click();
    });
    await test('sku '+width,async()=>{
      await goto('/terminal-sku');
      const f=frame();
      await checkBrand(f,'sku',width);
      await f.locator('#r2-rows tr.rk-row td:nth-child(3)').first().click();
      await f.locator('#r2-detail-wrap').waitFor();
      await f.locator('#r2-detail-rows .rk-row').first().click();
      await f.locator('#r2-detail-rows .open').first().waitFor();
      await f.locator('#r2-q2').fill('guaranteed-empty-demo-value');
      await f.locator('#r2-detail-rows .rk-row').first().waitFor({state:'hidden'});
      await f.locator('#r2-q2').fill('');
      await f.locator('#r2-detail-rows .rk-row').first().waitFor();
      await f.locator('#r2-rows input[type=checkbox]').first().check();
    });
  }
  await test('navigation and employee drawer',async()=>{
    await goto('/oa');
    await page.getByLabel('切换导航').click();
    const search=page.getByPlaceholder('搜索页面或任务');
    await search.fill('组织与员工'); await search.press('Enter');
    await page.waitForURL('**/org');
    await click('样例员工'); await see('员工档案');
    await page.keyboard.press('Escape');
  });
  await page.setViewportSize({width:1440,height:900});
  await test('source table loading, paging, retry',async()=>{
    delay=650; await goto('/master-data');
    await page.getByText(/正在加载记录/).waitFor();
    await see('样本记录1');
    delay=0; await page.locator('.ant-pagination-item-2').click();
    await see('样本记录21');
    fail='/master-data/raw/demo'; await click('刷新');
    await see('源表记录加载失败'); fail=''; await click('重试');
    await see('样本记录21');
  });
  fail=''; delay=0;
  await test('customer pagination and filter reset',async()=>{
    await goto('/sales/tob');
    await see('模拟客户1');
    await page.locator('.ant-pagination-item-2').first().click();
    await see('模拟客户11');
    const keyword=page.getByPlaceholder('客户编码/名称');
    await keyword.fill('no-match'); await keyword.press('Enter');
    await page.locator('.ant-table-placeholder').first().waitFor();
    await click('重置'); await see('模拟客户1');
    await click('销售订单'); assert.equal(new URL(page.url()).searchParams.get('tab'),'orders');
    await page.reload(); await page.locator('[role=tab][aria-selected=true]').filter({hasText:'销售订单'}).waitFor();
  });
  await test('approval chain and cancel',async()=>{
    await goto('/approval-center');
    await see('模拟请假');
    await page.waitForTimeout(600);
    await page.screenshot({path:'qa/approval.png'});
    await click('审批链'); await page.locator('.ant-drawer-title').first().waitFor();
    await page.keyboard.press('Escape');
    await page.locator('.ant-drawer-title').waitFor({state:'hidden'});
    await page.locator('tr button').filter({hasText:/驳\s*回/}).first().click();
    await page.locator('textarea').fill('模拟意见');
    await click('返回核对');
    await page.locator('tr button').filter({hasText:/通\s*过/}).first().click();
    assert.equal(await page.locator('textarea:visible').first().inputValue(),'');
    await click('返回核对');
  });
  await test('OA initiation',async()=>{
    await goto('/oa'); await see('模拟请假');
    await page.locator('.ant-table-row-expand-icon').first().click();
    await page.getByText(/申请内容/).first().waitFor();
    await click('发起申请'); await see('提交 OA 申请');
    await page.keyboard.press('Escape');
  });
  await test('inventory confirmation',async()=>{
    await goto('/supply-chain/inventory');
    const submit=page.getByText('按最早效期分配');
    assert(await submit.locator('..').isDisabled());
    await page.getByPlaceholder('输入订单 ID').fill('123');
    await submit.click(); await click('返回核对');
  });
  await test('report fail and retry',async()=>{
    fail='/reports/terminal-warning.html'; await goto('/terminal-warning');
    await see('报告无法访问'); fail=''; await click('重新加载');
    await frame().locator('.detail-main').first().waitFor();
  });
  fail='';
  await test('review queue isolation',async()=>{
    await goto('/terminal-review');
    await page.locator('.review-queue-item').first().waitFor();
    const query=page.locator('main input.ant-input').first();
    await query.fill('no-such-terminal');
    await page.locator('.review-queue-item').first().waitFor({state:'hidden'});
    assert.equal(await page.locator('main textarea:visible').count(),0);
    await click('重置到待复核');await page.locator('.review-queue-item').first().waitFor();
  });
  await test('budget confirmation',async()=>{
    await goto('/finance/budget');await click('生成 2027 预算建议');await click('返回核对');
  });
  await test('chat draft',async()=>{
    await goto('/chat');
    await page.getByText(/目标达成率低于90%/).first().click();
    assert.match(await page.locator('textarea:visible').first().inputValue(),/目标达成率/);
  });
  await test('knowledge base, files, eval, usage',async()=>{
    await goto('/kb');
    await see('演示制度库'); await click('管理文档');
    await page.waitForURL('**/kb/1/documents'); await see('上传文档');
    await click('返回'); await see('演示制度库');
    await goto('/eval'); await page.getByRole('tab',{name:/评估数据集/}).click();
    await see('请先选择知识库');
    await goto('/dashboard'); await click('简写数值'); await see('完整数值');
  });
  await test('payroll creation and formula inspection',async()=>{
    await goto('/finance/payroll-adjustments');await click('新建调整单');await see('新建工资调整单');
    await page.keyboard.press('Escape');
    await goto('/finance/bonus');await page.getByRole('button',{name:/奖金计算公式/}).click();await page.locator('.ant-modal-title').first().waitFor();
    await page.keyboard.press('Escape');
    await goto('/sales-performance');await page.getByRole('button',{name:/公式说明/}).click();await see('绩效评分与奖金公式说明');
  });
  await test('sales alias and trace empty state',async()=>{
    await goto('/sales/orders');
    await page.locator('[role=tab][aria-selected=true]').filter({hasText:'销售订单'}).waitFor();
    await goto('/supply-chain/production');await click('质量追溯');
    await see('未找到该批次的追溯记录');
  });
  for(const [role,path] of Object.entries({
    FINANCE:'/finance',SUPPLY_CHAIN:'/supply-chain',SALES_MANAGER:'/sales-performance',
    MANAGEMENT:'/approval-center',HR:'/org',DEPT_MANAGER:'/approval-center',
    SALES_DIRECTOR:'/sales-performance',SALES_REP:'/terminal-warning',
  })) await test(role+' home',async()=>{
    await page.evaluate(u=>localStorage.setItem('user',JSON.stringify(u)),{...user,role});
    await goto('/');await page.waitForURL('**'+path);
    await page.locator('nav [aria-current=page]').waitFor();
  });
  await test('404',async()=>{await goto('/demo-missing'); await see('页面不存在')});
  await test('member landing and 403',async()=>{
    await page.evaluate(u=>localStorage.setItem('user',JSON.stringify(u)),{...user,role:'MEMBER'});
    await goto('/');await page.waitForURL('**/oa');await see('模拟请假');
    await page.setViewportSize({width:390,height:844});
    await page.waitForTimeout(450);
    await page.screenshot({path:'qa/oa-mobile.png'});
    await goto('/finance');await see('无权访问此页面');
  });
  assert.deepEqual(writes,[]);
  console.log('failures',failures,'unexpected writes',writes.length);
  if(failures)process.exitCode=1;
} finally {
  await browser?.close(); await server.close();
}
