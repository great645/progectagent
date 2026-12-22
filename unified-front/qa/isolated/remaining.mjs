import assert from 'node:assert/strict';
import {chromium} from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';

export async function verify({api,sql,origin,password}){
  assert.equal(sql('select current_database()'),'qa_leave');
  assert.equal(origin,'http://127.0.0.1:31949');
  const ok=async(...args)=>{const r=await api(...args);assert.ok(r.ok,args[1]+' '+r.message);return r.data;};
  const browser=await chromium.launch({channel:'msedge',headless:true});
  const login=async(role,path)=>{
    const page=await browser.newPage({viewport:{width:1500,height:980}});
    page.setDefaultTimeout(15000);
    await page.route('**/*',r=>new URL(r.request().url()).origin===origin?r.continue():r.abort());
    await page.goto(origin+'/login');
    await page.locator('#username').fill('qa_'+role);
    await page.locator('#password').fill(password);
    await page.locator('button[type=submit]').click();
    await page.waitForURL(u=>u.pathname!=='/login');
    await page.goto(origin+path);
    return page;
  };
  const problems=[];
  async function check(stage,fn){
    try {await fn();console.log('PASS',stage);}
    catch(e){console.log('FAIL',stage,e.message.slice(0,350),e.stack.split('\n').filter(l=>l.includes('remaining.mjs')).slice(0,2));problems.push(stage);}
  }
  try{
    await check('M5 BOM, trace, duplicate, recall lock, replenishment',async()=>{
      const orderNo='QA-MO-01',batchNo='QA-FG-01';
      sql(`insert into sc.material_inventory(material_id,warehouse_id,batch_no,quantity,expiry_date,quality_status,status,unit_cost)
        values(1,1,'QA-MAT-01',20,current_date+5,'RELEASED','AVAILABLE',10)`);
      await ok('supply','/sc/production-orders',{productId:1,plannedQty:10,orderNo});
      const report={orderNo,batchNo,reportQty:10};
      assert.equal((await api('staff','/sc/production-reports/bom',report)).code,403);
      const r=await ok('supply','/sc/production-reports/bom',report);
      assert.equal(r.qualityStatus,'PENDING');
      assert.ok(r.consumedMaterials.length);
      const count=()=>sql("select sum(quantity) from sc.material_inventory where material_id=1");
      const after=count();
      assert.equal((await api('supply','/sc/production-reports/bom',report)).code,409);
      assert.equal(count(),after);
      const trace=await ok('supply','/sc/trace/'+batchNo);
      assert.equal(trace.productionMaterials.length,r.consumedMaterials.length);
      assert.equal(trace.productionReports[0].order_no,orderNo);
      console.log('M5 batch',batchNo,'consumed',trace.productionMaterials);
      const recall=await ok('supply','/sc/recalls',{batchNo,reason:'合成质量复核'});
      assert.equal((await api('supply','/sc/recalls/'+recall.task.id+'/close',{})).code,409);
      assert.ok(Array.isArray(await ok('supply','/sc/replenishment')));
      const page=await login('supply','/supply-chain/production?tab=trace&batch='+batchNo);
      await page.getByText('报工用料明细').waitFor();
      await page.getByText(trace.productionMaterials[0].material_batch_no,{exact:true}).first().waitFor();
    });
    await check('M6 budget separation, expense review and duplicate guard',async()=>{
      const path='/finance/budget/overview?year=2027';
      const before=await ok('finance',path);
      if(!before.proposals.length)await ok('finance','/finance/budget/proposals?year=2027',{});
      const after=await ok('finance',path);
      assert.deepEqual(after.budgetLines,before.budgetLines);
      assert.ok(after.proposalLines.length);
      const page=await login('finance','/finance/budget');
      await page.getByText('已入账预算 · 按月核对').waitFor();
      await page.getByText(/最近建议拆分/).waitFor();
      const expense=await ok('finance','/finance/expenses',{departmentCode:'QAISO',category:'OFFICE',amount:123.45});
      const url='/finance/expenses/'+expense.id+'/approve';
      assert.equal((await api('staff',url,{})).code,403);
      await ok('admin',url,{comment:'合成复核'});
      assert.equal((await api('admin',url,{})).code,409);
      assert.equal(sql('select amount from fin_expense where status=\'APPROVED\' and id='+expense.id),'123.45');
      console.log('M6 proposal lines',after.proposalLines.length,'posted',after.budgetLines.length,expense.expenseNo);
    });

  }finally{await browser.close();}
  assert.deepEqual(problems,[]);
}
