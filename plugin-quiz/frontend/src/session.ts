import { useEffect, useState } from 'react';
import { ready, transition, type Command, type Quiz, type Session } from './quiz';
import type { LaunchParams } from '@dwspurpleteam/plugin-frontend-sdk';

// Both demo frames share one tab and one participant. Only this adapter writes snapshots.
export function useDemoSession(context: LaunchParams) {
  const key = JSON.stringify(['plugin-quiz-v1', context.call.id, context.session.id]);
  function read(): Session | null {
    const raw = sessionStorage.getItem(key);
    return raw ? JSON.parse(raw) : null;
  }
  const [session, setSession] = useState(read);
  const [, redraw] = useState(0);
  function write(next: Session | null) {
    if (next) sessionStorage.setItem(key, JSON.stringify(next));
    else sessionStorage.removeItem(key);
    setSession(next);
  }
  function send(command: Command) {
    const current = read();
    if (!current) return;
    const next = transition(current, command);
    if (next !== current) write(next);
  }
  useEffect(() => {
    function sync(event: StorageEvent) {
      if (event.key === key || event.key === null) setSession(read());
    }
    window.addEventListener('storage', sync);
    setSession(read());
    return () => window.removeEventListener('storage', sync);
  }, [key]);
  useEffect(() => {
    if (session?.deadline == null) return;
    const timer = window.setInterval(() => {
      send({ type: 'tick' });
      redraw((n) => n + 1);
    }, 250);
    return () => window.clearInterval(timer);
  }, [key, session?.deadline]);
  return { session, send, save: (q: Quiz) => write(ready(q)), reset: () => write(null) };
}
