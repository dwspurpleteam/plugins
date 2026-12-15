import test from 'node:test';
import assert from 'node:assert/strict';
import {ApiFailure,QuizApi,ResponseScope,SseParser,newerSnapshot,serverClockOffset,countdownSeconds} from '../src/api.ts';

test('validation failure retains bounded field paths but discards reflected values and messages',()=>{
 const failure=new ApiFailure(422,'INVALID_DEFINITION',[{path:'options',message:'PRIVATE',value:'PRIVATE'},{path:'<script>'},null]);
 assert.deepEqual(failure.fieldErrors,[{path:'options'}]);
 assert.equal(JSON.stringify(failure).includes('PRIVATE'),false);
 assert.equal(new ApiFailure(422,'INVALID_DEFINITION',Array(100).fill({path:'title'})).fieldErrors.length,20);
});

test('countdown corrects skew with server time and RTT midpoint without deciding domain transitions',()=>{
 const server='2026-01-01T00:00:00Z',deadline='2026-01-01T00:00:10Z';const now=Date.parse(server)+3600000;
 const offset=serverClockOffset(server,now-50,now+50);assert.equal(offset,-3600000);
 assert.equal(countdownSeconds(deadline,now+9999,offset),1);assert.equal(countdownSeconds(deadline,now+10000,offset),0);
 assert.equal(countdownSeconds(deadline,now+20000,offset),0);
});

test('role quiz and session invalidation rejects previously authorized delayed data',async()=>{
 const scope=new ResponseScope();let finish;
 const pending=scope.run(()=>new Promise(resolve=>finish=resolve));
 scope.invalidate();finish({definition:'privileged'});await assert.rejects(pending,/STALE_RESPONSE/);
 assert.deepEqual(await scope.run(async()=>({fresh:true})),{fresh:true});
});

