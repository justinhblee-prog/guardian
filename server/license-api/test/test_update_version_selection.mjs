import test from 'node:test';
import assert from 'node:assert/strict';
import { parseRequestedUpdateVersion, parseRequestedUpdateTrack } from '../src/license-api-runtime.mjs';

test('update manifest accepts an exact positive versionCode selection', () => {
  assert.equal(parseRequestedUpdateVersion('/v1/updates/dev?versionCode=3985'), 3985);
  assert.equal(parseRequestedUpdateVersion('/v1/updates/dev'), null);
});

test('update manifest rejects malformed versionCode selections', () => {
  for (const value of ['0', '-1', '1.5', 'abc', '99999999999', '']) {
    assert.throws(() => parseRequestedUpdateVersion('/v1/updates/dev?versionCode=' + encodeURIComponent(value)));
  }
});

test('product entitlement has exactly FREE and PAID canonical values', () => {
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev'), 'FREE');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=FREE'), 'FREE');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=PAID'), 'PAID');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=free'), 'FREE');
});

test('legacy LICENSE and PREMIUM names normalize to PAID', () => {
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=LICENSE'), 'PAID');
  assert.equal(parseRequestedUpdateTrack('/v1/updates/dev?track=PREMIUM'), 'PAID');
});

test('update manifest rejects unknown product values', () => {
  for (const track of ['beta', 'stable', 'PRO', '', 'LICENSE%20PREMIUM']) {
    assert.throws(() => parseRequestedUpdateTrack('/v1/updates/dev?track=' + encodeURIComponent(track)));
  }
});
