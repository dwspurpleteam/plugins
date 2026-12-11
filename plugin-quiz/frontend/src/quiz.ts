export interface Question {
  text: string;
  authoringIds?: {questionId?: string; optionIds: (string | undefined)[]};
  multiple: boolean;
  options: string[];
  correct: number[];
}
export interface Rules {
  mode: 'manual' | 'total' | 'question';
  seconds: number;
  allowChange: boolean;
  reveal: 'question' | 'final' | 'never';
}
export interface Quiz {
  title: string;
  questions: Question[];
  rules: Rules;
}
export const defaults: Rules = { mode: 'manual', seconds: 60, allowChange: true, reveal: 'final' };
const object = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v);
const nonempty = (v: unknown): v is string => typeof v === 'string' && !!v.trim();

export function parseQuiz(value: unknown): Quiz {
  if (!object(value) || !nonempty(value.title)) throw Error('Укажите название викторины.');
  if (!Array.isArray(value.questions) || !value.questions.length)
    throw Error('Добавьте хотя бы один вопрос.');
  const questions = value.questions.map((q: unknown, i: number): Question => {
    const fail = (msg: string): never => {
      throw Error('Вопрос ' + (i + 1) + '. ' + msg);
    };
    if (!object(q) || !nonempty(q.text)) return fail('Введите текст вопроса.');
    if (typeof q.multiple !== 'boolean') return fail('Выберите тип ответа.');
    if (!Array.isArray(q.options) || q.options.length < 2 || !q.options.every(nonempty))
      return fail('Заполните хотя бы два варианта и удалите пустые строки.');
    const count = q.options.length;
    const correct = q.correct ?? [];
    if (
      !Array.isArray(correct) ||
      correct.some((n) => !Number.isInteger(n) || n < 0 || n >= count) ||
      new Set(correct).size !== correct.length ||
      (!q.multiple && correct.length > 1)
    )
      return fail('Проверьте номера правильных вариантов.');
    return {
      text: q.text.trim(),
      options: q.options.map((s) => s.trim()),
      multiple: q.multiple,
      correct,
    };
  });
  if (value.rules !== undefined && !object(value.rules)) throw Error('Проверьте формат правил.');
  const r = { ...defaults, ...(value.rules as Partial<Rules>) };
  if (
    !['manual', 'total', 'question'].includes(r.mode) ||
    !['question', 'final', 'never'].includes(r.reveal) ||
    typeof r.allowChange !== 'boolean' ||
    !Number.isSafeInteger(r.seconds) ||
    r.seconds < 1 ||
    r.seconds > 86400
  )
    throw Error('Проверьте правила и время (1–86400 секунд).');
  return { title: value.title.trim(), questions, rules: r };
}

export interface Session {
  quiz: Quiz;
  phase: 'READY' | 'RUNNING' | 'COMPLETED';
  index: number;
  open: boolean;
  deadline: number | null;
  answers: (number[] | null)[];
}
export function ready(quiz: Quiz): Session {
  return {
    quiz,
    phase: 'READY',
    index: 0,
    open: false,
    deadline: null,
    answers: quiz.questions.map(() => null),
  };
}
export type Command =
  | { type: 'start' | 'close' | 'next' | 'finish' | 'tick' }
  | { type: 'answer'; index: number; selection: number[] };
function finish(s: Session): Session {
  return { ...s, phase: 'COMPLETED', open: false, deadline: null };
}
export function transition(s: Session, cmd: Command, now = Date.now()): Session {
  const { mode, seconds, allowChange } = s.quiz.rules;
  const last = s.quiz.questions.length - 1;
  if (cmd.type === 'start' && s.phase === 'READY')
    return {
      ...s,
      phase: 'RUNNING',
      open: true,
      deadline: mode === 'manual' ? null : now + seconds * 1000,
    };
  if (s.phase !== 'RUNNING') return s;
  if (s.deadline !== null && now >= s.deadline) {
    if (mode === 'total') return finish(s);
    const steps = 1 + Math.floor((now - s.deadline) / (seconds * 1000));
    if (s.index + steps > last) return finish(s);
    s = { ...s, index: s.index + steps, open: true, deadline: s.deadline + steps * seconds * 1000 };
    if (cmd.type !== 'finish') return s;
  }
  if (cmd.type === 'finish') return finish(s);
  if (cmd.type === 'close' && s.open)
    return { ...s, open: false, deadline: mode === 'total' ? s.deadline : null };
  if (cmd.type === 'next' && !s.open)
    return s.index === last
      ? finish(s)
      : {
          ...s,
          index: s.index + 1,
          open: true,
          deadline: mode === 'question' ? now + seconds * 1000 : s.deadline,
        };
  if (
    cmd.type !== 'answer' ||
    !s.open ||
    cmd.index !== s.index ||
    (s.answers[s.index] && !allowChange)
  )
    return s;
  const q = s.quiz.questions[s.index];
  const selection = [...new Set(cmd.selection)].sort((a, b) => a - b);
  if (
    !selection.length ||
    (!q.multiple && selection.length !== 1) ||
    selection.some((n) => !Number.isInteger(n) || n < 0 || n >= q.options.length)
  )
    return s;
  const answers = [...s.answers];
  answers[s.index] = selection;
  return { ...s, answers };
}

export function grade(selected: number[] | null, correct: number[]) {
  if (!correct.length) return 'Без проверки';
  if (!selected) return 'Без ответа';
  if (correct.length === selected.length && selected.every((n) => correct.includes(n)))
    return 'Правильно';
  return selected.some((n) => correct.includes(n)) ? 'Частично' : 'Неверно';
}
