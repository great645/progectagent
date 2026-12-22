import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {chromium} from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function verify({api,sql,origin,password,initPassword}) {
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


  try{
    console.log('seed admin count',sql("select count(*) from sys_user where username='admin'"),'other non-QA admin roles',sql("select count(*) from sys_user where role='ADMIN' and username<>'qa_admin'"));
    const p=await browser.newPage();
    await p.goto(origin+'/login');
    await p.locator('summary').click();
    await p.locator('button').filter({hasText:'系统管理员'}).click();
    assert.equal(await p.locator('#username').inputValue(),'admin');
    assert.equal(await p.locator('#password').inputValue(),'');
    await p.locator('#password').fill('invalid-qa-only');
    await p.locator('button[type=submit]').click();
    await p.getByText('用户名或密码错误').waitFor({timeout:5000});
    assert.equal(await p.evaluate(()=>localStorage.getItem('token')),null);
    await p.locator('#password').fill(initPassword);
    await p.locator('button[type=submit]').click();
    await p.waitForURL(u=>u.pathname!=='/login',{timeout:7000});
    assert.equal(await p.evaluate(()=>JSON.parse(localStorage.user).role),'ADMIN');
    assert.equal(await p.evaluate(async()=>{const r=await fetch('/api/v1/reviews?area=FINANCE',{headers:{Authorization:'Bearer '+localStorage.token}});return (await r.json()).code}),200);
    console.log('PASS business 401, retry, ADMIN session, protected API');
  }finally{await browser.close()}
}