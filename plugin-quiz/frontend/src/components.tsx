import type { ReactNode } from 'react';
import type { Rules } from './quiz';

export function Panel({
  title,
  badge,
  name,
  timer,
  children,
}: {
  title: string;
  badge?: string;
  name?: string;
  timer?: number | null;
  children: ReactNode;
}) {
  const remaining = timer == null ? null : Math.max(0, Math.ceil((timer - Date.now()) / 1000));
  return (
    <main>
      <h1>{title}</h1>
      {name && (
        <div className="row identity">
          <div className="chip">
            <b>{badge}</b>
            {name}
          </div>
          {remaining !== null && (
            <time>
              {Math.floor(remaining / 60)}:{String(remaining % 60).padStart(2, '0')}
            </time>
          )}
        </div>
      )}
      {children}
    </main>
  );
}
export function Actions({ children }: { children: ReactNode }) {
  return <footer>{children}</footer>;
}
export function RulesForm({ rules, change }: { rules: Rules; change: (r: Rules) => void }) {
  return (
    <div className="fields">
      <label>
        Таймер
        <select
          value={rules.mode}
          onChange={(e) => change({ ...rules, mode: e.target.value as Rules['mode'] })}
        >
          <option value="manual">Без таймера</option>
          <option value="question">На каждый вопрос</option>
          <option value="total">На викторину</option>
        </select>
      </label>
      {rules.mode !== 'manual' && (
        <label>
          Время в секундах
          <input
            type="number"
            min="1"
            max="86400"
            value={rules.seconds || ''}
            onChange={(e) => change({ ...rules, seconds: Number(e.target.value) })}
          />
        </label>
      )}
      <label>
        Когда показать правильные ответы
        <select
          value={rules.reveal}
          onChange={(e) => change({ ...rules, reveal: e.target.value as Rules['reveal'] })}
        >
          <option value="question">После вопроса</option>
          <option value="final">После викторины</option>
          <option value="never">Скрыть</option>
        </select>
      </label>
      <label className="choice">
        <input
          type="checkbox"
          checked={rules.allowChange}
          onChange={(e) => change({ ...rules, allowChange: e.target.checked })}
        />
        Разрешить изменение ответа
      </label>
    </div>
  );
}
