import assert from 'node:assert/strict';
export async function verify({api,ok,sql,test,open,month,ledger,original}){
  await test('M7 review history authorized, transfer distinct from receipt',async()=>{
    sql(`insert into terminal_warning_record(id,batch_ym,level,terminal,product,review_status,review_note)
      values(950010,'202612','高','合成历史门店','测试品','NEED_EVIDENCE','补证');
      insert into tw.review_history(warning_id,ticket_id,action,actor,note)
        values(950010,null,'REVIEW','qa_sales','凭证待补'),(950010,950010,'TICKET_TRANSFER','qa_supply','合成转派记录')`);
    const url='/terminal-warning/two-invoice/950010/history';
    assert.equal((await api('rep',url)).code,403);
    assert.deepEqual((await ok('finance',url)).map(h=>h.action),['TICKET_TRANSFER','REVIEW']);
    const p=await open('finance','/terminal-review');
    await p.getByPlaceholder('搜索终端 / 产品 / 原因').fill('合成历史门店');
    await p.locator('.ant-segmented').getByText('已复核').click();
    await p.getByText(/复核与处置历史/).click();
    await p.getByText('合成转派记录').waitFor();
  });
  await test('M8 source version changed and legacy unknown',async()=>{
    sql(`insert into kb_document(id,file_name,file_size,file_type,is_deleted,kb_id,minio_path,status,uploaded_by,version,uploaded_at)
      values(949990,'合成新版.pdf',10,'PDF',false,940001,'qa-absent','DONE',920004,3,now())`);
    const url='/kb/940001/documents?document=949990';
    const p=await open('staff',url+'&version=2');
    await p.getByText(/引用记录为 v2，当前文件为 v3/).waitFor();
    await open('staff',url);
    await p.getByText(/旧引用缺少版本记录/).waitFor();
  });
  await test('M9 exact receipt compare, no silent fallback',async()=>{
    const a=await ok('admin','/acceptance/recheck',{});
    const b=await ok('boss','/acceptance/recheck',{});
    assert.notEqual(a.receipt,b.receipt);
    assert.equal((await api('boss','/acceptance/overview?month=2027-13')).code,422);
    const otherMonth=a.month==='2026-11'?'2027-01':'2026-11';
    const other=await ok('boss','/acceptance/overview?receipt='+a.receipt+'&month='+otherMonth);
    assert.equal(other.month,otherMonth);
    assert.equal(other.previous.length,0);
    console.log('M9 period',a.month,'other period',otherMonth,'cross-month receipts',other.previous.length);
    const url='/acceptance/overview?receipt=';
    const old=(await ok('boss',url+a.receipt)).previous;
    assert.equal(old.length,9);
    assert.ok(old.every(r=>r.resource_id===a.receipt && r.username==='qa_admin'));
    assert.equal((await ok('admin',url+'unknown')).previous.length,0);
    assert.equal((await api('staff',url+a.receipt)).code,403);
    console.log('M9 receipts',a.receipt,b.receipt,'summary',b.summary,b.checks.filter(c=>c.status!=='PASS').map(c=>[c.key,c.status,c.value]));
    const p=await open('boss','/acceptance');
    await p.getByText(new RegExp('对照留档.*'+b.receipt)).waitFor();
    await p.locator('.ant-select-selector').filter({has:p.locator('[aria-label="选择对照回执"]')}).click();
    await p.locator('.ant-select-item-option').filter({hasText:a.receipt}).click();
    await p.getByText(new RegExp('对照留档.*'+a.receipt)).waitFor();
    await p.reload();
    await p.getByText(new RegExp('对照留档.*'+a.receipt)).waitFor();
  });
  await test('M10 cross-role immutable evidence',async()=>{
    const order=await ok('region','/sales/orders/991010');
    const invoice=(await ok('finance','/finance/overview?month='+month)).monthReview.find(r=>r.document_no==='DX-CN');
    const delivery=(await ok('supply','/sc/recalls/991010')).customers[0];
    assert.equal(delivery.order_no,order.order_no);
    assert.equal(delivery.delivery_no,order.returns[0].delivery_no);
    assert.equal(order.returns[0].credit_amount,invoice.amount);
    assert.equal(order.returns[0].refund_amount,invoice.compared);
    assert.ok(original && original.includes('DX-CN'));
    assert.equal(ledger(),original);
    console.log('M10',order.order_no,delivery.delivery_no,invoice.document_no,invoice.amount,invoice.compared,'rows unchanged');
  });
}
