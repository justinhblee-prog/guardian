import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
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

test('production migration canonicalizes legacy paid tracks and rejects ambiguous versions', async () => {
  const migration = await readFile(new URL('../migrations/013_public_beta_updates.sql', import.meta.url), 'utf8');
  assert.match(migration, /^BEGIN;/);
  assert.match(migration, /COMMIT;\\s*$/);
  assert.match(migration, /DROP CONSTRAINT IF EXISTS guardian_update_manifests_track_check/);
  assert.match(migration, /track IN \('LICENSE',\s*'PREMIUM'\)/);
  assert.match(migration, /SET track = 'PAID'/);
  assert.match(migration, /HAVING count\(\*\) > 1/);
  assert.match(migration, /CHECK \(track IN \('FREE', 'PAID'\)\)/);
  assert.match(migration, /ADD COLUMN IF NOT EXISTS public_to_users BOOLEAN NOT NULL DEFAULT FALSE/);
});

test('production deployment applies nullable lifetime-license migration before API deployment', async () => {
  const workflow = await readFile(new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8');
  const productionBlock = workflow.slice(workflow.indexOf('Verify Neon database URL targets the selected project'));
  const lifetime = productionBlock.indexOf('migrations/010_lifetime_licenses.sql');
  const issuance = productionBlock.indexOf('migrations/011_issued_license_key_delivery.sql');
  const deploy = productionBlock.indexOf('Deploy to Neon and verify live readiness');
  assert.ok(lifetime >= 0 && issuance > lifetime && deploy > issuance);
});
