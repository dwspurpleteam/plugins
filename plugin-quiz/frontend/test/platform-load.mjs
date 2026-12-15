// Real platform chain on the isolated platform-smoke topology; no fabricated principals.
import assert from 'node:assert/strict';
import {readFileSync,writeFileSync} from 'node:fs';
import {execFileSync,spawn} from 'node:child_process';
import {createInterface} from 'node:readline';
import {randomUUID} from 'node:crypto';
import {chromium} from 'playwright-core';
const quizManifest=JSON.parse(readFileSync(new URL('../../manifests/plugin-quiz-1.0.0-manifest-1.1.json',import.meta.url),'utf8'));
const file=process.argv[2],settings=JSON.parse(readFileSync(file,'utf8')),{origin,apiKey}=settings;
const callCount=Number(process.argv[3]??1);assert.ok(callCount===1||callCount===10,'Use1 mandatory call or10 supplementary calls');
assert.ok(apiKey,'Supply the isolated Meet API key in the private settings file, never in the command line');
const browser=await chromium.launch({channel:'chrome',headless:true,args:['--no-sandbox','--no-proxy-server','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--ignore-certificate-errors']});
const contexts=[],calls=[],errors=[],ackTimes=[],lags=[],rawLags=[],requestBounds=[],clockWindows=[],lagLowerBounds=[],uncertainties=[];
let closing=false;
let clockReader;
let reportWritten=false;
const httpRetries={};
const tokenOwners=new Map();
const pause=ms=>new Promise(r=>setTimeout(r,ms));
const percentile=(values,p)=>[...values].sort((a,b)=>a-b)[Math.min(values.length-1,Math.floor(values.length*p))];
const summary=values=>({count:values.length,p50:percentile(values,.5),p95:percentile(values,.95),p99:percentile(values,.99),max:Math.max(...values)});
// Reuse only previously issued TEST tokens in the private settings file. This expiry hint grants
// no access: actual LiveKit and Meet still authenticate/currently authorize every use.
function reusableToken(token){try{return JSON.parse(Buffer.from(token.split('.')[1],'base64url')).exp*1000>Date.now()+15*60*1000;}catch{return false;}}
// Observer-only read of the SAME PostgreSQL clock used by acceptedAt. No user request or
// platform authorization uses this connection. Persistent psql avoids spawning a process per probe.
function openClockReader(prefix){
  assert.match(prefix,/^quiz-platform-[a-f0-9]{8}$/);
  const child=spawn('docker',['exec','-i',prefix+'-postgres','psql','-X','-qAt','-U','postgres','-d','postgres','-v','ON_ERROR_STOP=1'],{stdio:['pipe','pipe','pipe']});
  let pending,failure;
  const fail=()=>{failure=new Error('Isolated PostgreSQL clock observer unavailable');pending?.reject(failure);};
  child.on('error',fail);child.on('exit',fail);child.stdin.on('error',fail);child.stderr.on('data',()=>{});
  createInterface({input:child.stdout}).on('line',line=>{
    const value=Number(line);if(!pending||!Number.isFinite(value)||value<1e12){fail();return;}
    pending.resolve(value);
  });
  return {
    now:()=>new Promise((resolve,reject)=>{
      if(failure){reject(failure);return;}assert.equal(pending,undefined);
      const timer=setTimeout(()=>{pending=undefined;reject(new Error('PostgreSQL clock probe timed out'));},2000);
      pending={resolve:value=>{clearTimeout(timer);pending=undefined;resolve(value);},reject:error=>{clearTimeout(timer);pending=undefined;reject(error);}};
      child.stdin.write('SELECT extract(epoch from clock_timestamp())*1000;\n');
    }),
    close:()=>child.stdin.end('\\q\n')
  };
}
async function startClock(calls,reader){
  const samples=calls.map(()=>[]);let stopped=false,error;
  const probe=async()=>{
    const began=await Promise.all(calls.map(c=>c.frame.evaluate(()=>performance.now())));
    const server=await reader.now();
    const end=await Promise.all(calls.map(c=>c.frame.evaluate(()=>performance.now())));
    const previous=samples[0].at(-1);
    assert.ok(!previous||server>=previous.server,'Authoritative PostgreSQL clock moved backwards by '+(previous?server-previous.server:0)+'ms at probe '+samples[0].length);
    assert.ok(samples[0].length<2000,'Clock observer exceeded its finite bound');
    calls.forEach((c,i)=>samples[i].push({server,began:began[i],end:end[i]}));
  };
  await probe();
  const task=(async()=>{while(!stopped){await pause(25);await probe();}})().catch(e=>{error=e;});
  return async()=>{stopped=true;await task;if(error)throw error;await probe();return samples;};
}
try {
  const setup=await browser.newContext({ignoreHTTPSErrors:true});contexts.push(setup);
  async function http(path,body,headers={},method=body===undefined?'GET':'POST',throttle=false) {
    for(let n=0;;n++) {
      const r=await setup.request.fetch(origin+path,{method,headers, data:body,timeout:15000});
      if(r.status()===429&&throttle&&n<35){if(n===0)console.log('Waiting for configured setup issuance rate limit');await pause(2000);continue;}
      if(r.status()>=500&&n<2){httpRetries[r.status()]=(httpRetries[r.status()]??0)+1;await pause(200*(n+1));continue;}
      const owner=tokenOwners.get(headers.Authorization?.slice(7));
      if(r.status()===401&&owner&&n===0) {
        const fresh=await http('/meet/internal-api/v1/rooms/'+owner.call.roomId+'/plugin-activations/'+owner.call.activation+'/launch-context',{schemaVersion:2},{'x-room-member-token':'Bearer '+owner.member.token});
        assert.equal(fresh.pluginId,'quiz');assert.equal(fresh.activationId,owner.call.activation);assert.equal(fresh.runtimeCallId,owner.call.callId);
        assert.equal(fresh.apiBaseUrl,origin+'/apps/plugin-quiz/api/v1');
        owner.member.grant=fresh.accessToken;tokenOwners.set(fresh.accessToken,owner);headers={...headers,Authorization:'Bearer '+fresh.accessToken};continue;
      }
      assert.ok(r.ok(),r.status()+' '+path+' '+(await r.text()).slice(0,200));return r.json();
    }
  }
  console.log('Preparing '+callCount+' calls with30 actual members each');
  for(let c=0;c<callCount;c++) {
    const saved=settings.loadDataset?.[c];
    const room=saved??await http('/meet/api/v1/rooms',{roomName:'Quiz load '+c},{'x-api-key':apiKey});
    const members=[];
    for(let i=0;i<30;i++) {
      const member=saved?.members[i]??await http('/meet/api/v1/rooms/'+room.roomId+'/members',{name:'Load'+c+'-'+i,baseRole:i?'speaker':'moderator'},{'x-api-key':apiKey});
      if(i&&!reusableToken(member.token)) member.token=(await http('/meet/internal-api/v1/rooms/'+room.roomId+'/members/token',{secret:member.memberId,joinMeeting:true,participantName:member.name},{},'POST',true)).token;
      members.push(member);
    }
    calls.push({roomId:room.roomId,members});
  }
  settings.loadDataset=calls.map(c=>({roomId:c.roomId,members:c.members.map(({memberId,name,token})=>({memberId,name,...(token?{token}:{})}))}));writeFileSync(file,JSON.stringify(settings));
  console.log('Connecting real LiveKit clients and production Meet moderator windows');
  for(const call of calls) {
    const context=await browser.newContext({ignoreHTTPSErrors:true,permissions:['camera','microphone'],viewport:{width:1600,height:1000}});contexts.push(context);
    const peers=await context.newPage();await peers.goto(origin+'/test.html');call.peers=peers;
    call.callId=await peers.evaluate(async ({origin,members})=>{
      window.rooms=[];
      for(const member of members.slice(1)) {const room=new LivekitClient.Room();await room.connect(origin.replace('https:','wss:')+'/livekit',member.token,{autoSubscribe:false});window.rooms.push(room);}
      return window.rooms[0].getSid();
    },{origin,members:call.members});
    const page=await context.newPage();call.page=page;page.setDefaultTimeout(45000);
    page.on('request',r=>{const token=r.headers()['x-room-member-token'];if(token?.startsWith('Bearer '))call.members[0].token=token.slice(7);});
    page.on('response',async r=>{if(r.url().endsWith('/launch-context')&&r.status()===200){try{call.context=await r.json();call.members[0].grant=call.context.accessToken;tokenOwners.set(call.context.accessToken,{call,member:call.members[0]});}catch(e){if(!closing)errors.push(e.message);}}});
    page.on('pageerror',e=>errors.push(e.message));
    await page.goto(origin+'/meet/room/'+call.roomId+'?secret='+call.members[0].memberId);
    await page.locator('#participant-name-submit').click();await page.locator('#join-button').click();
    await page.getByTestId('plugins-button').first().click();
    const row=page.locator('article.plugin-row').filter({hasText:quizManifest.name});await row.waitFor();if(await row.locator('.status-active').count()===0){await row.locator('button').last().click();await row.locator('select').selectOption(quizManifest['plugin-version']);await row.locator('button').last().click();}
    await page.locator('ov-window-shell.local_participant [data-window-action="minimize"]').click();
    await page.frameLocator('ov-plugin-iframe-window iframe').first().getByRole('button',{name:'Создать вручную',exact:true}).waitFor();
    call.frame=await (await page.locator('ov-plugin-iframe-window iframe').first().elementHandle()).contentFrame();
    call.activation=call.context.activationId;call.base='/apps/plugin-quiz/api/v1/activations/'+call.activation;
    call.members[0].grant=call.context.accessToken;
    for(const member of call.members.slice(1)) member.grant=(await http('/meet/internal-api/v1/rooms/'+call.roomId+'/plugin-activations/'+call.activation+'/launch-context',{schemaVersion:2},{'x-room-member-token':'Bearer '+member.token},'POST',true)).accessToken;
    assert.equal(call.members.length,30);
    await call.frame.evaluate(()=>{
      window.observations=[];window.snapshotSamples=[];
      const original=window.fetch.bind(window);
      window.fetch=async(...args)=>{
        const began=performance.now(),response=await original(...args);
        if(/\/state(?:\?|$)/.test(String(args[0]))&&response.ok){
          const state=await response.clone().json();
          if(state.role==='moderator')window.snapshotSamples.push({quizId:state.quizId,count:state.moderatorStats?.answeredCount,serverTime:Date.parse(state.serverTime),began});
        }
        return response;
      };
      new MutationObserver(()=>{
        const m=document.querySelector('.metrics strong')?.textContent?.match(/^(\d+) \/ 30$/);
        if(m){const count=Number(m[1]);window.observations.push({count,at:Date.now(),mono:performance.now(),snapshot:window.snapshotSamples.findLast(s=>s.count===count)});}
      }).observe(document.body,{subtree:true,childList:true,characterData:true});
    });
    const membership=await http('/meet/api/v1/meetings/'+call.roomId+'/participants',undefined,{'x-api-key':apiKey});assert.equal(membership.participants.length,30);
    console.log('Ready call '+calls.indexOf(call)+': 30 authoritative LiveKit participants');
  }
  console.log('Opening '+(callCount*30)+' real SSE and safety polling');
  // Refresh late in setup, without extending platform TTLs or changing token checks.
  for(const call of calls){call.members[0].grant=call.context.accessToken;for(const member of call.members.slice(1))member.grant=(await http('/meet/internal-api/v1/rooms/'+call.roomId+'/plugin-activations/'+call.activation+'/launch-context',{schemaVersion:2},{'x-room-member-token':'Bearer '+member.token},'POST',true)).accessToken;}
  for(const call of calls)for(const member of call.members)tokenOwners.set(member.grant,{call,member});
  await Promise.all(calls.map(call=>call.peers.evaluate(async ({base,members})=>{
    window.streamErrors=[];window.streams=[];window.states=0;window.controllers=[];
    for(const member of members.slice(1)) {
      let scheduled=false,inflight=false;const controller=new AbortController();window.controllers.push(controller);
      const state=async()=>{if(inflight)return;inflight=true;try {const r=await fetch(base+'/state',{headers:{Authorization:'Bearer '+member.grant},signal:controller.signal,credentials:'omit',redirect:'error'});if(r.ok()){const j=await r.json();if(j.role!=='speaker'||j.moderatorStats!==undefined||j.currentQuestion?.correctOptionIds!==undefined)window.streamErrors.push('PRIVACY');window.states++;}else if(r.status()<500)window.streamErrors.push('state '+r.status());}catch{}finally{inflight=false;}};
      const hint=()=>{if(scheduled)return;scheduled=true;setTimeout(()=>{scheduled=false;void state();},50);};
      let response;
      for(let attempt=0;;attempt++){response=await fetch(base+'/events',{headers:{Authorization:'Bearer '+member.grant,Accept:'text/event-stream'},signal:controller.signal,credentials:'omit',redirect:'error'});if(response.ok||attempt>=2)break;await new Promise(r=>setTimeout(r,200*(attempt+1)));}
      if(!response.ok)throw Error('SSE open '+response.status());
      window.streams.push(response);const reader=response.body.getReader(),decoder=new TextDecoder();
      void (async()=>{let buffer='';try{for(;;){const part=await reader.read();if(part.done){window.streamErrors.push('SSE CLOSED');break;}buffer+=decoder.decode(part.value,{stream:true});const frames=buffer.split(/\r?\n\r?\n/);buffer=frames.pop();if(buffer.length>65536)throw Error('frame limit');for(const frame of frames){if(frame.includes('data:'))hint();}}}catch(e){if(!controller.signal.aborted)window.streamErrors.push(e.message);}})();
      setInterval(()=>void state(),5000);await state();
    }
  },{base:origin+call.base,members:call.members})));
  clockReader=openClockReader(settings.prefix);
  const started=Date.now();
  for(let wave=0;wave<3;wave++) {
    for(const call of calls) {
      const auth={Authorization:'Bearer '+call.members[0].grant};
      const quiz=await http(call.base+'/quizzes',{requestId:randomUUID(),format:'import-v1',saveAs:'READY',definition:{title:'Load wave '+wave,questions:[{text:'Profile10x30',multiple:false,options:['A','B'],correct:[0]}],rules:{mode:'manual',seconds:60,allowChange:true,reveal:'final'}}},auth);
      call.quiz=quiz.quizId;await http(call.base+'/commands',{requestId:randomUUID(),quizId:call.quiz,type:'START',expectedControlVersion:0},auth);
      const state=await http(call.base+'/state',undefined,auth);call.question=state.currentQuestion;call.answers=[];
      await call.frame.waitForFunction(()=>document.querySelector('.metrics strong')?.textContent==='0 / 30');await call.frame.evaluate(()=>{window.observations=[];window.snapshotSamples=[];});
    }
    const stopClock=await startClock(calls,clockReader);
    const pending=[];
    for(const call of calls)for(const member of call.members)pending.push((async()=>{
      const body={requestId:randomUUID(),quizId:call.quiz,questionId:call.question.id,optionIds:[call.question.options[0].id],expectedAnswerRevision:0};
      const began=performance.now(),ack=await http(call.base+'/answers',body,{Authorization:'Bearer '+member.grant});ackTimes.push(performance.now()-began);call.answers.push({body,member,ack});assert.equal(ack.answerRevision,1);
    })());
    await Promise.all(pending);
    const captures=await Promise.all(calls.map(async call=>{
      await call.frame.waitForFunction(()=>document.querySelector('.metrics strong')?.textContent==='30 / 30');
      return {observations:await call.frame.evaluate(()=>window.observations)};
    }));
    const clockSamples=await stopClock();
    for(const [callIndex,call] of calls.entries()) {
      const {observations}=captures[callIndex],samples=clockSamples[callIndex];
      clockWindows.push({wave,call:callIndex,samples:samples.length,maxRtt:Math.max(...samples.map(s=>s.end-s.began)),maxSampleGap:Math.max(...samples.slice(1).map((s,i)=>s.began-samples[i].began))});
      const commits=call.answers.map(x=>Date.parse(x.ack.acceptedAt)).sort((a,b)=>a-b);
      for(const [index,accepted] of commits.entries()){
        const observed=observations.find(o=>o.count>=index+1&&o.snapshot?.quizId===call.quiz);assert.ok(observed,'DOM observation must have a matching actual snapshot');
        assert.ok(observed.snapshot.serverTime>=accepted,'Snapshot must include the accepted answer');
        rawLags.push(observed.at-accepted);
        const requestBound=observed.mono-observed.snapshot.began+observed.snapshot.serverTime-accepted;
        requestBounds.push(requestBound);
        // acceptedAt is parsed at 1ms resolution. The earlier probe ran strictly BEFORE acceptance,
        // so its browser request-start precedes acceptance too. The later probe's response-end
        // follows acceptance. Those causal bounds need no clock offset/rate assumption.
        const earlier=samples.findLast(s=>s.server+1<=accepted),later=samples.find(s=>s.server>=accepted+1);
        assert.ok(earlier&&later,'Every acceptance must be bracketed by actual clock probes');
        const upper=observed.mono-earlier.began,lower=Math.max(0,observed.mono-later.end);
        assert.ok(upper>=lower);assert.ok(lower<=requestBound+5,'Independent snapshot bound disagrees');
        lags.push(upper);lagLowerBounds.push(lower);uncertainties.push(upper-lower);
      }
    }
    await Promise.all(calls.flatMap(call=>call.answers.map(async({body,member,ack})=>{const replay=await http(call.base+'/answers',body,{Authorization:'Bearer '+member.grant});assert.deepEqual(replay,ack);})));
    for(const call of calls) {
      const state=await http(call.base+'/state',undefined,{Authorization:'Bearer '+call.members[0].grant});assert.equal(state.moderatorStats.answeredCount,30);
      await http(call.base+'/commands',{requestId:randomUUID(),quizId:call.quiz,questionId:call.question.id,type:'CLOSE_QUESTION',expectedControlVersion:state.controlVersion},{Authorization:'Bearer '+call.members[0].grant});
      const closed=await http(call.base+'/state',undefined,{Authorization:'Bearer '+call.members[0].grant});
      await http(call.base+'/commands',{requestId:randomUUID(),quizId:call.quiz,type:'FINISH',expectedControlVersion:closed.controlVersion},{Authorization:'Bearer '+call.members[0].grant});
    }
    console.log('Wave '+wave+' verified: '+(callCount*30)+' ACK + exact replays + production moderator DOM aggregates');await pause(5000);
  }
  const streamErrors=await Promise.all(calls.map(call=>call.peers.evaluate(()=>window.streamErrors)));
  const logs=execFileSync('docker',['logs','--since',new Date(started).toISOString(),settings.prefix+'-host-tls'],{encoding:'utf8',maxBuffer:32*1024*1024,stdio:['ignore','pipe','pipe']}).split('\n').filter(x=>x.includes('/grants/verify'));
  const verifyMillis=logs.map(x=>Number(x.trim().split(' ').at(-1))*1000);assert.ok(verifyMillis.every(Number.isFinite));
  const report={profile:callCount+' calls x30 real identified LiveKit participants; 3 bursts + concurrent receipt replays',durationMillis:Date.now()-started,submitToAckMillis:summary(ackTimes),acceptedAtToModeratorDOMMillis:summary(lags),acceptedAtToModeratorDOMLowerBoundMillis:summary(lagLowerBounds),lagMeasurementUncertaintyMillis:summary(uncertainties),snapshotRequestBoundMillis:summary(requestBounds),rawUncalibratedMillis:summary(rawLags),clockWindows,lagBound:'Read-only PostgreSQL clock probes bracket acceptedAt by server event order; browser performance.now sampled before query-send and after query-response. Upper=DOM minus earlier probe start; lower=DOM minus later probe end. No cross-clock offset/rate assumption. Matching-snapshot request bound retained.',verifyMillis:summary(verifyMillis),verifyRequests:logs.length,requestsPerAnswer:logs.length/ackTimes.length,httpRetries,streamErrors,errors};
  writeFileSync(file+'.load-result',JSON.stringify(report,null,2));reportWritten=true;console.log(JSON.stringify(report));assert.equal(errors.length,0);assert.ok(streamErrors.every(x=>x.length===0),'Healthy participant SSE must stay open');if(callCount===1)assert.ok(Math.max(...lags)<=1000,'AC020 single-call aggregate bound exceeds1s');
} catch(error) {
  const metrics={result:'FAIL',acceptedAckCount:ackTimes.length,lagSamples:lags.length,httpRetries,submitToAckMillis:ackTimes.length?summary(ackTimes):null,acceptedAtToModeratorDOMMillis:lags.length?summary(lags):null};
  writeFileSync(file+'.load-failure',JSON.stringify({...metrics,error:String(error.message).slice(0,500)},null,2));
  // Keep the CI artifact numeric/sanitized even on early failure, replacing any stale local result.
  if(!reportWritten)writeFileSync(file+'.load-result',JSON.stringify(metrics,null,2));
  throw error;
} finally {closing=true;clockReader?.close();await browser.close();}
