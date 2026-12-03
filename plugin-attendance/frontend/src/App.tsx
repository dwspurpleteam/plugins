import { init } from '@dwspurpleteam/plugin-frontend-sdk';
import { type CSSProperties, useEffect, useState } from 'react';
import { ApiError } from './api';
import { type LaunchContext, initialView, readContext, withParticipant } from './context';
import { type ParticipantLabel, labelsFor } from './participants';
import { formatDuration, formatGap, formatTime, plural } from './time';
import type { CallSnapshot, CallStatus, Participant } from './types';
import { useNow } from './useNow';
import { useSnapshot } from './useSnapshot';
import { ReportDownload } from './ReportDownload';
import { Archive } from './Archive';

export function App() {
  const [context, setContext] = useState(readContext);
  const [view, setView] = useState(initialView);
  const [participantId, setParticipantId] = useState(() => readContext().participantId);

  useEffect(() => {
    if (!context.callId || window.parent === window) return;
    const sdk = init();
    let active = true;
    sdk.getLaunchParams().then((params) => {
      if (!active || params.call.id !== context.callId) return;
      setContext((current) => withParticipant(current, params.call.id, params.session.id));
      setParticipantId((current) => current ?? params.session.id);
    }).catch(() => {});
    return () => { active = false; sdk.destroy(); };
  }, [context.callId]);
  return (
    <div className="plugin-shell">
      <nav className="plugin-nav" aria-label="Посещаемость">
        {context.callId && (
          <button type="button" aria-pressed={view === 'call'} onClick={() => setView('call')}>Звонок</button>
        )}
        <button type="button" aria-pressed={view === 'archive'} onClick={() => setView('archive')}>Архив</button>
      </nav>
      <div className="plugin-content">
        {view === 'call' && context.callId
          ? <Attendance callId={context.callId} context={context} />
          : <Archive initialParticipantId={participantId} onParticipantIdChange={setParticipantId} />}
      </div>
    </div>
  );
}

function Attendance({ callId, context }: { callId: string; context: LaunchContext }) {
  const { snapshot, error, clockOffsetMs } = useSnapshot(callId);
  const now = useNow(5000) + clockOffsetMs;
  const notices = noticesFor(snapshot, error);

  return (
    <div className="app">
      <Header snapshot={snapshot} />
      {/* Уведомления прокручиваются вместе со списком: в маленьком окне они не закрывают участников. */}
      <main className={error && snapshot ? 'list stale' : 'list'}>
        {notices.map((notice) => (
          <p key={notice.text} className={`notice ${notice.tone}`}>
            {notice.text}
          </p>
        ))}
        {snapshot ? (
          <Lists snapshot={snapshot} now={now} you={context.participantId} />
        ) : (
          !error && <p className="empty">Загрузка…</p>
        )}
      </main>
      <ReportDownload key={callId} callId={callId} />
      <footer className="foot" title="Идентификатор звонка (SID комнаты) и имя комнаты">
        {callId}
        {context.roomId && ` · ${context.roomId}`}
      </footer>
    </div>
  );
}

const STATUS: Record<CallStatus, { text: string; tone: string }> = {
  CONNECTING: { text: 'Подключение', tone: 'muted' },
  TRACKING: { text: 'Онлайн', tone: 'ok' },
  RECONNECTING: { text: 'Нет связи', tone: 'warn' },
  ENDED: { text: 'Завершён', tone: 'muted' },
  FAILED: { text: 'Ошибка', tone: 'err' },
  STOPPED: { text: 'Отключён', tone: 'muted' },
};

function Header({ snapshot }: { snapshot: CallSnapshot | null }) {
  const status = snapshot ? STATUS[snapshot.status] : null;
  return (
    <header className="top">
      <div className="headline">
        <span className="count" aria-label="Участников в звонке">
          {snapshot ? snapshot.present.length : '–'}
        </span>
        <div>
          <h1>Посещаемость</h1>
          <p>{snapshot?.status === 'ENDED' ? 'звонок завершён'
            : snapshot?.status === 'FAILED' || snapshot?.status === 'RECONNECTING' || snapshot?.status === 'STOPPED'
              ? 'последний известный состав' : 'в звонке сейчас'}</p>
        </div>
      </div>
      <div className="badges">
        {snapshot?.source === 'fake' && (
          <span className="badge demo" title="Плагин запущен с attendance.source=fake: события генерируются">
            Демо
          </span>
        )}
        {status && <span className={`badge dot ${status.tone}`}>{status.text}</span>}
      </div>
    </header>
  );
}

interface Notice {
  tone: 'info' | 'warn' | 'err' | 'muted';
  text: string;
}

