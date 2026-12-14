import { defaults, parseQuiz, type Quiz } from './quiz.ts';

export type Definition = {
  title?: string;
  questions: {
    id?: string;
    text?: string;
    choiceType?: string;
    options: { id?: string; text?: string; correct?: boolean }[]
}[];
  rules?: {
    timerMode?: string;
    seconds?: number | null;
    allowChange?: boolean;
    revealPolicy?: string
}
};
export function portable(definition: Definition): Quiz {
  return {
    title: definition.title ?? '',
    questions: definition.questions.map(q => ({
      text: q.text ?? '',
      multiple: q.choiceType === 'MULTIPLE',
      options: q.options.map(o => o.text ?? ''),
      correct: q.options.flatMap((o, i) => o.correct ? [i] : []),
      authoringIds: { questionId: q.id, optionIds: q.options.map(o => o.id) }
    })),
    rules: {
      mode:
        definition.rules?.timerMode === 'GLOBAL'
          ? 'total'
          : definition.rules?.timerMode === 'QUESTION'
            ? 'question'
            : 'manual',
      seconds: definition.rules?.seconds ?? 60,
      allowChange: definition.rules?.allowChange ?? defaults.allowChange,
      reveal:
        definition.rules?.revealPolicy === 'NEVER'
          ? 'never'
          : definition.rules?.revealPolicy === 'AFTER_QUESTION'
            ? 'question'
            : 'final'
}
  };
}
export function authoring(quiz: Quiz): Definition {
  return {
    title: quiz.title,
    questions: quiz.questions.map(q => ({
      ...(q.authoringIds?.questionId ? { id: q.authoringIds.questionId } : {}),
      text: q.text,
      choiceType: q.multiple ? 'MULTIPLE' : 'SINGLE',
      options: q.options.map((text, n) => ({
        ...(q.authoringIds?.optionIds[n] ? { id: q.authoringIds.optionIds[n] } : {}),
        text,
        correct: q.correct.includes(n)
      }))
    })),
    rules: {
      timerMode:
        quiz.rules.mode === 'total'
          ? 'GLOBAL'
          : quiz.rules.mode === 'question'
            ? 'QUESTION'
            : 'MANUAL',
      seconds: quiz.rules.mode === 'manual' ? null : quiz.rules.seconds,
      allowChange: quiz.rules.allowChange,
      revealPolicy:
        quiz.rules.reveal === 'never'
          ? 'NEVER'
          : quiz.rules.reveal === 'question'
            ? 'AFTER_QUESTION'
            : 'AFTER_QUIZ'
}
  };
}
// Preserve only IDs already attached to local editor objects. Portable imports never supply IDs.
export function validateEditor(quiz: Quiz): Quiz {
  const normalized = parseQuiz(quiz);
  return {
    ...normalized,
    questions: normalized.questions.map((q, i) => ({
      ...q,
      authoringIds: quiz.questions[i].authoringIds
    }))
  };
}

export function definitionError(fields: unknown): string {
  const names: Record<string, string> = {
    title: 'название',
    questions: 'вопросы',
    text: 'текст вопроса',
    options: 'варианты ответа',
    correct: 'номера правильных вариантов',
    multiple: 'тип ответа',
    choiceType: 'тип ответа',
    rules: 'правила',
    mode: 'режим таймера',
    timerMode: 'режим таймера',
    seconds: 'время',
    reveal: 'показ ответов',
    revealPolicy: 'показ ответов',
    allowChange: 'изменение ответа',
    file: 'размер файла'
};
  const labels = Array.isArray(fields)
    ? [
      ...new Set(
        fields
          .slice(0, 20)
          .flatMap(field =>
            field && typeof field.path === 'string' && Object.hasOwn(names, field.path)
              ? [names[field.path]]
              : []
          )
      )
    ]
    : [];
  return 'Проверьте определение викторины' + (labels.length ? ': ' + labels.join(', ') : '') + '.';
}
