import assert from 'node:assert/strict';
import {chromium} from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function verify(ctx){
  const {sql,origin,api,password}=ctx;
  assert.equal(origin,'http://127.0.0.1:31949');
  assert.equal(sql('select current_database()'),'qa_leave');
  const browser=await chromium.launch({channel:'msedge',headless:true});
  const login=async role=>{
    const page=await browser.newPage({viewport:{width:1500,height:980}});
    page.setDefaultTimeout(15000);
    await page.route('**/*',r=>new URL(r.request().url()).origin===origin?r.continue():r.abort());
    await page.goto(origin+'/login');
    await page.locator('#username').fill('qa_'+role);
    await page.locator('#password').fill(password);
    await page.locator('button[type=submit]').click();
    await page.waitForURL(u=>u.pathname!=='/login');
    return page;
  };
  try {
    const staff=await login('staff');
    const old=(await api('staff','/oa/requests?scope=my')).data.find(r=>r.title==='合成待办');
    assert.ok(old.current_approver);
    const tray=page=>page.getByRole('button',{name:'我的工作'}).click();
    await tray(staff);
    await staff.locator('.ant-drawer').getByText('合成待办',{exact:true}).click();
    const search=staff.getByPlaceholder('单号、标题、申请人或类型');
    await staff.waitForFunction(no=>document.querySelector('input[placeholder="单号、标题、申请人或类型"]')?.value===no,old.request_no);
    await staff.reload();
    assert.equal(await search.inputValue(),old.request_no);
    const lead=await login('lead');
    await tray(lead);
    await lead.locator('.ant-drawer a').filter({hasText:old.request_no}).first().click();
    await lead.getByText(old.request_no,{exact:true}).first().waitFor();
    console.log('PASS M2 role inbox, own request, next approver, refresh keeps selection',old.request_no);
    const path='/oa/requests/'+old.id+'/approve';
    assert.ok((await api('lead',path,{decision:'REJECTED',comment:'请补充用途'})).ok);
    await tray(staff);
    await staff.locator('.ant-drawer a').filter({hasText:old.request_no}).first().click();
    await staff.locator('.ant-table-row-expand-icon').first().click();
    await staff.getByText(/请补充用途/).first().waitFor();
    await staff.getByText('按意见重新申请').click();
    await staff.locator('.ant-modal textarea').fill('已补充合成用途');
    await staff.getByRole('button',{name:'提交审批'}).click();
    await staff.getByText(/已受理/).first().waitFor();
    await staff.reload();
    const newNo=await search.inputValue();
    assert.ok(newNo && newNo!==old.request_no);
    const rows=(await api('staff','/oa/requests?scope=my')).data;
    assert.equal(rows.find(r=>r.id===old.id).status,'REJECTED');
    assert.equal(rows.find(r=>r.request_no===newNo).content,'已补充合成用途');
    assert.equal(rows.find(r=>r.request_no===newNo).status,'PENDING');
    console.log('PASS M3 rejection, original retained, corrected submission and refreshed receipt',newNo);
    if(process.argv.includes('--m4') || process.argv.includes('--m10')) await (await import('./m4.mjs')).verify({...ctx,login});
  } finally {await browser.close();}
}