function noticesFor(snapshot: CallSnapshot | null, error: ApiError | null): Notice[] {
  const notices: Notice[] = [];
  if (error) {
    notices.push({
      tone: error.status === 404 ? 'info' : 'err',
      text: error.status === 404
        ? 'Текущий состав звонка недоступен. Если история сохранена, её можно скачать в отчёте.'
        : snapshot ? `${error.message}. Показаны данные на ${formatTime(snapshot.serverTime)}` : error.message,
    });
  }
  if (!snapshot) {
    return notices;
  }
  if (snapshot.persistencePending) {
    notices.push({ tone: 'warn', text: 'История временно не сохраняется. Данные хранятся в памяти; повторяем запись.' });
  }
  const reason = snapshot.statusMessage ? ` (${snapshot.statusMessage})` : '';
  switch (snapshot.status) {
    case 'CONNECTING':
      notices.push(
        snapshot.statusMessage
          ? { tone: 'warn', text: `Не удаётся подключиться к событиям звонка${reason}. Повторяем…` }
          : { tone: 'muted', text: 'Подключаемся к событиям звонка…' },
      );
      break;
    case 'RECONNECTING':
      notices.push({
        tone: 'warn',
        text: `Связь с платформой звонков потеряна${reason}, переподключаемся. Входы и выходы за это время могут не попасть в список`,
      });
      break;
    case 'FAILED':
      notices.push({ tone: 'err', text: `Отслеживание остановлено${reason}` });
      break;
    case 'STOPPED':
      notices.push({ tone: 'info', text: snapshot.stoppedAt
        ? `Плагин отключён в ${formatTime(snapshot.stoppedAt)}.`
        : 'Плагин отключён.' });
      break;
    case 'ENDED':
      notices.push({
        tone: 'info',
        text: snapshot.endedAt ? `Звонок завершён в ${formatTime(snapshot.endedAt)}` : 'Звонок завершён',
      });
      break;
    case 'TRACKING': {
      const closedGaps = snapshot.gaps.filter((gap) => gap.to !== null);
      const last = closedGaps.at(-1);
      if (last?.to) {
        const count = closedGaps.length;
        const times = count > 1 ? ` ${count} ${plural(count, ['раз', 'раза', 'раз'])}, последний —` : '';
        notices.push({
          tone: 'warn',
          text: `Связь с платформой прерывалась${times} ${formatGap(last.from, last.to)}: список может быть неточным`,
        });
      }
      break;
    }
  }
  return notices;
}

function Lists({ snapshot, now, you }: { snapshot: CallSnapshot; now: number; you: string | null }) {
  const active = snapshot.status === 'TRACKING' || snapshot.status === 'RECONNECTING';
  const labels = labelsFor([...snapshot.present, ...snapshot.left].map(participant => participant.participantId));
  const openGap = snapshot.gaps.find(gap => gap.to === null);
  const observedUntil = snapshot.stoppedAt ?? openGap?.from;
  const observedNow = observedUntil ? Math.min(now, Date.parse(observedUntil)) : now;
  const row = (participant: Participant) => (
    <PersonRow
      key={participant.participantId}
      participant={participant}
      label={labels.get(participant.participantId)!}
      now={observedNow}
      you={you}
    />
  );

  return (
    <>
      {snapshot.trackingSince && (
        <p className="hint">
          Учёт присутствия начался в {formatTime(snapshot.trackingSince)}.
        </p>
      )}
      {snapshot.present.length > 0 ? (
        <ul className="people">{snapshot.present.map(row)}</ul>
      ) : (
        active && <EmptyCall snapshot={snapshot} />
      )}
      {snapshot.left.length > 0 && (
        <details className="left" open={snapshot.status === 'ENDED'}>
          <summary>Покинули звонок · {snapshot.left.length}</summary>
          <ul className="people">{snapshot.left.map(row)}</ul>
        </details>
      )}
    </>
  );
}

function EmptyCall({ snapshot }: { snapshot: CallSnapshot }) {
  const suspiciousId = snapshot.source === 'streamapi' && !snapshot.callId.startsWith('RM_');
  return (
    <div className="empty">
      <p>Пока никто не вошёл</p>
      {suspiciousId && (
        <p className="tip">
          callId обычно выглядит как <code>RM_…</code>: это SID комнаты LiveKit, а не её имя
        </p>
      )}
    </div>
  );
}

function PersonRow({
  participant,
  label,
  now,
  you,
}: {
  participant: Participant;
  label: ParticipantLabel & { showTag: boolean };
  now: number;
  you: string | null;
}) {
  const { joinedAt, leftAt } = participant;
  let meta: string;
  if (leftAt === null) {
    meta = joinedAt ? `с ${formatTime(joinedAt)} · ${formatDuration(now - Date.parse(joinedAt))}` : 'в звонке';
  } else if (joinedAt) {
    meta = `${formatTime(joinedAt)}–${formatTime(leftAt)} · ${formatDuration(Date.parse(leftAt) - Date.parse(joinedAt))}`;
  } else {
    meta = `выход в ${formatTime(leftAt)} · вход до начала отслеживания`;
  }

  return (
    <li className={leftAt === null ? 'person' : 'person gone'} title={participant.participantId}>
      <span className="avatar" style={{ '--hue': label.hue } as CSSProperties} aria-hidden="true">
        {label.initials}
      </span>
      <div className="who">
        <div className="name">
          <span className="text">{label.name}</span>
          {label.showTag && <span className="tag">#{label.tag}</span>}
          {participant.participantId === you && <span className="you">вы</span>}
        </div>
        <div className="meta">{meta}</div>
      </div>
    </li>
  );
}
