// The runner owns a fresh local cluster, a random password and a disposable backup directory.
import assert from 'node:assert/strict';
import {join} from 'node:path';
import {statSync} from 'node:fs';

const fixture=`
BEGIN;
INSERT INTO org.employee (employee_no,name,status,job_level)
VALUES ('QA-OLD-EMP','QA历史收款人','ACTIVE','P5');
INSERT INTO fin.payroll_adjustment
  (adjustment_no,employee_id,period_month,adjustment_type,direction,amount,reason,status,source_type,source_id)
SELECT 'QA-OLD-ADJ',id,DATE '2025-02-01','SALARY','INCOME',345.67,'历史补发','APPROVED','QA_HISTORY',980001
FROM org.employee WHERE employee_no='QA-OLD-EMP';
INSERT INTO fin.payroll_batch(batch_no,period_month,total_amount,line_count,status,paid_by,paid_at)
VALUES ('QA-OLD-PAY','2025-02-01',345.67,1,'PAID','QA财务','2025-02-05');
INSERT INTO fin.payroll_batch_line(batch_id,employee_id,amount,payee,source_type,source_id,category)
SELECT b.id,a.employee_id,a.amount,'QA历史收款人','ADJUSTMENT',a.id,'SALARY'
FROM fin.payroll_batch b CROSS JOIN fin.payroll_adjustment a
WHERE b.batch_no='QA-OLD-PAY' AND a.adjustment_no='QA-OLD-ADJ';
INSERT INTO fin.ap_payable(payable_no,amount,paid_amount,status)
VALUES ('QA-OLD-AP',98.76,98.76,'PAID');
INSERT INTO fin.ap_payment(payment_no,payable_id,amount,reference)
SELECT 'QA-OLD-AP-PAY',id,98.76,'QA-ORIGINAL-REF' FROM fin.ap_payable WHERE payable_no='QA-OLD-AP';
INSERT INTO sc.return_order (return_no,original_delivery_id,terminal,product_id,batch_no,quantity,
                             reason,status,refund_amount,finance_status,finance_reference)
SELECT 'QA-OLD-RET',d.id,'QA历史客户',o.product_id,b.batch_no,1,'历史退货','CLOSED',12.34,'REVERSED','QA-OLD-CN'
FROM sc.outbound_delivery d JOIN sales.sales_order o ON o.id=d.sales_order_id
JOIN sc.outbound_delivery_batch b ON b.delivery_id=d.id WHERE d.status='DELIVERED' ORDER BY d.id,b.id LIMIT 1;
INSERT INTO sc.return_order(return_no,quantity,reason,status,finance_status)
VALUES ('QA-OLD-UNKNOWN',1,'原单待核实','QUARANTINE','PENDING');
COMMIT;`;

const tables={
  'fin.payroll_adjustment':[], 'fin.payroll_batch':['receipt_reference','receipt_amount','receipt_user_id','released_lines'],
  'fin.payroll_batch_line':[], 'fin.ap_payable':[], 'fin.ap_payment':['receipt_key'],
  'sc.return_order':['outbound_batch_id','request_key'], 'sc.outbound_delivery':[], 'sc.outbound_delivery_batch':[],
  'sales.sales_order':[], 'fin.credit_note':[]
};
function snapshot(query){
  return query(Object.entries(tables).map(([table,ignore])=>{
    const old=ignore.reduce((s,k)=>s+" - '"+k+"'","to_jsonb(t)");
    return "SELECT '"+table+"' AS name,count(*),md5(coalesce(string_agg(("+old+")::text,',' ORDER BY id),'')) FROM "+table+" t";
  }).join(' UNION ALL ')+' ORDER BY name');
}
const history="SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1";
const countNew=`SELECT count(*) FROM information_schema.columns WHERE
  (table_schema='fin' AND table_name='payroll_batch' AND column_name IN ('receipt_reference','receipt_amount','receipt_user_id','released_lines'))
  OR (table_schema='fin' AND table_name='ap_payment' AND column_name='receipt_key')
  OR (table_schema='sc' AND table_name='return_order' AND column_name IN ('outbound_batch_id','request_key'))`;
