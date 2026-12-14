import { useEffect, useRef, useState } from 'react';
import { Actions, Panel } from './components';
import { Setup } from './Setup';
import { parseQuiz, type Quiz } from './quiz';
import {
  ApiFailure,
  countdownSeconds,
  type Snapshot,
  type SafeQuestion,
  type Stats,
  type HistoryItem
} from './api';
import { useQuizSession } from './useQuizSession';

import { authoring, portable, definitionError, type Definition } from './authoring';

type Template = { templateId: string; title: string; state: string; version: number };
type Editor = {
  target: 'create' | 'run' | 'template' | 'new-template';
  id?: string;
  version?: number;
  definition?: Definition
};
const labels: Record<string, string> = {
  CORRECT: 'Правильно',
  PARTIAL: 'Частично правильно',
  INCORRECT: 'Неправильно',
  UNANSWERED: 'Нет ответа',
  UNGRADED: 'Без автоматической проверки'
};
function download(value: unknown) {
  const url = URL.createObjectURL(
    new Blob([JSON.stringify(value, null, 2)], { type: 'application/json' })
  );
  const link = document.createElement('a');
  link.href = url;
  link.download = 'quiz.json';
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function Counts({ stats, question }: { stats: Stats; question?: SafeQuestion | null }) {
  return <section><div className="metrics"><div>Ответили<strong>{stats.answeredCount} / {stats.expectedCount}</strong></div>
    <div>Без ответа<strong>{stats.pendingCount}</strong></div><div>Верно<strong>{stats.correctCount ?? '—'}</strong></div>
    <div>Частично<strong>{stats.partialCount ?? '—'}</strong></div></div>
    {stats.optionCounts?.map(option => <div className="bar" key={option.optionId}><span>{question?.options.find(o => o.id === option.optionId)?.text ?? ''}</span>
      <strong>{option.count}</strong><progress max={Math.max(1, stats.expectedCount)} value={option.count} /></div>)}</section>;
}
function LiveAnswer({
  s,
  pending,
  offset,
  submit
}: {
  s: Snapshot;
  pending: boolean;
  offset: number;
  submit: (ids: string[]) => void
}) {
  const q = s.currentQuestion!;
  const [selection, select] = useState<string[]>(s.ownAnswer?.optionIds ?? []);
  const [feedbackClosed, closeFeedback] = useState(false);
  const deadline = s.quizDeadline ?? q.deadline;
  const expired = deadline !== null && countdownSeconds(deadline, Date.now(), offset) === 0;
  const locked = !s.allowedActions.includes('ANSWER') || pending || expired;
  if (feedbackClosed && q.state === 'CLOSED')
    return <section><p role="status">{s.quiz?.state === 'RUNNING' ? 'Ожидайте следующего вопроса.' : 'Просмотрите итоги викторины ниже.'}</p></section>;
  return <section><h2>{q.text}</h2><fieldset><legend>{q.choiceType === 'MULTIPLE' ? 'Несколько вариантов ответа' : 'Один вариант ответа'}</legend>
    {q.options.map(option => <label
      className={'choice ' + (s.feedback?.correctOptionIds.includes(option.id) ? 'right' : '')
      }
      key={option.id}
    >
      <input
        type={q.choiceType === 'MULTIPLE' ? 'checkbox' : 'radio'}
        name="answer"
        disabled={locked}
        checked={(locked ? s.ownAnswer?.optionIds ?? selection : selection).includes(
          option.id
        )}
        onChange={event =>
          select(
            q.choiceType === 'SINGLE'
              ? [option.id]
              : event.target.checked
                ? [...selection, option.id]
                : selection.filter(id => id !== option.id)
          )
        }
      />{option.text}</label>)}</fieldset>
    {s.ownAnswer && <p className="notice" role="status">✓ Ответ принят{s.feedback ? ' · ' + labels[s.feedback.status] : ''}</p>}
    {s.feedback && !s.ownAnswer && <p>{labels[s.feedback.status]}</p>}
    {s.allowedActions.includes('ANSWER') && <Actions><button
      disabled={
        locked ||
        !selection.length || selection.length === s.ownAnswer?.optionIds.length &&
        selection.every(id => s.ownAnswer?.optionIds.includes(id))}
      onClick={() => submit(selection)}
    >{s.ownAnswer ? 'Изменить ответ' : 'Подтвердить'}</button></Actions>}
    {q.state === 'CLOSED' && <p>Приём ответов завершён. Ожидайте следующего вопроса.</p>}
    {s.role !== 'moderator' && q.state === 'CLOSED' && s.feedback && <button type="button" disabled={pending} onClick={() => closeFeedback(true)}>Продолжить</button>}</section>;
}
export function LiveQuiz({
  activationId,
  hostOrigin
}: {
  activationId: string;
  hostOrigin: string
}) {
  const session = useQuizSession(activationId, hostOrigin);
  const s = session.snapshot;
  if (!s)
    return <Panel title="Подключение к звонку…"><p role="status">{session.error || 'Получение доверенного контекста'}</p><button onClick={() => void session.refresh()}>Повторить</button></Panel>;
  return <LiveQuizView key={s.role + ':' + s.quizId} session={session} />;
}
function LiveQuizView({ session }: { session: ReturnType<typeof useQuizSession> }) {
  const s = session.snapshot!;
  const [editor, setEditor] = useState<Editor | null>(null);
  const [library, setLibrary] = useState<Template[]>([]);
  const [cursor, setCursor] = useState<string | null>(null);
  const [panel, setPanel] = useState(false);
  const [older, setOlder] = useState<HistoryItem[]>([]);
  const [before, setBefore] = useState<number | null>(null);
  const [summary, setSummary] = useState<{
    questions: { questionId: string; ordinal: number; state: string; stats: Stats }[];
    percentage: number | null
} | null>(null);
  const [localError, setLocalError] = useState('');
  const [, redraw] = useState(0);
  const deadline = s.quizDeadline ?? s.currentQuestion?.deadline ?? null;
  useEffect(() => {
    if (!deadline) return;
    const tick = setInterval(() => redraw(n => n + 1), 250);
    return () => clearInterval(tick);
  }, [deadline]);
  const requests = useRef({ library: 0, editor: 0, history: false });
  function chooseEditor(value: Editor | null) {
    requests.current.editor++;
    setEditor(value);
  }
  function perform(work: () => Promise<unknown>) {
    void work().catch(failure => {
      if (!(failure instanceof ApiFailure && failure.code === 'STALE_RESPONSE'))
        setLocalError('Не удалось выполнить операцию. Обновите состояние и повторите.');
    });
  }
  async function loadLibrary(more = false) {
    const sequence = ++requests.current.library;
    const page = await session.get<{ items: Template[]; nextCursor: string | null }>('/library/templates?limit=50' +
      (more && cursor ? '&cursor=' + encodeURIComponent(cursor) : '')
    );
    if (sequence === requests.current.library) {
      setLibrary(old => more ? [...old, ...page.items] : page.items);
      setCursor(page.nextCursor);
    }
  }
  useEffect(() => {
    setOlder([]);
    setBefore(null);
    setSummary(null);
    setPanel(false);
    setEditor(null);
  }, [s?.quizId, s?.role]);
  useEffect(() => {
    if (s?.role === 'moderator') perform(() => loadLibrary());
    else {
      setLibrary([]);
      setEditor(null);
      setSummary(null);
    }
  }, [s?.role]);
  useEffect(() => {
    if (
      s?.role === 'moderator' &&
      s.quizId &&
      ['COMPLETED', 'CANCELLED'].includes(s.quiz?.state ?? '')
    ) {
      let active = true;
      session
        .get<NonNullable<typeof summary>>('/quizzes/' + s.quizId + '/results')
        .then(value => {
          if (active) setSummary(value);
        })
        .catch(() => { });
      return () => {
        active = false;
      };
    }
  }, [s?.quizId, s?.quiz?.state, s?.role]);
  const moderator = s.role === 'moderator';
  const blocked = session.pending || !!session.error;
  const terminal = s.quiz && ['COMPLETED', 'CANCELLED'].includes(s.quiz.state);
  const currentEditor = moderator
    ? editor ?? (!s.quiz || panel ? { target: 'create' } as Editor : null) : null;
  async function save(quiz: Quiz, state: 'DRAFT' | 'READY') {
    const target = currentEditor!;
    const definition = authoring(quiz);
    if (target.target === 'run')
      await session.mutate('/quizzes/' + target.id + '/definition',
        { expectedControlVersion: target.version, definition }, 'PUT');
    else if (target.target === 'template')
      await session.mutate('/library/templates/' + target.id,
        { expectedTemplateVersion: target.version, saveAs: state, definition }, 'PUT');
    else
      await session.mutate(target.target === 'new-template' ? '/library/templates' : '/quizzes', {
        format: 'authoring-v1',
        saveAs: state,
        definition
      });
    chooseEditor(null);
    setPanel(false);
    await loadLibrary();
  }
  async function editRun() {
    const sequence = ++requests.current.editor;
    const value = await session.get<{ definition: Definition; controlVersion: number }>('/quizzes/' + s!.quizId + '/definition'); if (sequence === requests.current.editor)
      setEditor({
        target: 'run',
        id: s!.quizId!,
        version: value.controlVersion,
        definition: value.definition
      });
  }
  async function command(type: string) {
    await session.mutate('/commands', {
      quizId: s!.quizId,
      type,
      expectedControlVersion: s!.controlVersion, ...(s!.currentQuestion ? { questionId: s!.currentQuestion.id } : {})
    });
  }
  async function history() {
    if (requests.current.history) return;
    requests.current.history = true;
    try {
      const ordinal = before ?? s!.historyPage.nextBeforeOrdinal;
      if (!ordinal) return;
      const page = await session.get<{
        items: HistoryItem[];
        page: { nextBeforeOrdinal: number | null }
}>('/quizzes/' + s!.quizId + '/feedback-history?beforeOrdinal=' + ordinal + '&limit=20');
      setOlder(old => [
        ...old, ...page.items.filter(item => !old.some(existing => existing.questionId === item.questionId))
      ]);
      setBefore(page.page.nextBeforeOrdinal);
    } finally {
      requests.current.history = false;
    }
  }
  return <>
    {(session.error || localError) && <p role="alert">{session.error || localError}<button
      onClick={() => {
        setLocalError('');
        void session.refresh();
      }}>Обновить</button></p>}
    {moderator &&
      (!s.quiz || panel || currentEditor || ['DRAFT', 'READY'].includes(s.quiz.state)) && <Panel title="Библиотека комнаты" badge="MODERATOR">
      <Actions><button disabled={blocked} onClick={() => chooseEditor({ target: 'new-template' })}>Создать шаблон</button><button onClick={() => perform(() => loadLibrary())}>Обновить библиотеку</button></Actions>
      {library.map(item => <section key={item.templateId}><h2>{item.title || 'Черновик'} · {item.state}</h2><Actions>
        <button
            disabled={blocked || item.state !== 'READY' || !!s.quiz && !terminal}
            onClick={() =>
              perform(async () => {
                await session.mutate('/quizzes', {
                  templateId: item.templateId,
                  expectedTemplateVersion: item.version,
                  saveAs: 'READY'
});
                setPanel(false);
              })
            }>Использовать</button>
        <button
            className="secondary"
            onClick={() =>
              perform(async () => {
                const sequence = ++requests.current.editor;
                const value = await session.get<{
                  definition: Definition;
                  version: number
}>('/library/templates/' + item.templateId);
                if (sequence === requests.current.editor)
                  setEditor({
                    target: 'template',
                    id: item.templateId,
                    version: value.version,
                    definition: value.definition
                  });
              })
            }>Редактировать</button>
        <button
            className="secondary"
            disabled={item.state !== 'READY'}
            onClick={() =>
              perform(async () =>
                download(
                  await session.get('/library/templates/' + item.templateId + '/export')
                )
              )
            }>Экспорт</button>
        <button
            className="secondary"
            disabled={blocked}
            onClick={() =>
              perform(async () => {
                await session.mutate('/library/templates/' + item.templateId + '/delete', {
                  expectedTemplateVersion: item.version
                });
                await loadLibrary();
              })
            }>Удалить</button>
      </Actions></section>)}{cursor && <button onClick={() => perform(() => loadLibrary(true))}>Ещё шаблоны</button>}</Panel>}
    {currentEditor && <><Setup
      key={currentEditor.target + ':' + (currentEditor.id ?? '')}
      initial={currentEditor.definition ? portable(currentEditor.definition) : undefined}
      pending={blocked}
      save={quiz => save(quiz, 'READY')}
      saveDraft={
        currentEditor.target === 'run' && s.quiz?.state === 'READY'
          ? undefined
          : quiz => save(quiz, 'DRAFT')
      }
      validateImport={async value => {
        const result = await session.validate(value);
        if (!result.valid) throw Error(definitionError(result.errors));
        if (result.warnings.length)
          setLocalError('Неизвестные поля файла пропущены при импорте.');
        return parseQuiz(result.normalizedDefinition);
      }} /><button
        className="secondary"
        onClick={() => {
          chooseEditor(null);
          setPanel(false);
        }}>К викторине</button></>}
    {!currentEditor && <Panel
      title={
        !s.quiz
          ? 'Ожидание викторины'
          : s.quiz.state === 'CANCELLED'
            ? 'Викторина отменена'
            : terminal
              ? 'Викторина завершена'
              : s.quiz.state === 'RUNNING'
                ? 'Викторина'
                : 'Подготовка викторины'}
      name={s.quiz?.title ?? 'Плагин викторины'}
      badge={moderator ? 'MODERATOR' : 'Участник'}
      timer={deadline ? Date.parse(deadline) - session.clockOffset : null}
    >
      {moderator && s.roster.stale && <p role="status">Состав участников уточняется. Счётчики основаны на ранее подтверждённых данных.</p>}
      {!s.currentQuestion && <p>Вопрос появится после запуска модератором.</p>}
      {s.currentQuestion && <><p>Вопрос {s.currentQuestion.ordinal} из {s.quiz?.totalQuestions}</p>
        <LiveAnswer
          key={s.quizId + ':' + s.currentQuestion.id + ':' + (s.ownAnswer?.revision ?? 0)}
          s={s}
          pending={blocked}
          offset={session.clockOffset}
          submit={optionIds =>
            perform(() =>
              session.mutate('/answers', {
                quizId: s.quizId,
                questionId: s.currentQuestion!.id,
                optionIds,
                expectedAnswerRevision: s.ownAnswer?.revision ?? 0
              })
            )
          } /></>}
      {moderator && s.moderatorStats && <Counts stats={s.moderatorStats} question={s.currentQuestion} />}
      {s.personalResult && <div className="result">{s.personalResult.hidden
        ? 'Результаты скрыты настройками викторины.'
        : 'Ваш результат: ' +
        s.personalResult.correctCount + ' / ' +
        s.personalResult.denominator +
        (s.personalResult.percentage === null
          ? ''
          : ' · ' + s.personalResult.percentage + '%')}</div>}
      {[
        ...s.feedbackHistory, ...older.filter(
          item => !s.feedbackHistory.some(current => current.questionId === item.questionId)
        )
      ].map(item => <details key={item.questionId}><summary>{item.ordinal}. {item.text}</summary>
        {item.closeReason === 'DEADLINE' && <p>Время ответа истекло.</p>}
        {item.feedback && <p>{labels[item.feedback.status]}</p>}{item.options.map(option => <p key={option.id}>{option.text}{item.ownAnswer?.optionIds.includes(option.id) ? ' · Ваш ответ' : ''}{item.feedback?.correctOptionIds.includes(option.id) ? ' ✓' : ''}</p>)}</details>)}
      {(before || !older.length && s.historyPage.hasMore) && <button className="secondary" onClick={() => perform(history)}>Предыдущие вопросы</button>}
      {moderator && summary && <section><h2>Итоговая статистика{summary.percentage === null ? '' : ' · ' + summary.percentage + '%'}</h2>{summary.questions.map(q => <details key={q.questionId}><summary>Вопрос {q.ordinal} · {q.state === 'NOT_OPENED' ? 'Не открывался' : 'Открывался'}</summary><Counts stats={q.stats} /></details>)}</section>}
      {moderator && <Actions>{s.allowedActions.includes('EDIT') && <button disabled={blocked} onClick={() => perform(editRun)}>Редактировать</button>}
        {s.allowedActions.includes('READY') && s.quiz?.state === 'DRAFT' && <button
          disabled={blocked}
          onClick={() =>
            perform(() =>
              session.mutate('/quizzes/' + s.quizId + '/ready', {
                expectedControlVersion: s.controlVersion
              })
            )
          }>Подготовить</button>}
        {(['START', 'CLOSE_QUESTION', 'NEXT_QUESTION', 'FINISH'] as const)
          .filter(type => s.allowedActions.includes(type))
          .map(type => <button
            key={type}
            disabled={blocked}
            onClick={() => perform(() => command(type))}
          >
          {
              {
                START: 'Запустить викторину',
                CLOSE_QUESTION: 'Закрыть вопрос',
                NEXT_QUESTION: 'Следующий вопрос',
                FINISH: 'Завершить викторину'
}[type]
            }</button>)}
        {s.quiz && s.quiz.state !== 'DRAFT' && <button
          className="secondary"
          onClick={() =>
            perform(async () =>
              download(await session.get('/quizzes/' + s.quizId + '/export'))
            )
          }>Экспорт JSON</button>}
        {terminal && <button className="secondary" onClick={() => setPanel(true)}>К панели</button>}</Actions>}
    </Panel>}
  </>;
}
