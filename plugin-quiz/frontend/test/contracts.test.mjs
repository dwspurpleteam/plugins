import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import Ajv2020 from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';
import SwaggerParser from '@apidevtools/swagger-parser';

const read = name => JSON.parse(readFileSync(new URL(`../../contracts/v1/${name}`, import.meta.url), 'utf8'));
const ajv = new Ajv2020({ allErrors: true, strict: false });
addFormats(ajv);
const samples = read('examples.json');
for (const [name, file] of Object.entries({ definition: 'definition', principal: 'host', deactivate: 'control', event: 'events' })) {
  test(`v1 ${name}: valid accepted, invalid rejected`, () => {
    const validate = ajv.compile(read(`${file}.schema.json`));
    assert.equal(validate(samples.valid[name]), true, JSON.stringify(validate.errors));
    assert.equal(validate(samples.invalid[name]), false);
  });
}
test('participant events cannot expose a global counter, another answer, or cohort changes', () => {
  const validate = ajv.getSchema('https://contracts.invalid/quiz/v1/events.schema.json#/$defs/participant');
  for (const extra of [{ stateVersion: 1 }, { optionIds: [] }, { subjectId: 'other' }, { reason: 'COHORT_CHANGED' }]) {
    assert.equal(validate({ ...samples.valid.event, ...extra }), false);
  }
});
test('existing Manager deactivate does not require requestId/version/registry, rejects activate fields', () => {
  const validate = ajv.getSchema('https://contracts.invalid/quiz/v1/control.schema.json');
  assert.equal(validate(samples.valid.deactivate), true);
  assert.equal(validate({ ...samples.valid.deactivate, pluginVersion: '1.0.0' }), false);
});

test('existing Manager activate allows absent or null initialContext seed',()=>{
  const validate=ajv.getSchema('https://contracts.invalid/quiz/v1/control.schema.json');
  const activate={schemaVersion:'1.0',activationId:'00000000-0000-4000-8000-000000000001',callId:'RM_test',pluginId:'quiz',activationSecret:'test-only',pluginVersion:'0.1.0',registryId:'local'};
  for(const seed of [{},{initialContext:null},{initialContext:{}}])assert.equal(validate({...activate,...seed}),true,JSON.stringify(validate.errors));
  assert.equal(validate({...activate,initialContext:[]}),false);
});
test('browser OpenAPI validates and every operation has bearer security and a typed response', async () => {
  const api = read('browser.openapi.json');
  await SwaggerParser.validate(structuredClone(api));
  await SwaggerParser.validate(read('host.openapi.json'));
  assert.deepEqual(api.security, [{ MeetGrant: [] }]);
  for (const path of Object.values(api.paths)) {
    for (const operation of Object.values(path)) {
      assert.ok(operation.responses.default.content['application/problem+json']);
      assert.ok(['P', 'M'].includes(operation['x-permission']));
    }
  }
});
test('lifecycle confirmation permits an ended unknown-room tombstone but no missing call binding', () => {
  const validate = ajv.getSchema('https://contracts.invalid/quiz/v1/host.schema.json#/$defs/lifecycle');
  const ended = { schemaVersion:2,pluginId:'quiz',activationId:'00000000-0000-4000-8000-000000000001',roomId: null, runtimeCallId: 'RM_stopped', state: 'ENDED', observedAt: '2026-12-11T00:00:00Z', endedAt: null };
  assert.equal(validate(ended), true);
  const { runtimeCallId, ...withoutBinding } = ended;
  assert.equal(validate(withoutBinding), false);
});
test('library access and participant snapshot remain separate from moderator projection', () => {
  const api = read('browser.openapi.json');
  for (const [path, methods] of Object.entries(api.paths)) {
    if (path.includes('/library/')) for (const op of Object.values(methods)) assert.equal(op['x-permission'], 'M');
  }
  const participant = api.components.schemas.ParticipantSnapshot;
  assert.equal(participant.additionalProperties, false);
  for (const forbidden of ['stateVersion', 'moderatorStats', 'roster', 'platformStatus']) {
    assert.equal(Object.hasOwn(participant.properties, forbidden), false);
  }
});

test('Quiz manifest1.1 uses exact SDK versions events and a dedicated HTTPS control authority',()=>{
  const schema=read('registry-manifest.schema.json');const registry=new Ajv2020({strict:false});
  registry.addFormat('https-uri',{validate:value=>{try{return new URL(value).protocol==='https:';}catch{return false;}}});
  registry.addFormat('public-https-uri',{validate:value=>{try{const url=new URL(value);return url.protocol==='https:' && url.hostname.endsWith('.vareonix.cc') && !url.username && !url.password && !url.hash;}catch{return false;}}});
  const manifest=JSON.parse(readFileSync(new URL('../../manifests/plugin-quiz-0.1.0-manifest-1.1.json',import.meta.url),'utf8'));
  const validate=registry.compile(schema);assert.equal(validate(manifest),true,JSON.stringify(validate.errors));
  assert.equal(manifest['plugin-id'],'quiz');assert.equal(manifest.frontend['sdk-version'],'0.1.0-build.27.1');assert.equal(manifest.backend['sdk-version'],'1.1.0');
  assert.equal(new URL(manifest.backend['control-url']).hostname,'quiz-control.vareonix.cc');assert.equal(new URL(manifest.backend['control-url']).pathname,'/control');
  assert.deepEqual(manifest.backend.media,{input:[],output:[]});assert.equal(Object.hasOwn(manifest.backend,'actions'),false);
  assert.deepEqual(manifest.backend.events['available-event-types'],['participant.joined','participant.left','participant.connection_aborted','participant.reconnecting','participant.reconnected','participant.kicked','call.ended']);
});
