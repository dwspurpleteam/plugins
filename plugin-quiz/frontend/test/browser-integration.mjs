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
    if(url.pathname === '/host') {
      const actor = url.searchParams.get('actor') === 'moderator' ? 'moderator' : 'speaker';
      const context = {schemaVersion:2,activationId,roomId:'room',runtimeCallId:'call',subjectId:actor,
        pluginId:'quiz',identity:{kind:'account',identified:true},platformRole:actor==='moderator'?'moderator':'speaker',platformPermissions:{meetingJoin:true},apiBaseUrl:origin+'/apps/plugin-quiz/api/v1',
        accessToken:(actor==='moderator'?'a':'b').repeat(43),expiresAt:new Date(Date.now()+180000).toISOString(),
        session:{id:'device-'+actor}};
      res.setHeader('content-type','text/html');res.end(`<iframe title="quiz" sandbox="allow-scripts allow-downloads" src="/apps/plugin-quiz/?activationId=${activationId}"></iframe><script>
        const frame=document.querySelector('iframe');const context=${JSON.stringify(context)};
        addEventListener('message',e=>{if(e.source!==frame.contentWindow||e.origin!=='null')return;
          if(e.data?.type==='PluginGetLaunchParams')e.source.postMessage({type:'PluginGetLaunchParamsResult',requestId:e.data.requestId,data:{call:{id:'call',name:'Test call'},user:{id:actor,displayName:actor,isGuest:false},session:context.session}},'*');
          if(e.data?.type==='PluginGetLaunchContext'&&e.data.activationId===context.activationId&&e.ports.length===1){const p=e.ports[0];p.postMessage({type:'PluginGetLaunchContextResult',schemaVersion:2,requestId:e.data.requestId,nonce:e.data.nonce,data:context});p.close();}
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
