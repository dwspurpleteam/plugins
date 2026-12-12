// Actual production Meet UI/bridge, LiveKit, Manager, Registry and Quiz.
// Settings are generated outside Git by scripts/platform-smoke.py. No host fixture.
import assert from 'node:assert/strict';
import {readFileSync,writeFileSync} from 'node:fs';
import {chromium} from 'playwright-core';

const settings=JSON.parse(readFileSync(process.argv[2],'utf8'));
const {origin,roomId,users}=settings;
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--no-sandbox','--no-proxy-server','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--ignore-certificate-errors']});
const contexts=[],pages=[],launches=[],diagnostics=[];
try {
  for(const [index,user] of users.entries()) {
    const context=await browser.newContext({ignoreHTTPSErrors:true,permissions:['camera','microphone'],viewport:{width:1600,height:1000}});contexts.push(context);
    const page=await context.newPage();pages.push(page);page.setDefaultTimeout(45000);
    page.on('pageerror',error=>diagnostics.push(error.message));
    page.on('console',message=>{if(message.type()==='error')diagnostics.push(message.text().slice(0,600));});
    page.on('requestfailed',request=>diagnostics.push(new URL(request.url()).pathname+': '+request.failure()?.errorText));
    page.on('response',async response=>{
      if(response.url().endsWith('/launch-context')&&response.status()===200)launches[index]=await response.json();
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
  const row=moderator.locator('article.plugin-row').filter({hasText:'Quiz'});
  await row.waitFor();
  if(await row.locator('.status-active').count()===0) {
    await row.locator('button').last().click();
    await row.locator('select').selectOption('0.1.0');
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
  writeFileSync(process.argv[2]+'.result',JSON.stringify({result:'PASS',activationId:launches[0].activationId,roomId,runtimeCallId:launches[0].runtimeCallId,submitToVisibleMillis:visibleMillis,diagnostics}));
  console.log(JSON.stringify({result:'PASS',scenario:'production Meet UI + secure bridge + real membership/activation/authorization + Quiz create/answers/results + sibling navigation + role downgrade/revocation + deactivation',submitToVisibleMillis:visibleMillis}));
} catch(error) {
  for(const [i,page] of pages.entries()) {
    writeFileSync(process.argv[2]+'.page'+i+'.html',await page.content());
    await page.screenshot({path:process.argv[2]+'.page'+i+'.png',fullPage:true});
  }
  console.error(JSON.stringify({diagnostics}));throw error;
} finally {await browser.close();}
