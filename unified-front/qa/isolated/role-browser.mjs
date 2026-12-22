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
      p.setDefaultTimeout(7500);
      p.setDefaultNavigationTimeout(25000);
      await p.route('**/*',route=>{
        const req=route.request(),u=new URL(req.url());
        if(u.origin===origin && (req.method()==='GET'||(req.method()==='POST'&&/^\/api\/v1\/(auth\/login|oa\/requests(\/\d+\/approve)?)$/.test(u.pathname))))return route.continue();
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
      if(active)console.log('UI',new URL(active.url()).pathname,(await active.locator('body').innerText({timeout:1000}).catch(()=>'' )).replace(/\s+/g,' ').slice(-220));
    }
  }
  const row=(p,text)=>p.locator('tr.ant-table-row:visible').filter({hasText:text}).first();
  const plan={
    staff:['/oa','/kb','/eval','/dashboard','/chat'],lead:['/approval-center'],hr:['/org','/audit'],boss:['/approval-center','/acceptance'],admin:['/terminal-warning','/master-data'],
    rep:['/terminal-warning','/terminal-ranking','/terminal-sku','/terminal-email','/sales/tob'],region:['/sales-performance','/finance/bonus'],sales:['/sales-performance'],
    finance:['/finance','/finance/ap-reconciliation','/finance/budget','/finance/payroll-adjustments','/finance/payroll-payments','/finance/bonus','/finance-approvals'],
    supply:['/supply-chain','/supply-chain/inventory','/supply-chain/procurement','/supply-chain/production','/supply-chain/planning','/terminal-review']};
  try{
   for(const [k,paths] of Object.entries(plan))await test(k,async()=>{
     const p=await open(k);await p.locator('a.home-link').waitFor();
     console.log('MENU',k,(await p.locator('a[title][href]').evaluateAll(a=>a.map(x=>x.pathname))).join(' '));
     for(const path of paths){
       const home=await p.locator('a.home-link').getAttribute('href');
       if(new URL(p.url()).pathname!==home)await p.locator('a.home-link').click();
       if(home!==path)await p.locator('a[title][href="'+path+'"]').first().click();
       await p.waitForURL(u=>u.pathname===path);
       await p.waitForTimeout(800);
       const main=p.locator('main').last();
       const state=await main.evaluate(m=>({tabs:[...m.querySelectorAll('[role="tab"]')].map(t=>t.innerText).join(','),buttons:[...new Set([...m.querySelectorAll('button')].filter(b=>b.offsetWidth).map(b=>b.innerText.trim()).filter(Boolean))].slice(0,18).join(','),rows:m.querySelectorAll('tr.ant-table-row').length,iframes:m.querySelectorAll('iframe').length}));
       console.log('VISIT',k,path,home===path?0:1,JSON.stringify(state));
     }
     await p.close();
   });
   console.log('REVIEW',issues,errors);
  }finally{await browser.close();}
}