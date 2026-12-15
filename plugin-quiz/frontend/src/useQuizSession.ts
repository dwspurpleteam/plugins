import { useEffect, useRef, useState } from 'react';
import { init } from '@dwspurpleteam/plugin-frontend-sdk';
import {
  ApiFailure,
  QuizApi,
  ResponseScope,
  newerSnapshot,
  serverClockOffset,
  type Snapshot
} from './api';

export function useQuizSession(activationId: string, hostOrigin: string) {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null);
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  const [clockOffset, setClockOffset] = useState(0);
  const client = useRef<QuizApi | null>(null);
  const synchronize = useRef<(force?: boolean) => Promise<void>>(async () => { });
  const scope = useRef(new ResponseScope());
  const latest = useRef<Snapshot | null>(null);
  const uncertain = useRef(new Map<string, string>());
  useEffect(() => {
    const sdk = init({ hostOrigin, activationId, pluginId: 'quiz' });
    const api = new QuizApi(sdk, hostOrigin);
    client.current = api;
    const abort = new AbortController();
    let active = true,
      live = false,
      generation = 0,
      sequence = 0,
      applied = 0,
      scheduled = false,
      inFlight: Promise<void> | null = null,
      again = false;
    function invalidate() {
      generation++;
      scope.current.invalidate();
      latest.current = null; if (active) setSnapshot(null);
    }
    api.onContextChange = invalidate;
    api.onAccessDenied = invalidate;
    async function sync(force = false): Promise<void> {
      if (!active) return;
      if (inFlight) {
        again = true;
        await inFlight;
        if (force && active) await sync(true);
        return;
      }
      const current = read();
      inFlight = current;
      try {
        await current;
      } finally {
        inFlight = null;
        if (again) {
          again = false;
          hint();
        }
      }
    }
    async function read() {
      const epoch = generation,
        request = ++sequence;
      try {
        const context = await api.launch();
        const requestStart = Date.now();
        const state = await api.request<Snapshot>('/state', 'GET', undefined, abort.signal);
        const offset = serverClockOffset(state.serverTime, requestStart, Date.now());
        if (state.activationId !== activationId || state.callId !== context.runtimeCallId)
          throw new ApiFailure(403, 'CONTEXT_CHANGED');
        if (
          active &&
          epoch === generation &&
          request >= applied &&
          newerSnapshot(latest.current, state)
        ) {
          applied = request;
          if (latest.current?.role !== state.role || latest.current?.quizId !== state.quizId)
            scope.current.invalidate();
          latest.current = state;
          setSnapshot(state);
          setClockOffset(offset);
          setError('');
        }
      } catch (failure) {
        if (active && failure instanceof ApiFailure && [401, 403, 404].includes(failure.status))
          invalidate();
        if (active)
          setError(
            ((failure as { hostCode?: string }).hostCode === 'QUIZ_IDENTIFICATION_REQUIRED' || failure instanceof ApiFailure && failure.code === 'QUIZ_IDENTIFICATION_REQUIRED')
              ? 'Для участия войдите в аккаунт или используйте персональную ссылку приглашения.'
              : 'Связь с сервером недоступна. Состояние будет проверено повторно.');
      }
    }
    function hint() {
      if (scheduled || !active) return;
      scheduled = true;
      setTimeout(() => {
        scheduled = false;
        void sync();
      }, 50);
    }
    synchronize.current = sync;
    async function connect() {
      let backoff = 1000;
      while (active) {
        try {
          await api.stream(abort.signal, hint, value => {
            live = value;
          });
          backoff = 1000;
        }
        catch {
          /* No credentials or raw host errors enter UI/logs. Polling remains active. */
        }
        if (active)
          await new Promise<void>(resolve => {
            const timer = setTimeout(() => {
              abort.signal.removeEventListener('abort', done);
              resolve();
            }, backoff);
            function done() {
              clearTimeout(timer);
              resolve();
            }
            abort.signal.addEventListener('abort', done, { once: true });
          });
        backoff = Math.min(15000, backoff * 2);
      }
    }
    let elapsed = 0;
    const poll = setInterval(() => {
      elapsed++;
      if (!live || elapsed % 5 === 0) void sync();
    }, 1000);
    const visibility = () => {
      if (!document.hidden) hint();
    };
    document.addEventListener('visibilitychange', visibility);
    void sdk.getLaunchParams().catch(() => { });
    void sync();
    void connect();
    return () => {
      active = false;
      scope.current.invalidate();
      latest.current = null;
      abort.abort();
      clearInterval(poll);
      document.removeEventListener('visibilitychange', visibility);
      api.destroy();
      client.current = null;
    };
  }, [activationId, hostOrigin]);
  async function mutate<T>(
    path: string,
    body: Record<string, unknown>, method = 'POST'): Promise<T> {
    const api = client.current;
    if (!api) throw Error('SESSION_UNAVAILABLE');
    const operation = JSON.stringify([activationId, method, path, body]);
    let requestId = uncertain.current.get(operation);
    if (!requestId) {
      if (uncertain.current.size >= 8) throw new ApiFailure(429, 'UNRESOLVED_OPERATION_LIMIT');
      requestId = crypto.randomUUID();
      uncertain.current.set(operation, requestId);
    }
    setPending(true);
    setError('');
    try {
      const result = await api.request<T>(path, method, { ...body, requestId });
      uncertain.current.delete(operation);
      return result;
    }
    catch (failure) {
      if (failure instanceof ApiFailure && [404, 409, 422].includes(failure.status))
        uncertain.current.delete(operation);
      if (api === client.current) {
        if (failure instanceof ApiFailure && [401, 403].includes(failure.status)) {
          scope.current.invalidate();
          latest.current = null;
          setSnapshot(null);
        }
        setError('Операция не выполнена. Проверьте актуальное состояние и повторите.');
      }
      throw failure;
    } finally {
      if (api === client.current) {
        await synchronize.current(true);
        setPending(false);
      }
    }
  }
  return {
    snapshot,
    error,
    pending,
    clockOffset,
    mutate,
    refresh: () => synchronize.current(),
    get: <T>(path: string) => scope.current.run(() => client.current!.request<T>(path)),
    validate: (definition: unknown) =>
      scope.current.run(() =>
        client.current!.request<{
          valid: boolean;
          normalizedDefinition?: unknown;
          warnings: unknown[];
          errors: unknown[]
}>('/quiz/validate', 'POST', { definition })
      )
  };
}
