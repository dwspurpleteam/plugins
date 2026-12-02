import { useState } from 'react';
import { Actions, Panel } from './components';
import { grade, type Session } from './quiz';

// Project only fields visible to this participant. The backend will own this projection.
export function participantView(s: Session) {
  const q = s.quiz.questions[s.index],
    a = s.answers[s.index];
  const reveal = s.quiz.rules.reveal;
  const showKey = reveal === 'question' && (!s.open || (!!a && !s.quiz.rules.allowChange));
  return {
    phase: s.phase,
    title: s.quiz.title,
    index: s.index,
    total: s.answers.length,
    deadline: s.deadline,
    open: s.open,
    text: q.text,
    multiple: q.multiple,
    options: q.options,
    accepted: a,
    allowChange: s.quiz.rules.allowChange,
    correct: showKey ? q.correct : [],
    results:
      s.phase === 'COMPLETED' && reveal !== 'never'
        ? s.quiz.questions.map((item, i) => ({
            text: item.text,
            grade: grade(s.answers[i], item.correct),
            correct: item.correct.map((n) => item.options[n]),
          }))
        : null,
    previous:
      s.index > 0 && reveal === 'question'
        ? {
            grade: grade(s.answers[s.index - 1], s.quiz.questions[s.index - 1].correct),
            correct: s.quiz.questions[s.index - 1].correct.map(
              (n) => s.quiz.questions[s.index - 1].options[n],
            ),
          }
        : null,
  };
}
type View = ReturnType<typeof participantView>;
function AnswerForm({ v, submit }: { v: View; submit: (a: number[]) => void }) {
  const [selection, select] = useState<number[]>(v.accepted ?? []);
  const locked = !v.open || (!!v.accepted && !v.allowChange);
  const unchanged =
    v.accepted?.length === selection.length && selection.every((n) => v.accepted?.includes(n));
  return (
    <>
      <h2>{v.text}</h2>
      <fieldset>
        <legend>{v.multiple ? 'Несколько вариантов ответа' : 'Один вариант ответа'}</legend>
        {v.options.map((o, i) => (
          <label className={'choice ' + (v.correct.includes(i) ? 'right' : '')} key={i}>
            <input
              type={v.multiple ? 'checkbox' : 'radio'}
              name="answer"
              checked={(locked ? (v.accepted ?? []) : selection).includes(i)}
              disabled={locked}
              onChange={(e) =>
                select(
                  v.multiple
                    ? e.target.checked
                      ? [...selection, i]
                      : selection.filter((n) => n !== i)
                    : [i],
                )
              }
            />
            {o}
          </label>
        ))}
      </fieldset>
      {v.accepted && (
        <div className="notice" role="status">
          ✓ Ответ принят{v.correct.length ? ' · ' + grade(v.accepted, v.correct) : ''}
        </div>
      )}
      {!v.open && <p>Приём ответов завершён. Ожидайте следующего вопроса.</p>}
      {!locked && (
        <Actions>
          <button disabled={!selection.length || unchanged} onClick={() => submit(selection)}>
            {v.accepted ? 'Изменить ответ' : 'Подтвердить'}
          </button>
        </Actions>
      )}
    </>
  );
}
export function Participant({ v, submit }: { v: View | null; submit: (a: number[]) => void }) {
  const [entered, enter] = useState(false);
  if (!v || v.phase === 'READY')
    return (
      <Panel title="Ожидание викторины" badge="Участник" name={v?.title ?? 'Плагин викторины'}>
        <p>Вопрос появится, когда модератор запустит викторину.</p>
      </Panel>
    );
  if (v.phase === 'COMPLETED')
    return (
      <Panel title="Викторина завершена" badge="Участник" name={v.title}>
        {v.results ? (
          <>
            <div className="result">
              {v.results.some((r) => r.correct.length)
                ? 'Ваш результат · ' +
                  v.results.filter((r) => r.grade === 'Правильно').length +
                  ' / ' +
                  v.results.filter((r) => r.correct.length).length +
                  ' правильных'
                : 'Викторина без автоматической проверки'}
            </div>
            {v.results.map((r, i) => (
              <details key={i}>
                <summary>{r.text}</summary>
                <p>
                  {r.grade}
                  {r.correct.length > 0 && ' · ' + r.correct.join(', ')}
                </p>
              </details>
            ))}
          </>
        ) : (
          <>
            <h2>Спасибо за участие!</h2>
            <p>Результаты скрыты настройками модератора.</p>
          </>
        )}
      </Panel>
    );
  if (!entered && !v.accepted)
    return (
      <Panel title="Викторина началась" badge="Участник" name={v.title} timer={v.deadline}>
        <p>Модератор запустил викторину «{v.title}».</p>
        <h2>Вопросов: {v.total}</h2>
        <Actions>
          <button onClick={() => enter(true)}>К вопросу</button>
        </Actions>
      </Panel>
    );
  return (
    <Panel
      title={v.open ? 'Вопрос открыт' : 'Вопрос закрыт'}
      name={v.title}
      badge={v.index + 1 + ' из ' + v.total}
      timer={v.deadline}
    >
      {v.previous && (
        <p>
          Предыдущий вопрос · {v.previous.grade}
          {v.previous.correct.length > 0 && ' · ' + v.previous.correct.join(', ')}
        </p>
      )}
      <AnswerForm key={v.index} v={v} submit={submit} />
    </Panel>
  );
}
