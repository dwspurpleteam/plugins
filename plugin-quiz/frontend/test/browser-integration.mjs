// Test-only HTTPS Meet bridge + proxy. The Java test supplies real REST/SSE/JDBC services;
// Meet verification is a fixture. This does not claim a deployed platform E2E.
import assert from 'node:assert/strict';
import https from 'node:https';
import http from 'node:http';
import {readFileSync, writeFileSync, renameSync, mkdtempSync, rmSync, existsSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join, resolve, extname, dirname} from 'node:path';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {chromium} from 'playwright-core';
import Ajv2020 from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';

const [backendPort,activationId,authFile] = process.argv.slice(2);
const root = fileURLToPath(new URL('../dist/',import.meta.url));
const scratch = mkdtempSync(join(tmpdir(),'quiz-browser-'));
const openssl = process.platform === 'win32'
  ? resolve(dirname(execFileSync('where.exe',['git'],{encoding:'utf8'}).trim().split(/\r?\n/)[0]),'../usr/bin/openssl.exe') : 'openssl';
let server, browser, contexts=[];
let holdLibrary=null, rejectEvents=false;
const activeEvents=new Set();
function authorization(flags){writeFileSync(authFile+'.next',JSON.stringify(flags));renameSync(authFile+'.next',authFile);}
const diagnostics=[];
try {
  execFileSync(openssl,['req','-x509','-newkey','rsa:2048','-nodes','-keyout',join(scratch,'key.pem'),'-out',join(scratch,'cert.pem'),'-days','1','-subj','/CN=localhost','-addext','subjectAltName=DNS:localhost'],{stdio:'ignore'});
  const ajv = new Ajv2020({strict:false,allErrors:true}); addFormats(ajv);
  const api = JSON.parse(readFileSync(new URL('../../contracts/v1/browser.openapi.json',import.meta.url),'utf8'));
  ajv.addSchema(api,'urn:quiz:browser');
  const validators = {speaker:ajv.compile({$ref:'urn:quiz:browser#/components/schemas/ParticipantSnapshot'}),moderator:ajv.compile({$ref:'urn:quiz:browser#/components/schemas/ModeratorSnapshot'})};
  const eventValidator = ajv.compile(JSON.parse(readFileSync(new URL('../../contracts/v1/events.schema.json',import.meta.url),'utf8')));
  let contractError = null;
  server = https.createServer({key:readFileSync(join(scratch,'key.pem')),cert:readFileSync(join(scratch,'cert.pem'))},(req,res)=>{
    const url = new URL(req.url,'https://localhost');
    if(url.pathname.startsWith('/apps/plugin-quiz/api/')) {
      if(url.pathname.endsWith('/events')) {
        if(rejectEvents){res.writeHead(503);res.end();return;}
        activeEvents.add(res);res.on('close',()=>activeEvents.delete(res));
      }
      const proxy = http.request({hostname:'localhost',port:backendPort,path:req.url.replace('/apps/plugin-quiz',''),method:req.method,headers:req.headers},incoming=>{
        if(holdLibrary && req.method==='GET' && url.pathname.endsWith('/library/templates')) {
          const held=holdLibrary;holdLibrary=null;const chunks=[];
          incoming.on('data',chunk=>chunks.push(chunk));incoming.on('end',async()=>{held.ready();await held.release;if(!res.destroyed){res.writeHead(incoming.statusCode,incoming.headers);res.end(Buffer.concat(chunks));}});return;
        }
        if (url.pathname.endsWith('/events')) {
          let buffer='';incoming.on('data',chunk=>{buffer+=chunk.toString();let boundary;
            while((boundary=buffer.indexOf('\n\n'))>=0){const frame=buffer.slice(0,boundary);buffer=buffer.slice(boundary+2);const data=frame.split('\n').filter(line=>line.startsWith('data:')).map(line=>line.slice(5)).join('\n');
              if(data)try{if(!eventValidator(JSON.parse(data)))contractError=JSON.stringify(eventValidator.errors);}catch{contractError='Invalid SSE JSON';}}
          });
        }
        res.writeHead(incoming.statusCode,incoming.headers); incoming.pipe(res);
      });
      proxy.on('error',()=>{if(!res.headersSent)res.writeHead(503);res.end();});req.pipe(proxy);res.on('close',()=>proxy.destroy());return;
    }
    if(url.pathname.startsWith('/test-sdk/')) {
      const name=url.pathname.slice('/test-sdk/'.length);
      if(!/^[a-z-]+\.js$/.test(name)){res.writeHead(404);res.end();return;}
      res.setHeader('content-type','text/javascript');res.setHeader('Access-Control-Allow-Origin','null');
      res.end(readFileSync(new URL('../node_modules/@dwspurpleteam/plugin-frontend-sdk/src/'+name,import.meta.url)));return;
    }
    if(url.pathname==='/redirect-entry') {res.writeHead(302,{Location:'/untrusted'});res.end();return;}
    if(url.pathname==='/untrusted' || url.pathname==='/probe/') {
      const probe=url.pathname==='/probe/';
      res.setHeader('content-type','text/html');res.end(`<script type="module">
        import {init} from '/test-sdk/index.js';
        const sdk=init({hostOrigin:location.origin==='null'?new URL(document.baseURI).origin:location.origin,activationId:'${activationId}',pluginId:'${probe?'probe':'quiz'}',timeoutMs:1000});
        try { const a=await sdk.getLaunchParams(); const b=await sdk.getLaunchParams(); parent.postMessage({type:'${probe?'probe-ready':'attacker-grant'}',pluginId:b.pluginId,apiBaseUrl:b.apiBaseUrl},new URL(document.baseURI).origin); }
        catch {parent.postMessage({type:'attack-denied'},new URL(document.baseURI).origin);}
      </script>`);return;
    }
    if(url.pathname === '/host') {
      const actor=url.searchParams.get('actor')==='moderator'?'moderator':'speaker';
      const probe=url.searchParams.has('probe');const pluginId=probe?'probe':'quiz';
      const entry=origin+(url.searchParams.has('redirect')?'/redirect-entry':probe?'/probe/':'/apps/plugin-quiz/')+'?activationId='+activationId;
      const context={schemaVersion:2,pluginId,activationId,roomId:'room',runtimeCallId:'call',call:{id:'call',name:'Quiz'},user:{id:actor,displayName:actor,isGuest:false},subjectId:actor,
        identity:{kind:'account',identified:true},platformRole:actor==='moderator'?'moderator':'speaker',platformPermissions:{meetingJoin:true},
        apiBaseUrl:origin+(probe?'/apps/probe/api/v1':'/apps/plugin-quiz/api/v1'),session:{id:'device-'+actor},
        accessToken:(actor==='moderator'?'a':'b').repeat(43),expiresAt:new Date(Date.now()+180000).toISOString()};
      res.setHeader('content-type','text/html');res.end(`<iframe title="quiz" sandbox="allow-scripts allow-downloads" src="${entry}"></iframe><script>
        const frame=document.querySelector('iframe');const context=${JSON.stringify(context)};const entry=${JSON.stringify(entry)};
        let proof,loading;window.grants=0;window.attackerGrants=0;window.bootstrapFailures=0;window.probeResult=null;
        addEventListener('message',async e=>{
          if(e.source!==frame.contentWindow||e.origin!=='null')return;
          if(e.data?.type==='attacker-grant'){window.attackerGrants++;return;}
          if(e.data?.type==='probe-ready'){window.probeResult=e.data;return;}
          if(e.data?.type!=='PluginGetLaunchParams'||e.data.activationId!==context.activationId||e.ports.length!==1)return;
          const port=e.ports[0];
          if(!proof||e.data.documentNonce!==proof){
            port.close();if(loading)return;loading=true;
            try {
              const response=await fetch(entry,{redirect:'error',credentials:'omit',cache:'no-store'});
              if(!response.ok||response.url!==entry)throw Error('entry mismatch');
              const html=await response.text();const doc=new DOMParser().parseFromString(html,'text/html');
              doc.querySelectorAll('base,meta[name=plugin-document-nonce]').forEach(x=>x.remove());
              const base=doc.createElement('base');base.href=entry;doc.head.prepend(base);
              proof=btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).replaceAll('+','-').replaceAll('/','_').replaceAll('=','');
              const meta=doc.createElement('meta');meta.name='plugin-document-nonce';meta.content=proof;doc.head.append(meta);
              frame.srcdoc='<!doctype html>'+doc.documentElement.outerHTML;
            }catch{window.bootstrapFailures++;}finally{loading=false;}return;
          }
          window.grants++;port.postMessage({type:'PluginGetLaunchParamsResult',schemaVersion:2,requestId:e.data.requestId,nonce:e.data.nonce,data:context});port.close();
        });</script>`);return;
    }
    const name = url.pathname === '/apps/plugin-quiz/' ? 'index.html' : url.pathname.replace('/apps/plugin-quiz/','');
    const path = resolve(root,name);
    if(!path.startsWith(resolve(root)+ (process.platform === 'win32'?'\\':'/')) || !existsSync(path)){res.writeHead(404);res.end();return;}
    res.setHeader('Access-Control-Allow-Origin','null');
    res.setHeader('content-type',extname(path)==='.js'?'text/javascript':extname(path)==='.css'?'text/css':'text/html');res.end(readFileSync(path));
  });
  await new Promise(resolve=>server.listen(0,'localhost',resolve));
  const origin='https://localhost:'+server.address().port;
  browser=await chromium.launch({channel:'chrome',headless:true,args:['--no-sandbox']});
  for(const actor of ['moderator','speaker']) {
    const context=await browser.newContext({ignoreHTTPSErrors:true,acceptDownloads:true});contexts.push(context);
    const page=await context.newPage();
    page.on('pageerror',error=>diagnostics.push(error.message));
    page.on('console',message=>{if(message.type()==='error')diagnostics.push(message.text());});
    page.on('requestfailed',request=>diagnostics.push(request.url()+': '+request.failure()?.errorText));
    page.on('response',async response=>{if(response.url().includes('/state')&&response.status()===200){try{const value=await response.json();const validate=validators[value.role];if(!validate || !validate(value))contractError=JSON.stringify(validate?.errors ?? 'Unknown server role');}catch{}}});
    await page.goto(origin+'/host?actor='+actor);
  }
  const m=contexts[0].pages()[0].frameLocator('iframe'), p=contexts[1].pages()[0].frameLocator('iframe');
  await m.getByRole('button',{name:'Создать вручную',exact:true}).click();
  await m.getByLabel('Название викторины').fill('Browser quiz');
  await m.getByRole('button',{name:'Добавить вопрос',exact:true}).click();
  await m.getByLabel('Вопрос 1',{exact:true}).fill('A real question');
  await m.getByLabel('Вариант 1',{exact:true}).fill('Correct answer');await m.getByLabel('Вариант 2',{exact:true}).fill('Other answer');
  await m.getByLabel('Верный вариант 1',{exact:true}).check();
  await m.getByRole('button',{name:'К правилам',exact:true}).click();
  await m.getByRole('button',{name:'Сохранить викторину',exact:true}).click();
  await m.getByRole('button',{name:'Запустить викторину',exact:true}).click();
  await p.getByRole('radio',{name:'Correct answer',exact:true}).check();
  await p.getByRole('button',{name:'Подтвердить',exact:true}).click();
  await p.getByText('✓ Ответ принят',{exact:true}).waitFor();
  const started=Date.now();
  await m.getByText('1 / 2',{exact:true}).waitFor();
  console.log('participant commit -> moderator visible <= '+(Date.now()-started)+'ms after participant ACK observed');
  assert.equal(await p.getByText('Итоговая статистика').count(),0);
  await m.getByRole('radio',{name:'Correct answer',exact:true}).check();await m.getByRole('button',{name:'Подтвердить',exact:true}).click();
  await m.getByText('2 / 2',{exact:true}).waitFor();
  await m.getByRole('button',{name:'Закрыть вопрос',exact:true}).click();
  await m.getByRole('button',{name:'Завершить викторину',exact:true}).click();
  await p.getByText('Ваш результат: 1 / 1 · 100%',{exact:true}).waitFor();
  await m.getByRole('heading',{name:'Итоговая статистика · 100%',exact:true}).waitFor();
  const participantPage=contexts[1].pages()[0],localCommands=[];
  const observe=request=>{if(request.method()==='POST'&&/\/(commands|answers)$/.test(new URL(request.url()).pathname))localCommands.push(request.url());};
  participantPage.on('request',observe);await p.getByRole('button',{name:'Продолжить',exact:true}).click();
  await p.getByText('Просмотрите итоги викторины ниже.',{exact:true}).waitFor();
  assert.deepEqual(localCommands,[]);participantPage.off('request',observe);
  await contexts[1].pages()[0].reload();
  await p.getByText('Ваш результат: 1 / 1 · 100%',{exact:true}).waitFor();
  // Import into the shared library, edit an existing definition and retain IDs after deletion.
  await m.getByRole('button',{name:'К панели',exact:true}).click();
  await m.getByRole('button',{name:'Создать шаблон',exact:true}).click();
  await m.getByRole('button',{name:'Импорт из JSON',exact:true}).click();
  const imported={title:'Browser template',questions:[
    {text:'Discard question',multiple:false,options:['Drop A','Drop B'],correct:[]},
    {text:'Retained timed question',multiple:false,options:['Discard option','Retained correct','Retained other'],correct:[1]},
  ],rules:{mode:'question',seconds:3,allowChange:true,reveal:'question'}};
  await m.locator('input[type=file]').setInputFiles({name:'template.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(imported))});
  await m.getByRole('button',{name:'Сохранить викторину',exact:true}).click();
  await m.getByRole('button',{name:'К панели',exact:true}).click();
  const template=m.locator('section').filter({has:m.getByRole('heading',{name:'Browser template · READY',exact:true})});
  await template.getByRole('button',{name:'Редактировать',exact:true}).waitFor();
  const page=contexts[0].pages()[0];
  const documentResponse=page.waitForResponse(r=>r.request().method()==='GET' && /\/library\/templates\/[^/?]+$/.test(new URL(r.url()).pathname));
  await template.getByRole('button',{name:'Редактировать',exact:true}).click();
  const original=await (await documentResponse).json();
  await m.locator('.row').filter({hasText:'Discard question'}).getByRole('button',{name:'Удалить',exact:true}).click();
  await m.locator('.row').filter({hasText:'Retained timed question'}).getByRole('button',{name:'Редактировать',exact:true}).click();
  await m.getByRole('button',{name:'Удалить вариант 1',exact:true}).click();
  await m.getByRole('button',{name:'К правилам',exact:true}).click();
  const updateRequest=page.waitForRequest(r=>r.method()==='PUT' && r.url().includes('/library/templates/'));
  await m.getByRole('button',{name:'Сохранить викторину',exact:true}).click();
  const update=(await updateRequest).postDataJSON().definition;
  assert.equal(update.questions[0].id,original.definition.questions[1].id);
  assert.deepEqual(update.questions[0].options.map(o=>o.id),original.definition.questions[1].options.slice(1).map(o=>o.id));
  await m.getByRole('button',{name:'К панели',exact:true}).click();
  const exported=contexts[0].pages()[0].waitForEvent('download');
  await template.getByRole('button',{name:'Экспорт',exact:true}).click();
  const portableFile=JSON.parse(readFileSync(await (await exported).path(),'utf8'));
  assert.equal(portableFile.questions.length,1);assert.equal(portableFile.questions[0].text,'Retained timed question');
  assert.deepEqual(portableFile.questions[0].correct,[0]);assert.equal(portableFile.questions[0].id,undefined);
  await template.getByRole('button',{name:'Использовать',exact:true}).click();
  await m.getByRole('button',{name:'Запустить викторину',exact:true}).click();
  await p.getByRole('heading',{name:'Retained timed question',exact:true}).waitFor();
  await p.locator('time').waitFor();
  await p.getByText('Ваш результат: 0 / 1 · 0%',{exact:true}).waitFor();
  await m.getByRole('heading',{name:'Итоговая статистика · 0%',exact:true}).waitFor();
  await p.getByText('1. Retained timed question',{exact:true}).click();
  await p.getByText('Время ответа истекло.',{exact:true}).waitFor();
  // Hold a privileged library response across a real backend role change, then release it.
  await m.getByRole('button',{name:'К панели',exact:true}).click();
  let release,ready;const held=new Promise(resolve=>ready=resolve);holdLibrary={ready,release:new Promise(resolve=>release=resolve)};
  await m.getByRole('button',{name:'Обновить библиотеку',exact:true}).click();await held;
  authorization({demote:true});
  await m.locator('.chip b').filter({hasText:'Участник'}).waitFor();release();
  assert.equal(await m.getByRole('heading',{name:'Библиотека комнаты',exact:true}).count(),0);
  assert.equal(await m.getByRole('heading',{name:'Browser template · READY',exact:true}).count(),0);
  authorization({demote:true,revoked:true});
  await m.getByRole('heading',{name:/Подключение к звонку/}).waitFor();
  assert.equal(await m.locator('.metrics').count(),0);assert.equal(await m.getByRole('button',{name:'Использовать',exact:true}).count(),0);
  authorization({});
  await m.getByRole('heading',{name:'Итоговая статистика · 0%',exact:true}).waitFor();
  // Drop both streams and refuse reconnects. Safety polling must still carry a new timed run.
  rejectEvents=true;for(const response of activeEvents)response.destroy();
  await m.getByRole('button',{name:'К панели',exact:true}).click();
  await template.getByRole('button',{name:'Использовать',exact:true}).click();
  await m.getByRole('button',{name:'Запустить викторину',exact:true}).click();
  await p.getByRole('heading',{name:'Викторина',exact:true}).waitFor();
  await p.getByRole('heading',{name:'Викторина завершена',exact:true}).waitFor();
  await m.getByRole('heading',{name:'Итоговая статистика · 0%',exact:true}).waitFor();
  // Production build cannot opt into the development business-state simulator.
  const standalone=await contexts[1].newPage();await standalone.goto(origin+'/apps/plugin-quiz/?demo');
  await standalone.getByRole('heading',{name:'Запустите викторину из звонка Meet',exact:true}).waitFor();await standalone.close();
  // Actual browser navigation, redirect and same-origin/different-prefix client checks.
  const navigation=await contexts[1].newPage();await navigation.goto(origin+'/host');
  await navigation.waitForFunction(()=>window.grants>0);
  await navigation.locator('iframe').evaluate(frame=>{frame.removeAttribute('srcdoc');frame.src='/untrusted';});
  await navigation.waitForFunction(()=>document.querySelector('iframe').srcdoc.includes('plugin-document-nonce'));
  assert.equal(await navigation.evaluate(()=>window.attackerGrants),0);
  const redirected=await contexts[1].newPage();await redirected.goto(origin+'/host?redirect');
  await redirected.waitForFunction(()=>window.bootstrapFailures>0);
  assert.equal(await redirected.evaluate(()=>window.grants),0);assert.equal(await redirected.evaluate(()=>window.attackerGrants),0);
  const probe=await contexts[1].newPage();await probe.goto(origin+'/host?probe');
  await probe.waitForFunction(()=>window.probeResult!==null);
  assert.equal((await probe.evaluate(()=>window.probeResult)).pluginId,'probe');
  assert.equal((await probe.evaluate(()=>window.probeResult)).apiBaseUrl,origin+'/apps/probe/api/v1');
  assert.ok(await probe.evaluate(()=>window.grants>=2));
  assert.equal(contractError,null,contractError);
  console.log('PASS: independent opaque sandbox browsers + published SDK + real REST/SSE/PostgreSQL; Meet remains a test fixture');
} catch(error) {
  console.error(diagnostics.join('\n'));
  for (const context of contexts) for (const page of context.pages()) for (const frame of page.frames()) {
    if (frame.url().includes('/apps/plugin-quiz/')) console.error('Quiz rendered text:', await frame.locator('body').innerText().catch(()=>'unavailable'));
  }
  console.error(error.message);process.exitCode=1;
} finally {
  for(const context of contexts)await context.close();await browser?.close();
  if(server)await new Promise(resolve=>server.close(resolve));rmSync(scratch,{recursive:true,force:true});
}