const launch = token => ({schemaVersion:2,activationId:'799f032c-0260-4b80-b9ad-7b05ab39a2cb',roomId:'room',runtimeCallId:'call',subjectId:'own',apiBaseUrl:'https://meet.example/apps/plugin-quiz/api/v1',accessToken:token.repeat(43),expiresAt:new Date(Date.now()+120000).toISOString(),pluginId:'quiz', session:{id:'device'}, identity:{kind:'account',identified:true}, platformRole:'moderator', platformPermissions:{meetingJoin:true}});
const sdk = values => ({getLaunchContext:async()=>values.length>1 ? values.shift() : values[0],getLaunchParams:async()=>({}),destroy(){this.destroyed=true;}});
test('incremental SSE parses CRLF split at every boundary and multiline data without leaking buffers',()=>{
 const text=': comment\r\nevent: state.changed\r\ndata: {"schemaVersion":1,\r\ndata: "type":"state.changed"}\r\n\r\n';
 for(let split=0;split<=text.length;split++){const parser=new SseParser();const frames=[...parser.feed(text.slice(0,split)),...parser.feed(text.slice(split))];assert.equal(frames.length,1);assert.equal(JSON.parse(frames[0]).type,'state.changed');}
 assert.throws(()=>new SseParser().feed('x'.repeat(65537)),/STREAM_FRAME_LIMIT/);
});
test('version ordering uses own revision for speakers and global version only for moderators',()=>{
 const p={quizId:'q',role:'speaker',viewVersion:{controlVersion:3,answerRevision:2}};
 assert.equal(newerSnapshot(p,{...p,viewVersion:{controlVersion:3,answerRevision:1}}),false);
 assert.equal(newerSnapshot(p,{...p,viewVersion:{controlVersion:4,answerRevision:0}}),true);
 assert.equal(newerSnapshot(p,{...p,quizId:'new'}),true);
 assert.equal(newerSnapshot({quizId:'q',role:'moderator',stateVersion:9},{quizId:'q',role:'moderator',stateVersion:8}),false);
});
test('401 refresh uses SDK and preserves exact command requestId, no cookies URL grant or redirect',async()=>{
 const original=globalThis.fetch; const calls=[]; const bridge=sdk([launch('a'),launch('b')]); const api=new QuizApi(bridge,'https://meet.example');
 globalThis.fetch=async(url,options)=>{calls.push({url,options});return calls.length===1 ? new Response('{}',{status:401}) : Response.json({ok:true});};
 try { const body={requestId:'same',optionIds:['x']}; assert.deepEqual(await api.request('/answers','POST',body),{ok:true});
 assert.equal(calls.length,2); assert.equal(calls[0].options.body,calls[1].options.body);
 for(const c of calls){assert.equal(c.options.credentials,'omit');assert.equal(c.options.cache,'no-store');assert.equal(c.options.redirect,'error');assert.equal(c.url.includes('a'.repeat(43)),false);assert.equal(c.url.includes('b'.repeat(43)),false);}
 assert.equal(calls[1].options.headers.Authorization,'Bearer '+'b'.repeat(43));
 } finally {api.destroy();globalThis.fetch=original;} assert.equal(bridge.destroyed,true);
});
test('technical retry reuses serialized mutation while unsafe API bases never receive credentials',async()=>{
 const original=globalThis.fetch; const calls=[]; const api=new QuizApi(sdk([launch('a')]),'https://meet.example');
 globalThis.fetch=async(url,options)=>{calls.push(options.body);return calls.length===1 ? Response.json({code:'DEPENDENCY_UNAVAILABLE'},{status:503}) : Response.json({ok:true});};
 try {await api.request('/commands','POST',{requestId:'stable'});assert.equal(calls[0],calls[1]);
 const bad=new QuizApi(sdk([{...launch('a'),apiBaseUrl:'https://evil.example'}]),'https://meet.example');
 await assert.rejects(bad.request('/state'),/INVALID_API_BASE/);assert.equal(calls.length,2);bad.destroy();
 } finally {api.destroy();globalThis.fetch=original;}
});
test('a current permission denial invalidates previously displayed privileged state immediately',async()=>{
 const original=globalThis.fetch; const api=new QuizApi(sdk([launch('a')]),'https://meet.example');let revoked=0;
 api.onAccessDenied=()=>revoked++;globalThis.fetch=async()=>Response.json({code:'ACCESS_DENIED'},{status:403});
 try{await assert.rejects(api.request('/library/templates'),/ACCESS_DENIED/);assert.equal(revoked,1);}finally{api.destroy();globalThis.fetch=original;}
});
test('destroy aborts pending requests and prevents late grant completion from reopening a session',async()=>{
 const original=globalThis.fetch; const bridge=sdk([launch('a')]); const api=new QuizApi(bridge,'https://meet.example'); let started;
 const ready=new Promise(resolve=>started=resolve);
 globalThis.fetch=async(url,options)=>new Promise((resolve,reject)=>{started();options.signal.addEventListener('abort',()=>reject(Error('aborted')),{once:true});});
 try {const pending=api.request('/state');await ready;api.destroy();await assert.rejects(pending,/aborted/);await assert.rejects(api.launch(),/SESSION_CLOSED/);}finally{globalThis.fetch=original;}
 let deliver; const slow={...bridge,getLaunchContext:()=>new Promise(resolve=>deliver=resolve)};const late=new QuizApi(slow,'https://meet.example');const pending=late.launch();late.destroy();deliver(launch('a'));await assert.rejects(pending,/SESSION_CLOSED/);
});
test('stream obtains fresh grant, validates activation and cleans up its reader on abort',async()=>{
 const original=globalThis.fetch; const bridge=sdk([launch('a')]); const api=new QuizApi(bridge,'https://meet.example'); let cancel=false,optionsSeen;
 const source=new ReadableStream({start(controller){controller.enqueue(new TextEncoder().encode('data: '+JSON.stringify({schemaVersion:1,activationId:launch('a').activationId,type:'sync.required'})+'\n\n'));controller.close();},cancel(){cancel=true;}});
 globalThis.fetch=async(url,options)=>{optionsSeen=options;return new Response(source,{headers:{'Content-Type':'text/event-stream'}});};
 let hints=0,connected=[];try{await api.stream(new AbortController().signal,()=>hints++,v=>connected.push(v));assert.equal(hints,2);assert.deepEqual(connected,[true,false]);assert.equal(optionsSeen.signal.aborted,true);assert.equal(optionsSeen.credentials,'omit');assert.equal(source.locked,false);}finally{api.destroy();globalThis.fetch=original;}
});
test('role refresh aborts old privileged reads and SSE without retrying stale operations',async()=>{
 const original=globalThis.fetch, initial=launch('a');
 const api=new QuizApi(sdk([initial,initial,{...launch('b'),platformRole:'speaker'}]),'https://meet.example');
 let started=0,ready;const bothStarted=new Promise(resolve=>ready=resolve);let changed=0,source;
 api.onContextChange=()=>changed++;
 globalThis.fetch=async(url,options)=>{
  if(++started===2)ready();
  if(url.endsWith('/events')) {
   source=new ReadableStream({start(controller){options.signal.addEventListener('abort',()=>controller.error(options.signal.reason),{once:true});}});
   return new Response(source,{headers:{'Content-Type':'text/event-stream'}});
  }
  return new Promise((resolve,reject)=>options.signal.addEventListener('abort',()=>reject(options.signal.reason),{once:true}));
 };
 try {
  await api.launch();const read=api.request('/library/templates'),stream=api.stream(new AbortController().signal,()=>{},()=>{});
  const readsDone=assert.rejects(read,/STALE_RESPONSE/),streamDone=assert.rejects(stream,/STALE_RESPONSE/);
  await bothStarted;await api.launch(true);await Promise.all([readsDone,streamDone]);
  assert.equal(changed,1);assert.equal(started,2);assert.equal(source.locked,false);
 }finally{api.destroy();globalThis.fetch=original;}
});
