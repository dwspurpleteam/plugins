import { useEffect, useRef, useState } from 'react';
import { Actions, Panel, RulesForm } from './components';
import { defaults, parseQuiz, type Question, type Quiz } from './quiz';

import { definitionError, validateEditor } from './authoring';
import { ApiFailure } from './api';

const blank = (): Question => ({ text: '', multiple: false, options: ['', ''], correct: [] });
export function Setup({
  save,
  initial,
  saveDraft,
  validateImport,
  pending = false
}: {
  save: (q: Quiz) => void | Promise<void>;
  initial?: Quiz;
  saveDraft?: (q: Quiz) => void | Promise<void>;
  validateImport?: (value: unknown) => Promise<Quiz>;
  pending?: boolean
}) {
  const [step, setStep] = useState<'home' | 'import' | 'basics' | 'questions' | 'rules'>(
    initial ? 'basics' : 'home');
  const [quiz, setQuiz] = useState<Quiz>(initial ?? { title: '', questions: [], rules: defaults });
  const [question, edit] = useState(blank);
  const [editing, setEditing] = useState<number | null>(null);
  const [error, setError] = useState('');
  const [file, setFile] = useState('');
  const loads = useRef(0);
  useEffect(
    () => () => {
      loads.current++;
    },
    []
  );
  function go(s: typeof step) {
    loads.current++;
    setError('');
    setStep(s);
  }
  async function load(read: () => Promise<string>, name: string) {
    const sequence = ++loads.current;
    try {
      const text = await read();
      if (new TextEncoder().encode(text).length > 1048576)
        throw Error('Размер файла превышает 1 МиБ.');
      const value: unknown = JSON.parse(text);
      const q = validateImport ? await validateImport(value) : parseQuiz(value);
      if (sequence !== loads.current) return;
      setQuiz(q);
      setFile(name);
      go('rules');
    } catch (e) {
      if (sequence !== loads.current) return;
      setError(
        e instanceof SyntaxError ? 'Файл содержит некорректный JSON.' : (e as Error).message,
      );
    }
  }
  function add(more: boolean) {
    try {
      const questions = [...quiz.questions];
      if (editing === null) questions.push(question);
      else questions[editing] = question;
      const q = validateEditor({ ...quiz, questions });
      setQuiz(q);
      setEditing(null);
      edit(blank());
      go(more ? 'questions' : 'rules');
    } catch (e) {
      setError(
        e instanceof ApiFailure && e.code === 'INVALID_DEFINITION'
          ? definitionError(e.fieldErrors)
          : (e as Error).message
      );
    }
  }
  const titles = {
    home: 'Панель модератора',
    import: 'Импорт из JSON',
    basics: 'Основы викторины',
    questions: 'Новый вопрос',
    rules: 'Правила викторины',
  };
  return (
    <Panel title={titles[step]} badge="MODERATOR" name={quiz.title || 'Создание викторины'}>
      {step === 'home' && (
        <>
          <h2>Викторина ещё не создана</h2>
          <p>Создайте викторину вручную или загрузите готовый JSON-файл.</p>
          <Actions>
            <button onClick={() => go('basics')}>Создать вручную</button>
            <button className="secondary" onClick={() => go('import')}>
              Импорт из JSON
            </button>
          </Actions>
        </>
      )}
      {step === 'import' && (
        <>
          <label
            className="drop"
            onDragOver={(e) => e.preventDefault()}
            onDrop={(e) => {
              e.preventDefault();
              const f = e.dataTransfer.files[0];
              if (f) void load(() => f.text(), f.name);
            }}
          >
            Перетащите JSON-файл или выберите его
            <input
              type="file"
              accept=".json,application/json"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f) void load(() => f.text(), f.name);
                e.target.value = '';
              }}
            />
          </label>
          <Actions>
            <button className="secondary" onClick={() => go('home')}>
              Назад
            </button>
            <button
              onClick={() =>
                load(async () => {
                  const r = await fetch('./web-platforms.json');
                  if (!r.ok) throw Error('Пример недоступен.');
                  return r.text();
                }, 'web-platforms.json')
              }
            >
              Загрузить пример
            </button>
          </Actions>
        </>
      )}
      {step === 'basics' && (
        <>
          <label>
            Название викторины
            <input value={quiz.title} onChange={(e) => setQuiz({ ...quiz, title: e.target.value })} />
          </label>
          {quiz.questions.map((q, index) => <div className="row" key={index}>
            <span>{index + 1}. {q.text}</span>
            <button
              className="secondary"
              onClick={() => {
                edit(q);
                setEditing(index);
                go('questions');
              }}>Редактировать</button>
            <button
              className="secondary"
              onClick={() =>
                setQuiz({ ...quiz, questions: quiz.questions.filter((_, n) => n !== index) })
              }>Удалить</button>
          </div>)}
          <Actions>
            <button className="secondary" onClick={() => go('home')}>
              Назад
            </button>
            <button disabled={!quiz.title.trim()} onClick={() => go('questions')}>
              Добавить вопрос
            </button>
            {quiz.questions.length > 0 && <button onClick={() => go('rules')}>К правилам</button>}
          </Actions>
        </>
      )}
      {step === 'questions' && (
        <div className="fields">
          <label>
            Вопрос {quiz.questions.length + 1}
            <textarea
              value={question.text}
              onChange={(e) => edit({ ...question, text: e.target.value })}
            />
          </label>
          <label>
            Тип ответа
            <select
              value={question.multiple ? 'many' : 'one'}
              onChange={(e) =>
                edit({ ...question, multiple: e.target.value === 'many', correct: [] })
              }
            >
              <option value="one">Один вариант</option>
              <option value="many">Несколько вариантов</option>
            </select>
          </label>
          <p>Отметьте правильные варианты для автоматической проверки.</p>
          {question.options.map((v, i) => (
            <div className="row" key={i}>
              <input
                aria-label={'Верный вариант ' + (i + 1)}
                type={question.multiple ? 'checkbox' : 'radio'}
                name="correct"
                checked={question.correct.includes(i)}
                onChange={(e) =>
                  edit({
                    ...question,
                    correct: question.multiple
                      ? e.target.checked
                        ? [...question.correct, i]
                        : question.correct.filter((x) => x !== i)
                      : [i],
                  })
                }
              />
              <input
                aria-label={'Вариант ' + (i + 1)}
                value={v}
                onChange={(e) =>
                  edit({
                    ...question,
                    options: question.options.map((s, n) => (n === i ? e.target.value : s)),
                  })
                }
              />
              {question.options.length > 2 && (
                <button
                  className="secondary"
                  aria-label={'Удалить вариант ' + (i + 1)}
                  onClick={() =>
                    edit({
                      ...question,
                      options: question.options.filter((_, n) => n !== i),
                      authoringIds: question.authoringIds
                        ? {
                          ...question.authoringIds,
                          optionIds: question.authoringIds.optionIds.filter((_, n) => n !== i)
                        }
                        : undefined,
                      correct: question.correct.filter((n) => n !== i).map((n) => (n > i ? n - 1 : n)),
                    })
                  }
                >
                  ×
                </button>
              )}
            </div>
          ))}
          <button
            className="secondary"
            onClick={() => edit({ ...question, options: [...question.options, ''] })}
          >
            + Вариант ответа
          </button>
          <Actions>
            <button className="secondary" onClick={() => add(true)}>
              Добавить ещё вопрос
            </button>
            <button onClick={() => add(false)}>К правилам</button>
          </Actions>
        </div>
      )}
      {step === 'rules' && (
        <>
          {file && <div className="notice">✓ {file} · Проверка пройдена</div>}
          <p>Вопросов: {quiz.questions.length}</p>
          <RulesForm rules={quiz.rules} change={(rules) => setQuiz({ ...quiz, rules })} />
          <Actions>
            <button
              disabled={pending}
              onClick={async () => {
                try {
                  await save(validateEditor(quiz));
                } catch (e) {
                  setError(
                    e instanceof ApiFailure && e.code === 'INVALID_DEFINITION'
                      ? definitionError(e.fieldErrors)
                      : (e as Error).message
                  );
                }
              }}
            >
              Сохранить викторину
            </button>
            <button className="secondary" onClick={() => go('basics')}>Редактировать вопросы</button>
          </Actions>
        </>
      )}
      {saveDraft && <button
        className="secondary"
        disabled={pending}
        onClick={async () => {
          try {
            const questions = [...quiz.questions];
            if (step === 'questions') {
              if (editing === null) questions.push(question);
              else questions[editing] = question;
            }
            await saveDraft({ ...quiz, questions });
          } catch {
            setError('Черновик не сохранён. Повторите после восстановления связи.');
          }
        }}>Сохранить черновик</button>}
      {error && <p role="alert">{error}</p>}
    </Panel>
  );
}
