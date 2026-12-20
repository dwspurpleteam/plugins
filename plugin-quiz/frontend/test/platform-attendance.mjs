// Regression smoke for the Attendance built with the same v2 frontend SDK as Meet.
// Requires only the isolated Registry entry/proxy prepared on the platform-smoke stack.
import assert from 'node:assert/strict';
import {readFileSync,writeFileSync} from 'node:fs';
import {chromium} from 'playwright-core';
const file=process.argv[2],settings=JSON.parse(readFileSync(file,'utf8')),{origin,apiKey}=settings;
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--no-sandbox','--no-proxy-server','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--ignore-certificate-errors']});
const contexts=[],diagnostics=[];let page;
try {
  const admin=await browser.newContext({ignoreHTTPSErrors:true});contexts.push(admin);
  const r=await admin.request.post(origin+'/meet/api/v1/rooms',{headers:{'x-api-key':apiKey},data:{roomName:'Attendance v2 regression'}});assert.equal(r.status(),201);const room=await r.json();
  const users=[];
  for(const [name,baseRole] of [['AttendanceModerator','moderator'],['AttendanceGuest','speaker']]){
    const r=await admin.request.post(origin+'/meet/api/v1/rooms/'+room.roomId+'/members',{headers:{'x-api-key':apiKey},data:{name,baseRole}});assert.equal(r.status(),201);users.push(await r.json());
  }
  async function join(user) {
    const context=await browser.newContext({ignoreHTTPSErrors:true,acceptDownloads:true,permissions:['camera','microphone'],viewport:{width:1600,height:1000}});contexts.push(context);
    const p=await context.newPage();p.setDefaultTimeout(45000);await p.goto(origin+'/meet/room/'+room.roomId+'?secret='+user.memberId);
    await p.locator('#participant-name-submit').click();await p.locator('#join-button').click();await p.getByTestId('plugins-button').first().waitFor();return p;
  }
  page=await join(users[0]);
  page.on('console',message=>{if(message.type()==='error')diagnostics.push(message.text().slice(0,600));});
  page.on('response',response=>{if(new URL(response.url()).pathname.endsWith('/report'))diagnostics.push('report HTTP '+response.status());});
  await page.evaluate(()=>{window.basicRequests=0;window.secureRequests=0;addEventListener('message',e=>{if(e.data?.type!=='PluginGetLaunchParams'||e.data.schemaVersion!==2||e.ports.length!==1)return;if(e.data.activationId)window.secureRequests++;else window.basicRequests++;});});
  await page.getByTestId('plugins-button').first().click();const row=page.locator('article.plugin-row').filter({hasText:'Плагин посещаемости'});
  await row.locator('button').last().click();await row.locator('select').selectOption('1.0.2');await row.locator('button').last().click();
  const iframe=page.locator('ov-plugin-iframe-window iframe').first(),frame=page.frameLocator('ov-plugin-iframe-window iframe').first();
  await frame.getByRole('heading',{name:'Посещаемость',exact:true}).waitFor();
  const callId=new URL(await iframe.getAttribute('src')).searchParams.get('callId');assert.ok(callId?.startsWith('RM_'));
  const guest=await join(users[1]);
  await frame.locator('li.person').nth(1).waitFor();
  await frame.locator('.you').waitFor();
  const guestRow=frame.locator('li.person').filter({hasNot:frame.locator('.you')});
  const guestSubject=await guestRow.getAttribute('title');assert.ok(guestSubject);
  const minimize=page.locator('ov-window-shell.local_participant [data-window-action="minimize"]');if(await minimize.count())await minimize.click();
  const snapshot=await (await admin.request.get(origin+'/apps/plugin-attendance/api/calls/'+callId+'/participants')).json();
  assert.equal(snapshot.source,'streamapi');assert.equal(snapshot.status,'TRACKING');assert.equal(snapshot.present.length,2);
  await frame.locator('select#report-format').selectOption('csv');const download=page.waitForEvent('download',{timeout:15000});await frame.getByRole('button',{name:'Скачать',exact:true}).evaluate(button=>button.click());
  const report=await download;assert.ok(report.suggestedFilename().endsWith('.csv'));assert.ok(readFileSync(await report.path(),'utf8').includes('Участник'));
  await guest.context().close();await frame.locator('details.left').click();await frame.locator('li.person.gone[title="'+guestSubject+'"]').waitFor();
  assert.ok(await page.evaluate(()=>window.basicRequests>0));assert.equal(await page.evaluate(()=>window.secureRequests),0);assert.equal(await iframe.getAttribute('srcdoc'),null);
  await row.locator('button').last().click();await iframe.waitFor({state:'detached'});
  writeFileSync(file+'.attendance-result',JSON.stringify({result:'PASS',source:'Attendance with v2 SDK',checks:['real Manager activate','StreamAPI join/leave','basic v2 launch params and own identity','CSV download','deactivate'],secureBootstrapRequests:0}));
  console.log('PASS: Attendance v2, real activation/events, basic iframe identity, CSV and deactivation');
} catch(error){if(page)await page.screenshot({path:file+'.attendance-failure.png',fullPage:true});console.error(JSON.stringify({diagnostics}));throw error;}finally{await browser.close();}
