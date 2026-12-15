// Actual production Meet UI/bridge, LiveKit, Manager, Registry and Quiz.
// Settings are generated outside Git by scripts/platform-smoke.py. No host fixture.
import assert from 'node:assert/strict';
import {readFileSync,writeFileSync} from 'node:fs';
import {dirname,join} from 'node:path';
import {chromium} from 'playwright-core';
import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';
const quizManifest=JSON.parse(readFileSync(new URL('../../manifests/plugin-quiz-1.0.0-manifest-1.1.json',import.meta.url),'utf8'));

const settings=JSON.parse(readFileSync(process.argv[2],'utf8'));
const {origin}=settings;let {roomId,users}=settings;
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--no-sandbox','--no-proxy-server','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--ignore-certificate-errors']});
const contexts=[],pages=[],launches=[],diagnostics=[],receipts=[];let recoveryMillis=null,restoreMillis=null;
try {
  if(process.argv.includes('--fresh')) {
    assert.ok(settings.prefix&&settings.apiKey,'Fresh data only on the owned isolated stage');
    const admin=await browser.newContext({ignoreHTTPSErrors:true});
    const headers={'x-api-key':settings.apiKey};
    const room=await admin.request.post(origin+'/meet/api/v1/rooms',{headers,data:{roomName:'Quiz functional recovery acceptance'}});assert.equal(room.status(),201);roomId=(await room.json()).roomId;users=[];
    for(const [name,baseRole] of [['Moderator','moderator'],['Speaker','speaker']]){const r=await admin.request.post(origin+'/meet/api/v1/rooms/'+roomId+'/members',{headers,data:{name,baseRole}});assert.equal(r.status(),201);users.push(await r.json());}
    await admin.close();
  }
  for(const [index,user] of users.entries()) {
    const context=await browser.newContext({ignoreHTTPSErrors:true,permissions:['camera','microphone'],viewport:{width:1600,height:1000}});contexts.push(context);
    const page=await context.newPage();pages.push(page);page.setDefaultTimeout(45000);
    page.on('pageerror',error=>diagnostics.push(error.message));
    page.on('console',message=>{if(message.type()==='error')diagnostics.push(message.text().slice(0,600));});
    page.on('requestfailed',request=>diagnostics.push(new URL(request.url()).pathname+': '+request.failure()?.errorText));
    page.on('response',async response=>{
      if(response.url().endsWith('/launch-context')&&response.status()===200)launches[index]=await response.json();
      if(response.url().endsWith('/answers')&&response.status()===200)receipts.push({index,body:response.request().postDataJSON(),ack:await response.json()});
      if(response.status()>=400 && !response.url().includes('favicon'))diagnostics.push(response.status()+' '+new URL(response.url()).pathname);
    });
    await page.goto(origin+'/meet/room/'+encodeURIComponent(roomId)+'?secret='+encodeURIComponent(user.memberId));
    const name=page.locator('#participant-name-input');await name.waitFor();
    if(await name.isEnabled())await name.fill(user.name);
    else assert.equal(await name.inputValue(),user.name);
    await page.locator('#participant-name-submit').click();
    await page.locator('#join-button').click();
    await page.getByTestId('plugins-button').first().waitFor();
  }
  const moderator=pages[0],speaker=pages[1];
  await moderator.getByTestId('plugins-button').first().click();
  const row=moderator.locator('article.plugin-row').filter({hasText:quizManifest.name});
  await row.waitFor();
  if(await row.locator('.status-active').count()===0) {
    await row.locator('button').last().click();
    await row.locator('select').selectOption(quizManifest['plugin-version']);
    await row.locator('button').last().click();
  }
  console.log('PASS: actual Meet join and Manager activation');
  const m=moderator.frameLocator('ov-plugin-iframe-window iframe').first(),p=speaker.frameLocator('ov-plugin-iframe-window iframe').first();
  for(const page of pages) {
    const camera=page.locator('ov-window-shell.local_participant');
    await camera.locator('[data-window-action="minimize"]').click();
  }
  await m.getByRole('button',{name:'Создать вручную',exact:true}).click();
  await m.getByLabel('Название викторины').fill('Real platform Quiz');
  await m.getByRole('button',{name:'Добавить вопрос',exact:true}).click();
  await m.getByLabel('Вопрос 1',{exact:true}).fill('Real authorization chain');
  await m.getByLabel('Вариант 1',{exact:true}).fill('Correct answer');await m.getByLabel('Вариант 2',{exact:true}).fill('Other answer');
  await m.getByLabel('Верный вариант 1',{exact:true}).check();
  await m.getByRole('button',{name:'К правилам',exact:true}).click();
  await m.getByRole('button',{name:'Сохранить викторину',exact:true}).click();
  await m.getByRole('button',{name:'Запустить викторину',exact:true}).click();
  await p.getByRole('radio',{name:'Correct answer',exact:true}).check();
  const answer=await p.getByRole('button',{name:'Подтвердить',exact:true});
  const began=performance.now();await answer.click();await p.getByText('✓ Ответ принят',{exact:true}).waitFor();
  await m.getByText('1 / 2',{exact:true}).waitFor();const visibleMillis=performance.now()-began;
  await m.getByRole('radio',{name:'Correct answer',exact:true}).check();await m.getByRole('button',{name:'Подтвердить',exact:true}).click();
  await m.getByText('2 / 2',{exact:true}).waitFor();
  await m.getByRole('button',{name:'Закрыть вопрос',exact:true}).click();await m.getByRole('button',{name:'Завершить викторину',exact:true}).click();
  await p.getByText('Ваш результат: 1 / 1 · 100%',{exact:true}).waitFor();
  assert.equal(launches.length,2);assert.equal(launches[0].pluginId,'quiz');assert.equal(launches[0].runtimeCallId,launches[1].runtimeCallId);assert.notEqual(launches[0].subjectId,launches[1].subjectId);
  assert.equal(launches[0].platformRole,'moderator');assert.equal(launches[1].platformRole,'speaker');
  // A sibling document in the same HTTPS origin has no proof for this activation.
  await speaker.evaluate(()=>{window.attackerGrants=0;window.addEventListener('message',event=>{if(event.data?.type==='TestAttackerGrant')window.attackerGrants++;});});
  const activationId=launches[1].activationId;
  await speaker.locator('ov-plugin-iframe-window iframe').first().evaluate((frame,id)=>{frame.removeAttribute('srcdoc');frame.src='/test.html?activationId='+id;},activationId);
  await p.getByText('Ваш результат: 1 / 1 · 100%',{exact:true}).waitFor();
  assert.equal(await speaker.evaluate(()=>window.attackerGrants),0);
  assert.ok(await speaker.locator('ov-plugin-iframe-window iframe').first().getAttribute('srcdoc'));
  // Exercise additional business scenarios through real authorization, observing the production UI.
  const base='/apps/plugin-quiz/api/v1/activations/'+activationId;
  async function api(index,path,body,status=200) {
    for(let n=0;;n++) {
      const response=await contexts[index].request.fetch(origin+base+path,{method:body===undefined?'GET':'POST',headers:{Authorization:'Bearer '+launches[index].accessToken},data:body});
      if(response.status()===429&&n<3){await new Promise(r=>setTimeout(r,1000));continue;}
      assert.equal(response.status(),status,path);return response.json();
    }
  }
  const download=moderator.waitForEvent('download');
  await m.getByRole('button',{name:'Экспорт JSON',exact:true}).evaluate(button=>button.click());
  assert.equal(JSON.parse(readFileSync(await (await download).path(),'utf8')).title,'Real platform Quiz');
  // MANUAL/AFTER_QUIZ already ran through the UI above; cover the remaining eight combinations.
  const matrix=process.argv.includes('--recovery-only')?[]:['manual','question','total'].flatMap(mode=>['question','final','never'].map(reveal=>[mode,reveal])).filter(([mode,reveal])=>mode!=='manual'||reveal!=='final');
  for(const [mode,reveal] of matrix) {
    const definition={title:'Real '+mode,questions:[{text:'Real timed '+mode,multiple:false,options:['A','B'],correct:[0]},...(mode==='question'?[{text:'Automatic next question',multiple:false,options:['C','D'],correct:[0]}]:[])],rules:{mode,seconds:6,allowChange:true,reveal}};
    const quiz=await api(0,'/quizzes',{requestId:randomUUID(),format:'import-v1',saveAs:'READY',definition},201);
    await api(0,'/commands',{requestId:randomUUID(),quizId:quiz.quizId,type:'START',expectedControlVersion:0});
    await p.getByRole('heading',{name:'Викторина',exact:true}).waitFor();
    await p.getByRole('heading',{name:'Real timed '+mode,exact:true}).waitFor();
    const state=await api(1,'/state');assert.equal(state.feedback,null);assert.equal(state.moderatorStats,undefined);
    const body={requestId:randomUUID(),quizId:quiz.quizId,questionId:state.currentQuestion.id,optionIds:[state.currentQuestion.options[0].id],expectedAnswerRevision:0};
    const ack=await api(1,'/answers',body);assert.deepEqual(await api(1,'/answers',body),ack);
    const changed={...body,requestId:randomUUID(),optionIds:[state.currentQuestion.options[1].id],expectedAnswerRevision:1};
    assert.equal((await api(1,'/answers',changed)).answerRevision,2);
    if(mode==='manual') {
      const state=await api(0,'/state');await api(0,'/commands',{requestId:randomUUID(),quizId:quiz.quizId,questionId:body.questionId,type:'CLOSE_QUESTION',expectedControlVersion:state.controlVersion});
      const closed=await api(1,'/state');assert.equal(closed.feedback!==null,reveal==='question');
      if(reveal==='question'){
        await p.getByRole('button',{name:'Продолжить',exact:true}).click();await p.getByText('Ожидайте следующего вопроса.',{exact:true}).waitFor();
        const local=await api(1,'/state');assert.equal(local.controlVersion,closed.controlVersion);assert.equal(local.currentQuestion.id,body.questionId);
      }
      await api(0,'/commands',{requestId:randomUUID(),quizId:quiz.quizId,type:'FINISH',expectedControlVersion:closed.controlVersion});
    }
    if(mode==='question')await p.getByRole('heading',{name:'Automatic next question',exact:true}).waitFor();
    await p.getByRole('heading',{name:'Викторина завершена',exact:true}).waitFor();
    const finished=await api(1,'/state');assert.equal(finished.quiz.state,'COMPLETED');
    if(reveal==='never'){assert.equal(finished.feedback,null);assert.equal(finished.personalResult.hidden,true);assert.ok(finished.feedbackHistory.every(q=>q.feedback===null));}
    else {assert.ok(finished.feedback);assert.equal(finished.personalResult.hidden,false);}
    await api(1,'/answers',{...changed,requestId:randomUUID(),expectedAnswerRevision:2},409);
  }
  // Optional actual process crash on the OWNED isolated stack, preserving DB and existing credentials.
  if(settings.prefix) {
    assert.match(settings.prefix,/^quiz-platform-[a-f0-9]{8}$/);
    const began=Date.now();execFileSync('docker',['kill','--signal','KILL',settings.prefix+'-quiz']);
    execFileSync('docker',['start',settings.prefix+'-quiz']);execFileSync('docker',['restart',settings.prefix+'-control-tls']);
    for(;;){try{const r=await contexts[0].request.get(origin+base+'/state',{headers:{Authorization:'Bearer '+launches[0].accessToken}});if(r.status()===200)break;}catch{}assert.ok(Date.now()-began<60000,'Actual Quiz recovery deadline');await new Promise(r=>setTimeout(r,500));}
    assert.ok(receipts.length>=2);for(const receipt of receipts)assert.deepEqual(await api(receipt.index,'/answers',receipt.body),receipt.ack);
    recoveryMillis=Date.now()-began;console.log('PASS: actual SIGKILL recovery and exact accepted receipt replay in '+recoveryMillis+'ms');
  }
  if(process.argv.includes('--restore')) {
    assert.match(settings.prefix,/^quiz-platform-[a-f0-9]{8}$/);
    const prefix=settings.prefix,pg=prefix+'-postgres',quiz=prefix+'-quiz',sidecar=prefix+'-control-tls';
    const docker=(...args)=>execFileSync('docker',args,{encoding:'utf8',maxBuffer:1024*1024});
    const image=JSON.parse(docker('inspect',quiz))[0],proxy=JSON.parse(docker('inspect',sidecar))[0];
    const privateEnv=join(dirname(process.argv[2]),'quiz.env'),env=readFileSync(privateEnv,'utf8');
    const jdbc=env.match(/^QUIZ_DB_URL=jdbc:(.+)$/m);assert.ok(jdbc);const dbUrl=new URL(jdbc[1]);
    assert.equal(dbUrl.hostname,'postgres');const original=dbUrl.pathname.slice(1);assert.match(original,/^plugin_quiz(?:_restore_[a-f0-9]{8})?$/);
    const restored='plugin_quiz_restore_'+randomUUID().replaceAll('-','').slice(0,8),dump='/tmp/'+restored+'.dump';
    const sql=(db,query)=>docker('exec',pg,'psql','-U','postgres','-d',db,'-At','-v','ON_ERROR_STOP=1','-c',query).trim();
    const tables=['activation','activation_member','quiz_template','quiz','question','question_option','question_participant','answer','answer_selection','command_receipt'];
    const fingerprints=db=>Object.fromEntries(tables.map(table=>[table,sql(db,"SELECT count(*),md5(coalesce(string_agg(row_to_json(t)::text,'' ORDER BY row_to_json(t)::text),'')) FROM "+table+' t')]));
    const template=await api(0,'/library/templates',{requestId:randomUUID(),format:'import-v1',saveAs:'READY',definition:{title:'Restore library',questions:[{text:'Restored question',multiple:false,options:['A','B'],correct:[0]}],rules:{mode:'total',seconds:3,allowChange:true,reveal:'final'}}},201);
    const library=await api(0,'/library/templates/'+template.templateId);
    const began=Date.now();docker('stop',sidecar);docker('stop',quiz);const before=fingerprints(original);
    // New dedicated restore target in the EXISTING isolated PG. Original Quiz, Manager, Registry
    // and Attendance data remain untouched; no DROP/clean/shared collection operation is used.
    docker('exec',pg,'pg_dump','-U','postgres','-Fc','-f',dump,original);docker('exec',pg,'chmod','600',dump);
    sql('postgres','CREATE DATABASE '+restored+' OWNER quiz_migrator');sql('postgres','REVOKE ALL ON DATABASE '+restored+' FROM PUBLIC');sql('postgres','GRANT CONNECT ON DATABASE '+restored+' TO quiz_app,quiz_migrator');
    docker('exec',pg,'pg_restore','-U','postgres','--exit-on-error','-d',restored,dump);assert.deepEqual(fingerprints(restored),before);
    dbUrl.pathname='/'+restored;writeFileSync(privateEnv,env.replace(/^QUIZ_DB_URL=.+$/m,'QUIZ_DB_URL=jdbc:'+dbUrl.href));
    docker('rm',sidecar);docker('rm',quiz);
    let args=['create','--name',quiz,'--network',prefix+'-shared','--network-alias','quiz','--ip',image.NetworkSettings.Networks[prefix+'-shared'].IPAddress,'--memory','1g','--env-file',privateEnv];
    for(const bind of image.HostConfig.Binds)args.push('-v',bind);docker(...args,image.Config.Image);
    docker('network','connect','--ip','172.30.42.3','--alias','quiz-control.vareonix.cc',prefix+'-control',quiz);docker('network','connect','--ip','172.30.43.3',prefix+'-host',quiz);docker('start',quiz);
    args=['run','-d','--name',sidecar,'--network','container:'+quiz];for(const bind of proxy.HostConfig.Binds)args.push('-v',bind);docker(...args,'nginx:1.28.2-alpine');docker('exec',prefix+'-quiz-stage.test','nginx','-s','reload');
    for(;;){try{const r=await contexts[0].request.get(origin+base+'/state',{headers:{Authorization:'Bearer '+launches[0].accessToken}});if(r.status()===200&&(await r.json()).platformStatus.sdkStatus==='CONNECTED')break;}catch{}assert.ok(Date.now()-began<60000,'Full-chain restore recovery deadline');await new Promise(r=>setTimeout(r,500));}
    assert.deepEqual(await api(0,'/library/templates/'+template.templateId),library);
    for(const receipt of receipts)assert.deepEqual(await api(receipt.index,'/answers',receipt.body),receipt.ack);
    const run=await api(0,'/quizzes',{requestId:randomUUID(),templateId:template.templateId,expectedTemplateVersion:library.version,saveAs:'READY'},201);
    await api(0,'/commands',{requestId:randomUUID(),quizId:run.quizId,type:'START',expectedControlVersion:0});
    await p.getByRole('heading',{name:'Restored question',exact:true}).waitFor();await p.getByRole('heading',{name:'Викторина завершена',exact:true}).waitFor();
    restoreMillis=Date.now()-began;settings.quizDatabase=restored;writeFileSync(process.argv[2],JSON.stringify(settings));
    console.log('PASS: actual PG backup/restore,10 exact table fingerprints, encrypted activations, receipts/library and real SDK/timer in '+restoreMillis+'ms');
  }
  console.log('PASS: actual JSON export, question/global deadlines, automatic next, replacement/replay, NEVER privacy');
  // Use real platform moderation/revocation, never a browser-supplied role in Quiz.
  assert.ok(settings.apiKey,'Isolated test API key required for moderation acceptance');
  const memberPath=origin+'/meet/api/v1/meetings/'+roomId+'/participants/'+encodeURIComponent(users[1].memberId);
  const adminHeaders={'x-api-key':settings.apiKey};
  assert.equal((await contexts[0].request.put(memberPath+'/role',{headers:adminHeaders,data:{action:'upgrade'}})).status(),200);
  await p.locator('.chip b').filter({hasText:'MODERATOR'}).waitFor();
  await p.getByRole('button',{name:'К панели',exact:true}).click();
  await p.getByRole('heading',{name:'Библиотека комнаты',exact:true}).waitFor();
  assert.equal((await contexts[0].request.put(memberPath+'/role',{headers:adminHeaders,data:{action:'downgrade'}})).status(),200);
  await p.getByRole('heading',{name:'Библиотека комнаты',exact:true}).waitFor({state:'hidden'});
  assert.equal(await p.locator('.metrics').count(),0);
  assert.equal((await contexts[0].request.delete(origin+'/meet/api/v1/rooms/'+roomId+'/members/'+encodeURIComponent(users[1].memberId),{headers:adminHeaders})).status(),200);
  await speaker.locator('ov-plugin-iframe-window iframe').waitFor({state:'detached'});
  writeFileSync(process.argv[2]+'.service-test',JSON.stringify({activationId:launches[0].activationId,accessToken:launches[0].accessToken,runtimeCallId:launches[0].runtimeCallId}));
  await row.locator('button').last().click();
  await moderator.locator('ov-plugin-iframe-window iframe').waitFor({state:'detached'});
  writeFileSync(process.argv[2]+'.result',JSON.stringify({result:'PASS',activationId:launches[0].activationId,roomId,runtimeCallId:launches[0].runtimeCallId,submitToVisibleMillis:visibleMillis,timerRevealCases:matrix.length+1,recoveryMillis,restoreMillis,diagnostics}));
  console.log(JSON.stringify({result:'PASS',scenario:'production Meet UI + secure bridge + real membership/activation/authorization + Quiz create/answers/results + sibling navigation + role downgrade/revocation + deactivation',submitToVisibleMillis:visibleMillis}));
} catch(error) {
  for(const [i,page] of pages.entries()) {
    writeFileSync(process.argv[2]+'.page'+i+'.html',await page.content());
    await page.screenshot({path:process.argv[2]+'.page'+i+'.png',fullPage:true});
  }
  console.error(JSON.stringify({diagnostics}));throw error;
} finally {await browser.close();}
