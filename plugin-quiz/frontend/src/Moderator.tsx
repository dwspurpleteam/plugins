import { Actions, Panel } from './components';
import { grade, type Session, type Command, type Quiz } from './quiz';

function download(quiz: Quiz) {
  const url = URL.createObjectURL(
    new Blob([JSON.stringify(quiz, null, 2)], { type: 'application/json' }),
  );
  const link = document.createElement('a');
  link.href = url;
  link.download = 'quiz.json';
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function Stats({ session, index }: { session: Session; index: number }) {
  const q = session.quiz.questions[index],
    a = session.answers[index];
  return (
    <section>
      <h2>{q.text}</h2>
      <div className="metrics">
        <div>
          Ответили<strong>{a ? 1 : 0} / 1</strong>
        </div>
        <div>
          Без ответа<strong>{a ? 0 : 1}</strong>
        </div>
        {q.correct.length > 0 && (
          <div>
            Верно<strong>{grade(a, q.correct) === 'Правильно' ? 1 : 0}</strong>
          </div>
        )}
      </div>
      <h3>Распределение ответов</h3>
      {q.options.map((o, i) => (
        <div key={i} className="bar">
          <span>
            {o}
            {!session.open && q.correct.includes(i) && ' ✓'}
          </span>
          <strong>{a?.includes(i) ? 1 : 0}</strong>
          <progress max={1} value={a?.includes(i) ? 1 : 0} />
        </div>
      ))}
    </section>
  );
}
export function Moderator({
  s,
  send,
  reset,
}: {
  s: Session;
  send: (c: Command) => void;
  reset: () => void;
}) {
  const title =
    s.phase === 'READY'
      ? 'Проверка перед стартом'
      : s.phase === 'COMPLETED'
        ? 'Итоговая сводка'
        : s.open
          ? 'Агрегаты в реальном времени'
          : 'Вопрос закрыт';
  const rules = s.quiz.rules;
  return (
    <Panel title={title} badge="MODERATOR" name={s.quiz.title} timer={s.deadline}>
      {s.phase === 'READY' && (
        <>
          <div className="notice">✓ Викторина готова</div>
          <h2>Вопросов: {s.quiz.questions.length}</h2>
          <p>
            {rules.mode === 'manual'
              ? 'Ручное управление'
              : rules.seconds +
                ' сек. ' +
                (rules.mode === 'total' ? 'на всю викторину' : 'на каждый вопрос')}
          </p>
          <Actions>
            <button onClick={() => send({ type: 'start' })}>Запустить викторину</button>
            <button className="secondary" onClick={() => download(s.quiz)}>
              Экспорт JSON
            </button>
          </Actions>
        </>
      )}
      {s.phase === 'RUNNING' && (
        <>
          <p>
            Вопрос {s.index + 1} из {s.quiz.questions.length}
          </p>
          <Stats session={s} index={s.index} />
          <Actions>
            {s.open ? (
              <button onClick={() => send({ type: 'close' })}>Закрыть вопрос</button>
            ) : (
              s.index + 1 < s.quiz.questions.length && (
                <button onClick={() => send({ type: 'next' })}>Следующий вопрос</button>
              )
            )}
            <button className="danger" onClick={() => send({ type: 'finish' })}>
              Завершить викторину
            </button>
          </Actions>
        </>
      )}
      {s.phase === 'COMPLETED' && (
        <>
          <div className="result">
            Получено ответов: {s.answers.filter(Boolean).length} / {s.answers.length}
          </div>
          {s.quiz.questions.map((q, i) => (
            <details key={i}>
              <summary>
                {i + 1}. {q.text}
              </summary>
              <Stats session={s} index={i} />
            </details>
          ))}
          <Actions>
            <button className="secondary" onClick={reset}>
              К панели
            </button>
          </Actions>
        </>
      )}
    </Panel>
  );
}
