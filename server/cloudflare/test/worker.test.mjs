import test from 'node:test';
import assert from 'node:assert/strict';
import { handleRequest } from '../src/worker.mjs';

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

function request(path) {
  return new Request(`https://guardian-staging.example${path}`);
}

test('health is available without database or secrets', async () => {
  const response = await handleRequest(request('/health'), {});
  assert.equal(response.status, 200);
  assert.equal((await response.json()).ok, true);
});

test('readiness fails closed when D1 and secrets are missing', async () => {
  const response = await handleRequest(request('/ready'), {});
  assert.equal(response.status, 503);
  const body = await response.json();
  assert.equal(body.ok, false);
  assert.equal(body.missingSecrets.length, 8);
  assert.equal(body.database.ok, false);
});

test('readiness succeeds only when every required table and secret exists', async () => {
  const env = {
    ...allSecrets,
    DB: {
      prepare(sql) {
        assert.match(sql, /sqlite_master/);
        return {
          async all() {
            return {
              results: [
                'products', 'customers', 'licenses', 'activations',
                'license_events', 'support_tickets', 'license_key_deliveries',
                'guardian_admin_auth_challenges', 'guardian_admin_sessions',
                'license_applications', 'guardian_update_manifests', 'api_rate_limit_buckets'
              ].map((name) => ({ name }))
            };
          }
        };
      }
    }
  };
  const response = await handleRequest(request('/ready'), env);
  assert.equal(response.status, 200);
  assert.equal((await response.json()).ok, true);
});

test('readiness remains unavailable when a required table is absent', async () => {
  const env = {
    ...allSecrets,
    DB: {
      prepare() {
        return { async all() { return { results: [{ name: 'licenses' }] }; } };
      }
    }
  };
  const response = await handleRequest(request('/ready'), env);
  assert.equal(response.status, 503);
  assert.equal((await response.json()).database.missingTables.length, 11);
});

test('license activation fails closed when D1 rate-limit storage is unavailable', async () => {
  const response = await handleRequest(new Request('https://guardian-staging.example/v1/licenses/activate', { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{}' }), allSecrets);
  assert.equal(response.status, 503);
});
