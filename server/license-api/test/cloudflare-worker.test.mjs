import test from 'node:test';
import assert from 'node:assert/strict';
import { handleRequest } from '../../cloudflare/src/worker.mjs';

const allSecrets = {
  GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64: 'configured',
  GUARDIAN_LICENSE_LOOKUP_SECRET: 'configured',
  GUARDIAN_LICENSE_DELIVERY_SECRET: 'configured',
  GUARDIAN_ADMIN_EMAIL: 'admin@example.invalid',
  GUARDIAN_ADMIN_AUTH_SECRET: 'configured',
  GUARDIAN_EMAIL_API_URL: 'https://mail.example.invalid/send',
  GUARDIAN_EMAIL_API_TOKEN: 'configured',
  GUARDIAN_EMAIL_FROM: 'Guardian <no-reply@example.invalid>'
};

const request = (path) => new Request(`https://guardian-staging.example${path}`);

test('Cloudflare Worker health is independent from secret/database readiness', async () => {
  const response = await handleRequest(request('/health'), {});
  assert.equal(response.status, 200);
  assert.equal((await response.json()).ok, true);
});

test('Cloudflare Worker readiness fails closed without D1 and required secrets', async () => {
  const response = await handleRequest(request('/ready'), {});
  assert.equal(response.status, 503);
  const body = await response.json();
  assert.equal(body.ok, false);
  assert.equal(body.missingSecrets.length, 8);
  assert.equal(body.database.ok, false);
});

test('Cloudflare Worker readiness requires the complete D1 schema and all secrets', async () => {
  const names = [
    'products', 'customers', 'licenses', 'activations', 'license_events',
    'support_tickets', 'license_key_deliveries', 'guardian_admin_auth_challenges', 'guardian_admin_sessions',
    'license_applications', 'guardian_update_manifests', 'api_rate_limit_buckets'
  ];
  const env = {
    ...allSecrets,
    DB: { prepare: () => ({ all: async () => ({ results: names.map((name) => ({ name })) }) }) }
  };
  const response = await handleRequest(request('/ready'), env);
  assert.equal(response.status, 200);
  assert.equal((await response.json()).ok, true);
});

test('Cloudflare Worker readiness fails when a required D1 table is missing', async () => {
  const env = {
    ...allSecrets,
    DB: { prepare: () => ({ all: async () => ({ results: [{ name: 'licenses' }] }) }) }
  };
  const response = await handleRequest(request('/ready'), env);
  assert.equal(response.status, 503);
  assert.equal((await response.json()).database.missingTables.length, 11);
});

test('license routes fail closed when D1 rate-limit storage is unavailable', async () => {
  const response = await handleRequest(new Request('https://guardian-staging.example/v1/licenses/activate', { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{}' }), allSecrets);
  assert.equal(response.status, 503);
});
