import assert from 'node:assert/strict';
export async function check({page:p,id,shot}){
  const btn=name=>p.locator('button:visible').filter({hasText:name}).first();
  const click=name=>btn(name).click();
  assert.equal(await p.evaluate(()=>document.documentElement.scrollWidth),1366);
  if(id==='finance'){
    await p.locator('.period-warning').waitFor();
    await click('业务办理');
    await p.locator('.ant-dropdown-menu').getByText('工资调整',{exact:true}).waitFor();
    await p.locator('.task-header h1').click();
    await click('查原单');
    await p.locator('.ant-drawer-close').first().click();
    await click('财务复核');
    const drawer=p.locator('.ant-drawer:visible');
    await drawer.getByText('查原单与派单').click();
    await drawer.getByPlaceholder('发票号').waitFor();
    assert.ok(await btn('查证与分析').isDisabled());
    await drawer.locator('summary').first().click();
    await drawer.getByPlaceholder('付款客户编号').waitFor();
    await shot(p,'review1366');
    await drawer.locator('.ant-drawer-close').click();
  }
  if(id==='org'){
    await p.locator('.ant-tree-title').filter({hasText:'财务中心'}).first().click();
    await btn('清除筛选').waitFor();
    await click('清除筛选');
    await click('异动交接');
    await p.locator('.ant-drawer').getByText('办理与历史').waitFor();
  }
  if(id==='stock'){
    await p.locator('.dispatch-panel summary').click();
    await btn('刷新订单').click();
    assert.ok(await btn('按最早效期出库').isDisabled());
    await p.locator('.dispatch-panel summary').click();
    await p.getByPlaceholder('产品、仓库或批号').fill('QA-no-match');
    await p.getByText('0 个批次',{exact:true}).waitFor();
  }
  if(id==='oa'){
    await p.getByText('我发起的',{exact:true}).click();
    await p.locator('.ant-segmented-item-selected').filter({hasText:'我发起的'}).waitFor();
    await p.getByPlaceholder('单号、标题、申请人或类型').fill('QA');
    await click('清除筛选');
    assert.equal(await p.getByPlaceholder('单号、标题、申请人或类型').inputValue(),'');
    await click('发起申请');
    await p.locator('.ant-modal').first().waitFor();
  }
  console.log('PASS actions',id);
}
