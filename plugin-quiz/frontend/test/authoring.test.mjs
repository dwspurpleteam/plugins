import test from 'node:test';
import assert from 'node:assert/strict';
import {authoring,portable,validateEditor,definitionError} from '../src/authoring.ts';
import {parseQuiz} from '../src/quiz.ts';

const definition={title:'IDs',questions:[
  {id:'q1',text:'First',choiceType:'SINGLE',options:[{id:'o1',text:'A'},{id:'o2',text:'B'}]},
  {id:'q2',text:'Second',choiceType:'MULTIPLE',options:[{id:'o3',text:'C'},{id:'o4',text:'D',correct:true},{id:'o5',text:'E'}]},
]};
test('editor deletion and reordering preserve owned question and option IDs across validation',()=>{
  const quiz=portable(definition);
  const second=quiz.questions[1];
  second.options.splice(0,1);second.authoringIds.optionIds.splice(0,1);second.correct=[0];
  quiz.questions=[second];
  const saved=authoring(validateEditor(quiz));
  assert.equal(saved.questions[0].id,'q2');
  assert.deepEqual(saved.questions[0].options.map(o=>o.id),['o4','o5']);
  assert.equal(saved.questions[0].options[0].correct,true);
  quiz.questions=[second,portable(definition).questions[0]];
  assert.deepEqual(authoring(validateEditor(quiz)).questions.map(q=>q.id),['q2','q1']);
  quiz.questions[0].options.push('New');
  assert.equal(authoring(validateEditor(quiz)).questions[0].options[2].id,undefined);
});
test('portable file input cannot import server IDs or internal editor metadata',()=>{
  const quiz=parseQuiz({...portable(definition),id:'foreign',questions:[{...portable(definition).questions[0],id:'foreign',authoringIds:{questionId:'foreign',optionIds:['x','y']}}]});
  const saved=authoring(quiz);
  assert.equal(saved.questions[0].id,undefined);
  assert.ok(saved.questions[0].options.every(o=>o.id===undefined));
});
test('server validation uses known field labels without reflecting arbitrary messages or paths',()=>{
  assert.equal(definitionError([{path:'seconds',message:'secret'},{path:'options'},{path:'seconds'},{path:'secret-path'}]),'Проверьте определение викторины: время, варианты ответа.');
  assert.equal(definitionError([{path:'__proto__'}]),'Проверьте определение викторины.');
});
