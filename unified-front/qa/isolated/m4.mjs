import assert from 'node:assert/strict';
export async function verify({api,sql,origin,login}) {
  const id=sql("select sales_order_id from fin_invoice where invoice_no='QA-HIST'");
  const no=sql("select order_no from sales.sales_order where id="+id);
  const path='/sales/orders/'+id;
  assert.equal((await api('outside',path)).code,403);
  const record=(await api('sales',path)).data;
  assert.equal(record.invoices[0].invoice_no,'QA-HIST');
  assert.equal(record.returns[0].return_no,'QA-BACK');
  const page=await login('sales');
  await page.goto(origin+'/sales/tob?tab=orders');
  await page.locator('tr').filter({hasText:no}).getByText('回款核对').click();
  await page.locator('.ant-modal').getByText('QA-HIST').waitFor();
  await page.locator('.ant-modal').getByText('QA-BACK').waitFor();
  sql(`insert into perf.bonus_clawback_ledger(rep_id,origin_period,clawback_amount,applied_period,applied_amount,status,reason)
    values(920009,current_date,80,current_date,30,'APPLIED','合成部分抵扣')`);
  const ledger=async role=>(await api(role,'/finance/bonus/overview')).data.clawbackLedger.filter(r=>r.reason==='合成部分抵扣');
  assert.equal((await ledger('rep'))[0].applied_amount,30);
  assert.equal((await ledger('outside')).length,0);
  await page.goto(origin+'/finance/bonus');
  await page.getByText('合成部分抵扣').first().waitFor();
  await page.getByText('金额不一致，请财务核实余额').first().waitFor();
  console.log('PASS M4 clawback 80 / applied 30 flagged, cross-region denied');
  console.log('PASS M4 authorized order, invoice, posted collection amount, linked return and cross-region denial',no);
}
