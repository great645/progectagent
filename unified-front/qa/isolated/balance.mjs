import assert from 'node:assert/strict';
export async function verify({sql,api,origin}){
  assert.equal(origin,'http://127.0.0.1:31949');
  assert.equal(sql('select current_database()'),'qa_leave');
  const check=async(role,url,data)=>{const r=await api(role,url,data);assert.ok(r.ok,url);return r.data;};
  const month='2027-03';
  sql(`insert into fin_invoice(invoice_no,customer_id,drug_id,amount,cost_amount,paid_amount,issue_date,due_date,status,rep_id,region_id)
      select 'QA-COLLECTION',min(id),1,10000,2000,10000,date '2027-03-03',date '2027-03-15','PAID',920009,(select region_id from sys_user where id=920009) from md_customer;
    insert into perf.bonus_clawback_ledger(rep_id,origin_period,clawback_amount,reason)
      values(920009,'2027-02-01',1,'合成已核准追回')`);
  const generate='/finance/bonus/monthly/generate?month='+month;
  assert.equal((await api('rep',generate,{})).code,403);
  const snapshot=()=>sql(`select bonus_amount,clawback_amount,net_amount,status from perf.monthly_bonus where period_month='2027-03-01' and rep_id=920009`);
  await check('finance',generate,{});
  const first=snapshot();
  const [gross,deducted,net]=first.split('|').map(Number);
  assert.equal(deducted,1);
  assert.equal(gross-deducted,net);
  await check('finance',generate,{});
  assert.equal(snapshot(),first);
  assert.equal(sql("select applied_amount from perf.bonus_clawback_ledger where rep_id=920009 and status='APPLIED' and applied_period='2027-03-01'"),'1.00');
  console.log('PASS M4 sales 10000 collected 10000 cost 2000, gross/deduction/net/status',first,'repeat stable');
  const supplierId=Number(sql('select supplier_id from sc.supplier_qualification group by supplier_id having min(expiry_date)>current_date and count(expiry_date)=count(*) order by supplier_id limit 1'));
  const expired=Number(sql('select supplier_id from sc.supplier_qualification where expiry_date<current_date limit 1'));
  assert.ok(supplierId&&expired);
  const plan=sql(`insert into sc.replenishment_plan(product_id,warehouse_id,current_qty,suggested_qty,basis,status)
    select p.id,1,0,12,'合成补货','SUGGESTED' from sales.product p where p.status='ACTIVE'
    and not exists(select 1 from sc.replenishment_plan r where r.product_id=p.id and warehouse_id=1) order by p.id limit 1 returning id`);
  assert.ok(plan);
  const convert='/sc/replenishment/'+plan+'/to-po';
  const denied=await api('supply',convert,{supplierId:expired,unitCost:10});
  assert.ok([409,422].includes(denied.code));
  assert.equal(sql('select status from sc.replenishment_plan where id='+plan),'SUGGESTED');
  const po=await check('supply',convert,{supplierId,unitCost:10});
  assert.equal(po.status,'CONVERTED');
  assert.equal((await api('supply',convert,{supplierId,unitCost:10})).code,409);
  assert.equal(sql('select po_id from sc.replenishment_plan where id='+plan),String(po.purchaseOrder.order.id));
  console.log('PASS M5 expired supplier blocked, converted once',po.purchaseOrder.order.po_no);
  const id=sql(`insert into fin.ap_payable(payable_no,amount,paid_amount,status,supplier_id) values('QA-AP',120,45,'PARTIAL',${supplierId}) returning id`);
  sql(`insert into fin.ap_payment(payment_no,payable_id,amount,reference) values('QA-AP-RECEIPT',${id},45,'QA-REF')`);
  const path='/finance/ap/payables/'+id;
  assert.equal((await api('rep',path)).code,403);
  const ap=await check('finance',path);
  assert.equal(ap.payments[0].reference,'QA-REF');
  assert.equal(ap.amount-ap.payments[0].amount,75);
  assert.equal(ap.paid_amount,ap.payments[0].amount);
  console.log('PASS M6 synthetic AP QA-AP 120, receipt QA-REF 45, open 75; read only');
}
