import assert from 'node:assert/strict';
import { chromium } from '../../node_modules/.ui-check/node_modules/playwright-core/index.mjs';
export async function verify({api,sql,origin,password}){
  assert.equal(origin,'http://127.0.0.1:31949');
  assert.equal(sql('select current_database()'),'qa_leave');
  const ok=async(...args)=>{const r=await api(...args);assert.ok(r.ok,args[1]+' '+r.message);return r.data};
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
  const errors=[];
  async function check(name,fn){
    try{await fn();console.log('PASS',name);}
    catch(e){errors.push(name);console.log('FAIL',name,e.message.slice(0,320),e.stack.split('\n').filter(l=>l.includes('later.mjs')).slice(0,2));}
  }
  try{
    await check('M7 insufficient evidence cannot close ticket',async()=>{
      sql(`insert into terminal_warning_record(id,batch_ym,level,terminal,product) values(950001,'202612','A','合成终端','验收产品');
        insert into tw.disposal_ticket(id,warning_id,assignee_role,assignee_name,status,note)
        values(950001,950001,'FINANCE','qa_finance','OPEN','合成票据缺证')`);
      const path='/terminal-warning/two-invoice/tickets/950001/close';
      assert.equal((await api('staff',path,{note:'无权'})).code,403);
      assert.equal((await api('finance',path,{note:'  '})).code,422);
      assert.equal(sql('select status from tw.disposal_ticket where id=950001'),'OPEN');
      assert.equal(sql('select count(*) from tw.review_history where ticket_id=950001'),'0');
    });
    await check('M8 citation, dataset, revocation and restoration',async()=>{
      sql(`insert into kb_knowledge_base(id,name,created_by,department_id,is_public,is_deleted,created_at,updated_at)
          values(940011,'合成私有',920004,'QAISO',false,false,now(),now());
        insert into kb_document(id,file_name,file_size,file_type,is_deleted,kb_id,minio_path,status,uploaded_by,version,uploaded_at)
          values(949999,'合成证据.pdf',10,'PDF',false,940001,'qa-absent','DONE',920004,1,now())`);
      assert.equal((await ok('staff','/eval/datasets')).find(k=>k.kbId===940001).questionCount,3);
      assert.equal((await ok('staff','/eval/940001/dataset')).length,3);
      assert.equal((await api('staff','/eval/940011/dataset')).code,403);
      const chat=await ok('staff','/chat/conversations',{mode:'DOC',title:'合成引用核查',kbIds:[940001]});
      const path='/chat/conversations/'+chat.id+'/messages';
      sql(`insert into conversation.chat_message(conversation_id,content,role,created_at,sources) values('${chat.id}','合成答复','ASSISTANT',now(),
        '[{"docName":"合成证据.pdf","kbId":940001,"docId":949999,"excerpt":"可复查合成摘录","pageNum":2}]');
        update conversation.chat_conversation set message_count=1 where id='${chat.id}'`);
      assert.equal((await api('peer',path)).code,404);
      const page=await login('staff','/chat');
      await page.getByText('合成引用核查',{exact:true}).click();
      await page.locator('summary').filter({hasText:'合成证据.pdf'}).click();
      await page.getByText('可复查合成摘录').waitFor();
      await page.getByText('核对来源文档').click();
      await page.locator('tr').filter({hasText:'合成证据.pdf'}).waitFor();
      sql('update kb_knowledge_base set is_public=false where id=940001');
      assert.equal((await api('staff',path)).code,403);
      assert.equal((await api('staff','/kb/940001/documents')).code,403);
      sql('update kb_knowledge_base set is_public=true where id=940001');
      assert.equal((await ok('staff',path)).length,1);
    });
    await check('M9 authorized review receipt and reload',async()=>{
      const url='/acceptance/recheck';
      assert.equal((await api('staff',url,{})).code,403);
      const page=await login('admin','/acceptance');
      await page.getByText('复查并留档').click();
      await page.getByText(/本次回执 CHECK-/).waitFor();
      const key=sql("select resource_id from audit.operation_log where operation='ACCEPTANCE_RECHECK' order by id desc limit 1");
      assert.match(key,/^CHECK-/);
      await page.reload();
      await page.getByText(new RegExp(key)).first().waitFor();
      const review=await ok('boss','/acceptance/overview');
      assert.equal(review.previous.length,9);
      assert.equal(review.previous[0].username,'qa_admin');
      assert.equal(review.schemaVersion,57);
      console.log('M9',key,'summary',review.summary,'non-pass',review.checks.filter(c=>c.status!=='PASS').map(c=>[c.key,c.status,c.value]));
    });
    await check('M10 same instance role checks',async()=>{
      const roles={staff:'/oa/requests?scope=my',lead:'/approvals/center',hr:'/org/overview',supply:'/sc/production-orders',
        finance:'/finance/budget/overview?year=2027',rep:'/sales/orders',region:'/sales/customers',sales:'/sales-perf/overview',
        boss:'/acceptance/overview',admin:'/audit/logs?limit=10'};
      for(const [role,path] of Object.entries(roles)){await ok(role,path);console.log('M10',role,path,'200');}
      assert.equal((await api('rep','/acceptance/overview')).code,403);
      assert.equal((await api('staff','/org/employees/930002/impact')).code,403);
    });
  }finally{await browser.close()}
  assert.deepEqual(errors,[]);
}
