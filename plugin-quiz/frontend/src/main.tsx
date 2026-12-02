import { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { init, type LaunchParams } from '@dwspurpleteam/plugin-frontend-sdk';
import { Panel } from './components';
import { Moderator } from './Moderator';
import { Participant, participantView } from './Participant';
import { Setup } from './Setup';
import { useDemoSession } from './session';
import './styles.css';

const roles = ['moderator', 'participant'] as const;
type Role = (typeof roles)[number];
const labels = { moderator: 'Модератор', participant: 'Участник' };
const demoContext: LaunchParams = {
  call: { id: 'demo-call', name: 'Демонстрационный звонок' },
  user: { id: 'demo-user', displayName: 'Участник', isGuest: false },
  session: { id: 'demo-participation' },
};
function BrowserDemo() {
  const host = useRef<HTMLDivElement>(null);
  const [role, choose] = useState<Role>('moderator');
  const [listening, setListening] = useState(false);
  useEffect(() => {
    function reply(e: MessageEvent) {
      if (e.origin !== location.origin || e.data?.type !== 'PluginGetLaunchParams') return;
      const frame = Array.from(host.current?.querySelectorAll('iframe') ?? []).find(
        (f) => f.contentWindow === e.source,
      );
      frame?.contentWindow?.postMessage(
        { type: 'PluginGetLaunchParamsResult', requestId: e.data.requestId, data: demoContext },
        location.origin,
      );
    }
    window.addEventListener('message', reply);
    setListening(true);
    return () => window.removeEventListener('message', reply);
  }, []);
  useEffect(() => {
    const frame = host.current?.querySelector<HTMLIFrameElement>(
      'iframe[data-demo-role="' + role + '"]',
    );
    if (!frame) return;
    let observer: ResizeObserver | undefined;
    function observe() {
      const body = frame?.contentDocument?.body;
      if (!body || !frame) return;
      observer?.disconnect();
      observer = new ResizeObserver(() => {
        frame.style.height = body.offsetHeight + 'px';
      });
      observer.observe(body);
    }
    observe();
    frame.addEventListener('load', observe);
    return () => {
      observer?.disconnect();
      frame.removeEventListener('load', observe);
    };
  }, [listening, role]);
  return (
    <div className="demo" ref={host}>
      <nav aria-label="Роль в демонстрации">
        <span>Демо в браузере</span>
        <div>
          {roles.map((r) => (
            <button key={r} aria-pressed={role === r} onClick={() => choose(r)}>
              {labels[r]}
            </button>
          ))}
        </div>
      </nav>
      <div className="window">
        <header>Плагин викторины</header>
        {listening &&
          roles.map((r) => (
            <iframe
              key={r}
              data-demo-role={r}
              title={labels[r]}
              hidden={role !== r}
              src="./?embedded"
            />
          ))}
      </div>
    </div>
  );
}
function SessionScreen({ context }: { context: LaunchParams }) {
  const adapter = useDemoSession(context);
  const s = adapter.session;
  // Only the same-origin demo host supplies this attribute. Meet defaults to participant.
  const moderator = window.frameElement?.getAttribute('data-demo-role') === 'moderator';
  if (moderator)
    return s ? (
      <Moderator s={s} send={adapter.send} reset={adapter.reset} />
    ) : (
      <Setup save={adapter.save} />
    );
  return (
    <Participant
      key={s ? 'quiz' : 'waiting'}
      v={s && participantView(s)}
      submit={(selection) => s && adapter.send({ type: 'answer', index: s.index, selection })}
    />
  );
}
function Embedded() {
  const [context, setContext] = useState<LaunchParams | null>(null);
  const [error, setError] = useState(false);
  const [attempt, retry] = useState(0);
  useEffect(() => {
    const sdk = init();
    let active = true;
    sdk
      .getLaunchParams()
      .then((c) => {
        if (active) setContext(c);
      })
      .catch(() => {
        if (active) setError(true);
      });
    return () => {
      active = false;
      sdk.destroy();
    };
  }, [attempt]);
  if (context) return <SessionScreen context={context} />;
  return (
    <Panel title={error ? 'Контекст звонка недоступен' : 'Подключение к звонку…'}>
      {error && (
        <button
          onClick={() => {
            setError(false);
            retry((n) => n + 1);
          }}
        >
          Повторить
        </button>
      )}
    </Panel>
  );
}
createRoot(document.getElementById('root')!).render(
  window.parent === window ? <BrowserDemo /> : <Embedded />,
);
