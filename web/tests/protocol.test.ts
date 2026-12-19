import { readFileSync } from 'node:fs';
import { expect, test } from 'vitest';
import { decodeSignal } from '../src/protocol';

test.each(['join', 'offer', 'answer', 'ice-candidate'])('decodes shared %s fixture', (kind) => {
  const raw = readFileSync(new URL(`../../protocol/fixtures/${kind}.json`, import.meta.url), 'utf8');
  expect(decodeSignal(raw)?.kind).toBe(kind);
});

test.each([
  '{', '{"version":"1","kind":"join"}', '{"version":2,"kind":"join"}',
  '{"version":1,"kind":"join","code":123456}',
  '{"version":1,"kind":"join"} false',
  '{"version":1,"kind":"ice-candidate","candidate":"x","sdpMid":"0","sdpMLineIndex":-1}',
])('rejects invalid input %s', (raw) => {
  expect(decodeSignal(raw)).toBeNull();
});
