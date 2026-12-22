// Windows only. Run in unified-front. Never reuse a database, Redis process or web port.
import {spawn,execFileSync} from 'node:child_process';
import {mkdirSync, mkdtempSync, openSync, closeSync, readFileSync, writeFileSync, existsSync, realpathSync, rmSync} from 'node:fs';
import {join,resolve} from 'node:path';
import {createServer as portProbe} from 'node:net';
import {randomUUID} from 'node:crypto';
import {setTimeout as wait} from 'node:timers/promises';
import {createServer} from 'vite';
import assert from 'node:assert/strict';

const target=resolve('../platform-server/target');
const jar=join(target,'platform-server-1.0.0.jar');
assert.ok(existsSync(jar),'Build the backend with JDK 21 first');
const host='127.0.0.1', pg=55483, redisPort=16396, api=18086, ui=31949;
const origin='http://'+host+':'+ui;
const backend='http://'+host+':'+api;
const bin=process.env.QA_PGBIN || 'D:/PostgreSQL/16/bin';
const java=process.env.QA_JAVA || 'D:/jdks/jdk21/bin/java.exe';
const redis=process.env.QA_REDIS || 'D:/Redis-8.2.2-Windows-x64-msys2-with-Service/redis-server.exe';
for(const port of [pg,redisPort,api,ui]) await new Promise((ok,fail)=>{
  const s=portProbe();s.once('error',fail);s.listen(port,host,()=>s.close(ok));
});
const dir=mkdtempSync(join(target,'check-')), cluster=join(dir,'data');
const password=randomUUID(), user='qa_owner', db='qa_leave';
const env={...process.env,PGHOST:host,PGPORT:String(pg),PGUSER:user,PGPASSWORD:password,PGDATABASE:db,PGCLIENTENCODING:'UTF8'};
for(const key of ['PGSERVICE','PGSERVICEFILE','PGHOSTADDR','PGOPTIONS','SPRING_APPLICATION_JSON','SPRING_CONFIG_LOCATION','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS'])delete env[key];
const opts={cwd:dir,windowsHide:true,env,encoding:'utf8',stdio:['pipe','pipe','pipe']};
function pgRun(cmd,args,stdin=''){
  try {return execFileSync(join(bin,cmd+'.exe'),args,{...opts,...(cmd==='pg_ctl'?{stdio:'ignore'}:{input:stdin}),timeout:60000})?.trim().replaceAll('\r\n','\n');}
  catch(e){throw Error(cmd+' failed: '+String(e.stderr || e.stdout).replaceAll(password,'[redacted]').slice(-700));}
}
const sql=(input)=>pgRun('psql',['-X','-qAt','-v','ON_ERROR_STOP=1','-h',host,'-p',String(pg),'-d',db],input);
function start(file,args,extra,name){
  const log=openSync(join(dir,name+'.log'),'a');
  const p=spawn(file,args,{...opts,env:{...env,...extra},stdio:['ignore',log,log]});
  closeSync(log);
  return p;
}
async function stop(p){
  if (!p || p.exitCode!==null || p.signalCode) return;
  const closed=new Promise(ok=>p.once('exit',ok)); p.kill();await closed;
}
let cache,spring,vite,pgStarted=false;
try {
  const pw=join(dir,'pg-pass');
  writeFileSync(pw,password+'\n');
  pgRun('initdb',['-D',cluster,'-U',user,'--pwfile='+pw,'--auth=scram-sha-256','--encoding=UTF8','--locale=C']);
  rmSync(pw);
  pgRun('pg_ctl',['-D',cluster,'-l',join(dir,'postgres.log'),'-o','-h '+host+' -p '+pg,'-w','start']);
  pgStarted=true;
  pgRun('createdb',['-h',host,'-p',String(pg),db]);
  assert.equal(realpathSync(sql('SHOW data_directory')),realpathSync(cluster));
  assert.equal(sql('SELECT current_database()'),db);
  assert.equal(sql("SELECT count(*) FROM pg_tables WHERE schemaname='public'"),'0');
  console.log('ISOLATED fresh PostgreSQL',pg,db);
  cache=start(redis,['--bind',host,'--port',String(redisPort),'--appendonly','no','--save','','--requirepass',password],{},'redis');
  await wait(850);
  assert.equal(cache.exitCode,null,'Redis startup failed');
  const jdbc='jdbc:postgresql://'+host+':'+pg+'/'+db;
  spring=start(java,['-Dfile.encoding=UTF-8','-jar',jar,'--spring.profiles.active=qa-isolated','--server.address='+host,'--server.port='+api,
    '--spring.datasource.url='+jdbc,'--spring.datasource.username='+user,'--spring.flyway.url='+jdbc,'--spring.flyway.user='+user,
    '--spring.data.redis.host='+host,'--spring.data.redis.port='+redisPort,'--minio.endpoint=http://127.0.0.1:1',
    '--qwen.embedding.endpoint=http://127.0.0.1:1','--reranker.endpoint=http://127.0.0.1:1','--spring.ai.openai.chat.base-url=http://127.0.0.1:1',
    '--spring.ai.openai.base-url=http://127.0.0.1:1','--management.health.redis.enabled=false'],
    {SPRING_DATASOURCE_PASSWORD:password, SPRING_FLYWAY_PASSWORD:password, SPRING_DATA_REDIS_PASSWORD:password,
     SPRING_DATA_REDIS_URL:'redis://:'+password+'@'+host+':'+redisPort, OPENCODE_GO_API_KEY:'qa-offline',QIANWEN_API_KEY:'qa-offline'},'spring');
  const logs=()=>readFileSync(join(dir,'spring.log'),'utf8').replaceAll(password,'[redacted]');
  for(let i=0;i<160;i++){
    await wait(1000);
    if(spring.exitCode!==null)break;
    if(logs().includes('Started ') && logs().includes('Tomcat started on port '+api))break;
  }
  if(spring.exitCode!==null || !logs().includes('Tomcat started on port '+api)){
    console.log(logs().split('\n').filter(l=>/Caused by:|ERROR|Message +:|Location +:|Line +:|Description:|failed!/.test(l)).slice(-12).map(l=>l.slice(0,260)).join('\n'));
    throw Error('Spring startup failed');
  }
  console.log('SPRING',api,'Flyway',sql('SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1'));
  vite=await createServer({server:{host,port:ui,strictPort:true,hmr:false,proxy:Object.fromEntries(['/api','/agent','/auth'].map(path=>[path,{target:backend,changeOrigin:true}]))}});
  for(const item of Object.values(vite.config.server.proxy)) assert.equal(item.target,backend);
  await vite.listen();
  const {run}=await import('./role-supplement.mjs');
  await run({origin,sql,logs});
} catch(e) { console.log('FAIL',String(e.message).slice(-600),String(e.stack).split('\n').filter(l=>l.includes('qa/isolated')).slice(-4));process.exitCode=1; } finally {
  await vite?.close();await stop(spring);await stop(cache);
  if(pgStarted && existsSync(join(cluster,'postmaster.pid')))pgRun('pg_ctl',['-D',cluster,'-m','fast','-w','stop']);
  if(realpathSync(dir)===dir && dir.startsWith(realpathSync(target)+'\\check-') && !existsSync(join(cluster,'postmaster.pid')))rmSync(dir,{recursive:true,force:false});
  console.log('STOPPED isolated services');
}


