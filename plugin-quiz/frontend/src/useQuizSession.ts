import { useEffect, useRef, useState } from 'react';
import { init } from '@dwspurpleteam/plugin-frontend-sdk';
import { QuizApi, newerSnapshot, type Snapshot } from './api';

export function useQuizSession(activationId: string, hostOrigin: string) {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null); const [error,setError] = useState(''); const [pending,setPending] = useState(false);
  const client = useRef<QuizApi | null>(null); const synchronize = useRef<() => Promise<void>>(async () => {});
  useEffect(() => {
    const sdk = init({hostOrigin,activationId}); const api = new QuizApi(sdk,hostOrigin); client.current = api;
    const abort = new AbortController(); let active = true, live = false, generation = 0, sequence = 0, applied = 0, scheduled = false, inFlight = false, again = false;
    api.onContextChange = () => { generation++; if (active) setSnapshot(null); };
    async function sync() {
      if (!active) return;
      if (inFlight) { again = true; return; }
      inFlight = true; const epoch = generation, request = ++sequence;
      try {
        const state = await api.request<Snapshot>('/state','GET',undefined,abort.signal);
        if (active && epoch === generation && request >= applied) { applied = request; setSnapshot(old => newerSnapshot(old,state) ? state : old); setError(''); }
      } catch (failure) { if (active) setError((failure as {hostCode?: string}).hostCode === 'QUIZ_IDENTIFICATION_REQUIRED'
        ? 'Для участия войдите в аккаунт или используйте персональную ссылку приглашения.'
        : 'Связь с сервером недоступна. Состояние будет проверено повторно.'); }
      finally { inFlight = false; if (again) { again = false; hint(); } }
    }
    function hint() { if (scheduled || !active) return; scheduled = true; setTimeout(() => { scheduled = false; void sync(); },50); }
    synchronize.current = sync;
    async function connect() {
      let backoff = 1000;
      while (active) {
        try { await api.stream(abort.signal,hint,value => { live = value; }); backoff = 1000; }
        catch { /* No credentials or raw host errors enter UI/logs. Polling remains active. */ }
        if (active) await new Promise<void>(resolve => { const timer = setTimeout(() => { abort.signal.removeEventListener('abort',done); resolve(); },backoff); function done() { clearTimeout(timer); resolve(); } abort.signal.addEventListener('abort',done,{once:true}); });
        backoff = Math.min(15000,backoff*2);
      }
    }
    let elapsed = 0; const poll = setInterval(() => { elapsed++; if (!live || elapsed%5 === 0) void sync(); },1000);
    const visibility = () => { if (!document.hidden) hint(); }; document.addEventListener('visibilitychange',visibility);
    void sdk.getLaunchParams().catch(() => {}); void sync(); void connect();
    return () => { active = false; abort.abort(); clearInterval(poll); document.removeEventListener('visibilitychange',visibility); api.destroy(); client.current = null; };
  },[activationId,hostOrigin]);
  async function mutate<T>(path: string, body: Record<string,unknown>, method='POST'): Promise<T> {
    const api = client.current; if (!api) throw Error('SESSION_UNAVAILABLE');
    setPending(true); setError('');
    try { return await api.request<T>(path,method,{...body,requestId:crypto.randomUUID()}); }
    catch (failure) { setError('Операция не выполнена. Проверьте актуальное состояние и повторите.'); throw failure; }
    finally { setPending(false); await synchronize.current(); }
  }
  return {snapshot,error,pending,mutate,refresh:() => synchronize.current(),get:<T>(path:string) => client.current!.request<T>(path),
    validate:(definition:unknown) => client.current!.request<{valid:boolean;normalizedDefinition?:unknown;warnings:unknown[]}>('/quiz/validate','POST',{definition})};
}
