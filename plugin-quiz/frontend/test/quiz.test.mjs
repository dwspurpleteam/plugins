import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { parseQuiz, ready, transition } from '../src/quiz.ts';
const sample = JSON.parse(readFileSync(new URL('../public/web-platforms.json', import.meta.url)));
function start(mode, allowChange = true) {
  const q = parseQuiz({ ...sample, rules: { ...sample.rules, mode, seconds: 1, allowChange } });
  return transition(ready(q), { type: 'start' }, 0);
}
const answer = { type: 'answer', index: 0, selection: [0] };
test('expiry wins over a late answer, even after a suspended tab wakes', () => {
  let s = transition(start('question'), answer, 1000);
  assert.equal(s.index, 1);
  assert.deepEqual(s.answers, [null, null]);
  assert.equal(transition(s, { type: 'tick' }, 2000).phase, 'COMPLETED');
  assert.equal(transition(start('question'), answer, 8000).phase, 'COMPLETED');
  s = transition(start('total'), { type: 'close' }, 200);
  assert.equal(transition(s, answer, 1000).phase, 'COMPLETED');
});
test('retries and changes occupy a single slot; close freezes it', () => {
  for (const allow of [false, true]) {
    let s = transition(start('manual', allow), answer, 10);
    s = transition(s, answer, 20);
    s = transition(s, { ...answer, selection: [1] }, 30);
    assert.deepEqual(s.answers, [allow ? [1] : [0], null]);
    const closed = transition(s, { type: 'close' }, 40);
    assert.equal(transition(closed, answer, 50), closed);
  }
});
test('imports reject invalid keys and empty questions', () => {
  assert.throws(() => parseQuiz({ ...sample, questions: [] }));
  assert.throws(() =>
    parseQuiz({ ...sample, questions: [{ ...sample.questions[0], correct: [-1] }] }),
  );
});
