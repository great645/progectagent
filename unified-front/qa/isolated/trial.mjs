import assert from 'node:assert/strict';
import {chromium} from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';
import {setTimeout as wait} from 'node:timers/promises';

// Start only through role-run.mjs. The runner owns and disposes of every temporary service.
export async function verify({sql,origin,password,api}){
  assert.equal(origin,'http://127.0.0.1:31949');
  assert.equal(sql('select current_database()'),'qa_leave');
  assert.equal(sql("select version from flyway_schema_history where success order by installed_rank desc limit 1"),'57');
  const check=process.argv.includes('--trial-check');
  const role=check?'all':process.argv.find(a=>a.startsWith('--seat='))?.slice(7);
  const seats=['finance','hr','sales'];
  assert.ok(check || seats.includes(role),'请选择单个岗位 --seat=finance、--seat=hr 或 --seat=sales');
  sql(`begin;
    insert into md_department(id,code,name,type) values (910002,'QANEW','合成调入部门','IT');
    insert into org.employee(id,employee_no,name,department_id,status)
      values(931001,'QA-甲','合成同名',910001,'ACTIVE'),(931002,'QA-乙','合成同名',910001,'ACTIVE');
    insert into sys_user(id,username,display_name,role,region_id,password_hash,created_at,updated_at,pending_promotion)
      select 920014,'qa_next','合成接任',role,region_id,password_hash,now(),now(),false from sys_user where id=920009;
    insert into md_customer(id,code,name,type,status) values(991001,'QA-TRIAL','合成试用门店','TERMINAL','ACTIVE');
    insert into sales.customer_assignment(customer_id,rep_id,region_id,effective_from)
      select 991001,id,region_id,current_date-7 from sys_user where id=920009;
    insert into fin_budget(department_code,period_month,category,budget_amount) values('QAISO','2027-01-01','OFFICE',620);
    commit;`);
  assert.ok((await api('finance','/finance/budget/proposals?year=2027',{})).ok);
  const browser=await chromium.launch({channel:'msedge',headless:check});
  try {
    for(const seat of check?seats:[role]){
      const page=await browser.newPage({viewport:{width:1480,height:920}});
      await page.context().route('**/*',route=>{
        const u=new URL(route.request().url());
        const method=route.request().method();
        const read=method==='GET' && !/\/(chat\/stream|download|export)(\/|$)/.test(u.pathname);
        const allowed=read || (method==='POST' && u.pathname==='/api/v1/auth/login') ||
          (seat==='sales' && method==='POST' && u.pathname==='/api/v1/sales/customers/991001/handoff') ||
          (seat==='hr' && method==='PUT' && /^\/api\/v1\/org\/employees\/(931001|931002|930002)$/.test(u.pathname));
        if(u.origin!==origin || !allowed)return route.abort();
        return route.continue();
      });
      await page.goto(origin+'/login');
      await page.locator('#username').fill('qa_'+seat);
      await page.locator('#password').fill(password);
      await page.locator('button[type=submit]').click();
      await page.waitForURL(u=>u.pathname!=='/login');
      console.log('READY isolated seat',seat);
      if(check){
        if(seat==='finance'){
          const data=(await api('finance','/finance/budget/overview?year=2027')).data;
          assert.ok(data.proposalLines.length && data.budgetLines.some(b=>b.department_code==='QAISO'&&Number(b.budget_amount)===620));
        }
        await exercise({page,seat,sql,origin});
      } else {
        console.log('关闭试用窗口结束，最长 45 分钟。请先记录结果，临时数据会随窗口清理。');
        const until=Date.now()+45*60*1000;
        while(!page.isClosed() && Date.now()<until)await wait(1000);
      }
      if(!page.isClosed())await page.close();
    }
    if(check)console.log('PASS M11 fixtures and automated task checks. No human trial.');
  } finally {await browser.close();}
}

async function exercise({page,seat,sql,origin}) {
  page.setDefaultTimeout(15000);
  const modal=page.locator('.ant-modal:visible');
  const choose=async (id,name)=>{
    const input=modal.locator('#'+id);
    await modal.locator('.ant-select-selector').filter({has:page.locator('#'+id)}).click();
    await input.fill(name);
    await page.locator('.ant-select-item-option:visible').filter({hasText:name}).first().click();
  };
  if(seat==='finance'){
    await page.goto(origin+'/finance/budget');
    await page.locator('tr').filter({hasText:'QAISO'}).filter({hasText:'620'}).first().waitFor();
    await page.reload();
    await page.locator('tr').filter({hasText:'QAISO'}).filter({hasText:'620'}).first().waitFor();
    console.log('PASS Edge budget posted 620 visible after reload');
  }
  if(seat==='hr'){
    await page.goto(origin+'/org');
    const search=page.getByPlaceholder('姓名 / 工号 / 部门 / 岗位 / 上级');
    await search.fill('合成同名');
    await page.locator('tr').filter({hasText:'QA-甲'}).getByText('合成同名').click();
    await page.getByText('维护组织关系',{exact:true}).click();
    await modal.getByText(/未绑定账号/).waitFor();
    await choose('departmentId','合成调入部门');
    await modal.locator('#reason').fill('合成岗位调动');
    await modal.getByText('保存组织关系').click();
    await modal.waitFor({state:'hidden'});
    await page.reload();
    await search.fill('合成同名');
    await page.locator('tr').filter({hasText:'QA-甲'}).filter({hasText:'合成调入部门'}).waitFor();
    await page.locator('tr').filter({hasText:'QA-乙'}).filter({hasText:'验收部门'}).waitFor();
    await search.fill('QA-920002');
    await page.locator('tr').filter({hasText:'QA-920002'}).first().click();
    await page.getByText('维护组织关系',{exact:true}).click();
    await modal.getByText(/HR 核对下属 1 人/).waitFor();
    console.log('PASS Edge HR same-name transfer, refresh and supervisor impact');
  }
  if(seat==='sales'){
    await page.goto(origin+'/sales/tob?tab=customers&customer=QA-TRIAL');
    await page.locator('tr').filter({hasText:'合成试用门店'}).getByText('客户交接').click();
    await choose('ownerId','合成接任');
    await modal.locator('#effectiveFrom').fill(sql('select current_date'));
    await modal.locator('#reason').fill('合成业务调整');
    await modal.getByText('确认交接').click();
    await modal.waitFor({state:'hidden'});
    await page.reload();
    await page.locator('tr').filter({hasText:'合成试用门店'}).filter({hasText:'合成接任'}).waitFor();
    assert.equal(sql('select rep_id from sales.customer_assignment where customer_id=991001 and effective_to is null'),'920014');
    console.log('PASS Edge handoff by representative/date, persisted after reload');
  }
}
