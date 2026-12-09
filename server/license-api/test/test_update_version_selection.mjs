import test from 'node:test';
import assert from 'node:assert/strict';
import { parseRequestedUpdateVersion, parseRequestedUpdateTrack } from '../src/license-api-runtime.mjs';

test('dev update manifest accepts an exact positive versionCode selection', () => {
  assert.equal(parseRequestedUpdateVersion('/v1/updates/dev?versionCode=3985'), 3985);
  assert.equal(parseRequestedUpdateVersion('/v1/updates/dev'), null);
});

test('dev update manifest rejects malformed versionCode selections', () => {
  for (const value of ['0', '-1', '1.5', 'abc', '99999999999', '']) {
    assert.throws(() => parseRequestedUpdateVersion('/v1/updates/dev?versionCode=' + encodeURIComponent(value)));
  }
});

test('update manifest selects one of the three independent product tracks', () => {
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev'), 'FREE');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=FREE'), 'FREE');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=LICENSE'), 'LICENSE');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=PREMIUM'), 'PREMIUM');
});

test('update manifest rejects unknown or differently-cased product tracks', () => {
  for (const track of ['free', 'beta', 'stable', 'PRO', '', 'LICENSE%20PREMIUM']) {
    assert.throws(() => parseRequestedUpdateTrack('/v1/updates/dev?track=' + encodeURIComponent(track)));
  }
});