function sample(query){
  assert.equal(query(`SELECT b.status,b.total_amount,l.payee,l.amount,a.adjustment_no,e.employee_no
    FROM fin.payroll_batch b JOIN fin.payroll_batch_line l ON b.id=l.batch_id
    JOIN fin.payroll_adjustment a ON a.id=l.source_id AND a.employee_id=l.employee_id
    JOIN org.employee e ON e.id=l.employee_id WHERE b.batch_no='QA-OLD-PAY'`),
    'PAID|345.67|QA历史收款人|345.67|QA-OLD-ADJ|QA-OLD-EMP');
  assert.equal(query(`SELECT r.status,r.refund_amount,r.finance_reference,d.sales_order_id IS NOT NULL
    FROM sc.return_order r JOIN sc.outbound_delivery d ON d.id=r.original_delivery_id WHERE return_no='QA-OLD-RET'`),
    'CLOSED|12.34|QA-OLD-CN|t');
  assert.equal(query("SELECT status,original_delivery_id IS NULL FROM sc.return_order WHERE return_no='QA-OLD-UNKNOWN'"),'QUARANTINE|t');
  assert.equal(query("SELECT amount,reference FROM fin.ap_payment WHERE payment_no='QA-OLD-AP-PAY'"),'98.76|QA-ORIGINAL-REF');
}
export async function drill({sql,pgRun,dir,host,pg,db,startAt,stopApp}){
  assert.equal(host,'127.0.0.1');
  assert.equal(sql("SELECT current_database() || ':' || inet_server_port()"),'qa_leave:55483');
  assert.equal(sql("SELECT count(*) FROM pg_tables WHERE schemaname='public'"),'0');
  await startAt(55);
  await stopApp();
  assert.equal(sql(history),'55');
  assert.equal(sql(countNew),'0');
  sql(fixture);
  sample(sql);
  const before=snapshot(sql);
  const backup=join(dir,'synthetic-v55.dump');
  const args=['-h',host,'-p',String(pg)];
  pgRun('pg_dump',[...args,'-Fc','--file',backup,db]);
  assert.ok(statSync(backup).size>0);
  console.log('V55 fixtures and pg_dump OK, payroll 345.67 AP 98.76 return 12.34 plus unlinked return');
  await startAt(57);
  await stopApp();
  assert.equal(sql(history),'57');
  assert.equal(sql(countNew),'7');
  sample(sql);
  assert.equal(snapshot(sql),before);
  assert.equal(sql(`SELECT (SELECT count(*) FROM fin.payroll_batch WHERE receipt_reference IS NOT NULL
      OR receipt_user_id IS NOT NULL OR receipt_amount IS NOT NULL OR released_lines IS NOT NULL)
    + (SELECT count(*) FROM sc.return_order WHERE outbound_batch_id IS NOT NULL OR request_key IS NOT NULL)
    + (SELECT count(*) FROM fin.ap_payment WHERE receipt_key IS NOT NULL)`),'0');
  console.log('PASS V55 -> V57 10 tables unchanged, no invented evidence, 7 new columns');
  const restored='qa_restore';
  pgRun('createdb',[...args,'-T','template0',restored]);
  pgRun('pg_restore',[...args,'--exit-on-error','--single-transaction','-d',restored,backup]);
  const query=input=>pgRun('psql',['-X','-qAt','-v','ON_ERROR_STOP=1',...args,'-d',restored],input);
  assert.equal(query('SELECT current_database()'),restored);
  assert.equal(query(history),'55');
  assert.equal(query(countNew),'0');
  assert.equal(snapshot(query),before);
  sample(query);
  assert.equal(sql(history),'57');
  console.log('PASS restored V55 into independent qa_restore, original test DB remains V57. Counts and ordered row digests match.');
}
