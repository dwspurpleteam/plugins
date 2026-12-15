// Minimal second client on the EXISTING isolated nginx; no production backend/SDK lifecycle framework.
import assert from 'node:assert/strict';
import {readFileSync,writeFileSync,mkdirSync,cpSync,statSync} from 'node:fs';
import {basename,dirname,join,resolve} from 'node:path';
import {tmpdir} from 'node:os';
import {execFileSync} from 'node:child_process';
import {chromium} from 'playwright-core';
const file=resolve(process.argv[2]),scratch=dirname(file),settings=JSON.parse(readFileSync(file,'utf8'));
const {prefix,origin,apiKey}=settings;
assert.match(prefix,/^quiz-platform-[a-f0-9]{8}$/);assert.match(basename(scratch),/^quiz-platform-/);
assert.equal(statSync(dirname(scratch)).ino,statSync(tmpdir()).ino);assert.equal(statSync(dirname(scratch)).dev,statSync(tmpdir()).dev);
assert.ok(new URL(origin).hostname==='127.0.0.1'&&new URL(origin).protocol==='https:');
const docker=(...args)=>execFileSync('docker',args,{encoding:'utf8',maxBuffer:1024*1024});
mkdirSync(join(scratch,'probe-sdk'),{recursive:true});cpSync(new URL('../node_modules/@dwspurpleteam/plugin-frontend-sdk/src/',import.meta.url),join(scratch,'probe-sdk'),{recursive:true});
writeFileSync(join(scratch,'probe.html'),`<!doctype html><html><body><pre id="result">pending</pre><script type="module">
import {init} from '/test-sdk/index.js';
const url=new URL(document.baseURI),sdk=init({hostOrigin:url.origin,activationId:url.searchParams.get('activationId'),pluginId:'probe'});
try {window.probeContexts=[await sdk.getLaunchContext(),await sdk.getLaunchContext()];document.querySelector('#result').textContent='READY';}
catch {document.querySelector('#result').textContent='DENIED';}
addEventListener('pagehide',()=>sdk.destroy(),{once:true});</script></body></html>`);
docker('cp',join(scratch,'probe-sdk','.'),prefix+'-quiz-stage.test:/test/sdk');docker('cp',join(scratch,'probe.html'),prefix+'-quiz-stage.test:/test/probe.html');
const conf=join(scratch,'public.conf'),text=readFileSync(conf,'utf8');
if(!text.includes('location = /test-probe.html')) {
  const manager=JSON.parse(docker('inspect',prefix+'-pluginmanager'))[0].NetworkSettings.Networks[prefix+'-shared'].IPAddress;
  const routes=`location = /test-probe.html{alias /test/probe.html;default_type text/html;}location /test-sdk/{alias /test/sdk/;add_header Access-Control-Allow-Origin null;default_type text/javascript;}location = /probe/control{allow ${manager};deny all;return 200;}location = /probe/health{return 200;} `;
  assert.ok(text.includes('location /v1/plugins{'));writeFileSync(conf,text.replace('location /v1/plugins{',routes+'location /v1/plugins{'));docker('exec',prefix+'-quiz-stage.test','nginx','-s','reload');
}
function service(key,activation,path,grant) {
  const request=['url = "https://quiz-meet-service.vareonix.cc/meet/internal-api/v1/plugin-services/activations/'+activation+path+'"','cacert = "/client/ca.crt"','silent','show-error','max-time = 6','header = "Authorization: Bearer '+readFileSync(join(scratch,'secrets',key),'utf8').trim()+'"','write-out = "\\n%{http_code}"'];
  if(grant)request.push('header = "Content-Type: application/json"','data = '+JSON.stringify(JSON.stringify({accessToken:grant})));
  const requestFile=join(scratch,'probe-request.conf');
  writeFileSync(requestFile,request.join('\n'),{mode:0o600});
  // Match the owner of the private file on POSIX; the production image's UID differs.
  // Only the request and public CA are mounted, never the scratch secrets directory.
  const user=typeof process.getuid==='function'?`${process.getuid()}:${process.getgid()}`:'0:0';
  const response=docker('run','--rm','--user',user,'--network','container:'+prefix+'-quiz','-v',requestFile+':/client/probe-request.conf:ro','-v',join(scratch,'ca.crt')+':/client/ca.crt:ro','--entrypoint','curl','ghcr.io/dwspurpleteam/pluginmanager:612e028c43dcb23dad85f1f470306d19565dd0b9','--config','/client/probe-request.conf');
  return {status:Number(response.trim().split('\n').at(-1)),body:JSON.parse(response.slice(0,response.lastIndexOf('\n'))||'null')};
}
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--no-proxy-server','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--ignore-certificate-errors']});
try {
  const context=await browser.newContext({ignoreHTTPSErrors:true,permissions:['camera','microphone'],viewport:{width:1600,height:1000}}),admin={'x-api-key':apiKey};
  const quizManifest=JSON.parse(readFileSync(new URL('../../manifests/plugin-quiz-1.0.0-manifest-1.1.json',import.meta.url),'utf8'));
  const manifest=structuredClone(quizManifest);
  Object.assign(manifest,{'plugin-id':'probe','plugin-version':'0.0.1',name:'Synthetic probe',description:'Test client only'});manifest.frontend['url-web']=origin+'/test-probe.html';
  Object.assign(manifest.backend,{'health-url':'https://quiz-stage.test/probe/health','control-url':'https://quiz-stage.test/probe/control','initial-state':[],events:{'available-event-types':['call.ended']}});
  const registration=await context.request.post(origin+'/v1/plugins',{data:{id:'probe',name:manifest.name,description:manifest.description}});assert.ok([201,409].includes(registration.status()));
  const version=await context.request.post(origin+'/v1/plugins/probe/versions',{data:manifest});assert.ok([201,409].includes(version.status()),version.status()+' '+await version.text());
  const room=await context.request.post(origin+'/meet/api/v1/rooms',{headers:admin,data:{roomName:'Minimal extensibility smoke'}});assert.equal(room.status(),201);const {roomId}=await room.json();
  const member=await context.request.post(origin+'/meet/api/v1/rooms/'+roomId+'/members',{headers:admin,data:{name:'ProbeModerator',baseRole:'moderator'}});assert.equal(member.status(),201);
  const page=await context.newPage();page.setDefaultTimeout(45000);const launches=new Map();
  page.on('response',async r=>{if(r.url().endsWith('/launch-context')&&r.status()===200){const c=await r.json();launches.set(c.pluginId,c);}});
  await page.goto(origin+'/meet/room/'+roomId+'?secret='+(await member.json()).memberId);await page.locator('#participant-name-submit').click();await page.locator('#join-button').click();await page.getByTestId('plugins-button').first().click();
  async function activate(name,version){const row=page.locator('article.plugin-row').filter({hasText:name});await row.locator('button').last().click();await row.locator('select').selectOption(version);await row.locator('button').last().click();return row;}
  const probeRow=await activate('Synthetic probe','0.0.1'),frame=page.frameLocator('iframe[title="Synthetic probe"]');await frame.getByText('READY',{exact:true}).waitFor();
  const probe=await (await page.locator('iframe[title="Synthetic probe"]').elementHandle()).contentFrame(),contexts=await probe.evaluate(()=>window.probeContexts);
  assert.equal(contexts.length,2);assert.notEqual(contexts[0].accessToken,contexts[1].accessToken);
  for(const c of contexts){assert.equal(c.pluginId,'probe');assert.equal(c.apiBaseUrl,origin+'/different-prefix');assert.equal(c.activationId,contexts[0].activationId);}
  const quizRow=await activate(quizManifest.name,quizManifest['plugin-version']);await page.frameLocator(`iframe[title=${JSON.stringify(quizManifest.name)}]`).getByRole('button',{name:'Создать вручную',exact:true}).waitFor();
  const a=launches.get('quiz'),b=contexts[1];assert.ok(a);assert.notEqual(a.activationId,b.activationId);assert.equal(a.runtimeCallId,b.runtimeCallId);
  assert.equal(service('probe-service-key',b.activationId,'/grants/verify',b.accessToken).status,200);
  assert.equal(service('probe-service-key',a.activationId,'/grants/verify',a.accessToken).status,404);
  assert.equal(service('meet-service-key',b.activationId,'/grants/verify',b.accessToken).status,404);
  for(const path of ['/roster','/lifecycle'])assert.equal(service('meet-service-key',b.activationId,path).status,404);
  assert.equal(service('probe-service-key',b.activationId,'/roster').status,403);
  await quizRow.locator('button').last().click();await page.locator(`iframe[title=${JSON.stringify(quizManifest.name)}]`).waitFor({state:'detached'});
  assert.equal(service('meet-service-key',a.activationId,'/lifecycle').status,200);
  await probeRow.locator('button').last().click();await page.locator('iframe[title="Synthetic probe"]').waitFor({state:'detached'});
  writeFileSync(file+'.extensibility-result',JSON.stringify({result:'PASS',checks:['actual Manager/Registry selection','second pluginId and same-origin different-prefix','published SDK bootstrap and refresh','cross-plugin grants denied both ways','foreign roster/lifecycle denied','missing scope denied','own stopped lifecycle'],fixture:'nginx200 control/health only; no second production backend'}));
  console.log('PASS: minimal probe on actual Meet/Manager/Registry, SDK refresh, credential/activation isolation and scopes');
} finally {await browser.close();}
