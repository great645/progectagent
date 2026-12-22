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


  const before=process.argv.includes('--before');
  const shot=async (page,name)=>page.screenshot({path:'../platform-server/target/ux-'+(before?'before-':'')+name+'.png'});
  try{
    for(const [role,url,id] of [['finance','/finance','finance'],['hr','/org','org'],['supply','/supply-chain/inventory','stock'],['staff','/oa','oa']]){
      const page=await open(role,url);
      await page.locator('.task-header').waitFor();
      await page.waitForTimeout(700);
      for(const width of [1366,1920]){
        await page.setViewportSize({width,height:800});
        await page.waitForTimeout(350);
        console.log(id,width,await page.evaluate(()=>[document.documentElement.scrollWidth,Math.round(document.querySelector('.report-page-kpis')?.getBoundingClientRect().top||0),document.querySelectorAll('.task-header button').length]));
        assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width);
        await shot(page,id+width);
      }
      await page.setViewportSize({width:1366,height:800});
      if(!before)try{await (await import('./ux-actions.mjs')).check({page,id,ok,sql,shot})}
      catch(e){console.log('Action error',id,e.message.slice(0,350));await shot(page,'error-'+id);errors.push(id)}
    }
    assert.deepEqual(errors,[]);
    console.log('PASS responsive pages');
  }finally{await browser.close()}
}
