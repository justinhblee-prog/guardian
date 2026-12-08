import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { createLicenseApiRuntime } from '../src/license-api-runtime.mjs';
import { handleFetchRequest } from '../src/fetch-adapter.mjs';

const ADMIN_TOKEN = 'guardian-admin-runtime-smtp-test-token'.padEnd(64, 'x');

function createTestRuntime({ sender, user = 'smtp-user@example.test' } = {}) {
  let deliveredMessage;
  let transportOptions;
  const pool = {
    async query(sql, params) {
      if (sql.includes('SELECT count(*)::int AS count FROM guardian_admin_auth_challenges')) {
        assert.deepEqual(params, ['admin@example.test']);
        return { rowCount: 1, rows: [{ count: 0 }] };
      }
      if (sql.includes('UPDATE guardian_admin_auth_challenges SET consumed_at=now()')) {
        return { rowCount: 0, rows: [] };
      }
      if (sql.includes('INSERT INTO guardian_admin_auth_challenges')) {
        assert.equal(params.length, 4);
        return { rowCount: 1, rows: [] };
      }
      throw new Error('Unexpected SQL in SMTP sender runtime test: ' + sql);
    }
  };
  const nodemailer = {
    createTransport(options) {
      transportOptions = options;
      return {
        async sendMail(message) {
          deliveredMessage = message;
          return { accepted: [message.to], rejected: [] };
        },
        close() {}
      };
    }
  };
  const environment = {
    NODE_ENV: 'test',
    DATABASE_URL: 'postgres://test.invalid/guardian',
    GUARDIAN_ADMIN_TOKEN: ADMIN_TOKEN,
    GUARDIAN_ADMIN_EMAIL: 'admin@example.test',
    GUARDIAN_ADMIN_AUTH_SECRET: 'a'.repeat(48),
    GUARDIAN_ADMIN_SMTP_HOST: 'smtp.example.test',
    GUARDIAN_ADMIN_SMTP_PORT: '587',
    GUARDIAN_ADMIN_SMTP_USER: user,
    GUARDIAN_ADMIN_SMTP_PASS: 'test-password'
  };
  if (sender !== undefined) environment.GUARDIAN_ADMIN_SMTP_FROM = sender;
  const runtime = createLicenseApiRuntime(environment, {
    pool,
    nodemailer,
    rateLimit: async () => ({ allowed: true, limit: 30, remaining: 29, retryAfterSeconds: 0 })
  });
  return {
    runtime,
    get deliveredMessage() { return deliveredMessage; },
    get transportOptions() { return transportOptions; }
  };
}

test('legacy admin OTP delivery falls back to SMTP_USER when SMTP_FROM is unset', async () => {
  const fixture = createTestRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/request-code', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email: 'admin@example.test' })
  }), fixture.runtime, '127.0.0.1');

  assert.equal(response.status, 200, await response.text());
  assert.deepEqual(await response.json(), { sent: true, expiresIn: 600 });
  assert.equal(fixture.deliveredMessage.from, 'smtp-user@example.test');
  assert.equal(fixture.deliveredMessage.to, 'admin@example.test');
  assert.equal(fixture.transportOptions.auth.user, 'smtp-user@example.test');
});

test('legacy admin OTP delivery preserves an explicitly configured SMTP_FROM', async () => {
  const fixture = createTestRuntime({ sender: 'guardian-sender@example.test' });
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/request-code', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email: 'admin@example.test' })
  }), fixture.runtime, '127.0.0.1');

  assert.equal(response.status, 200, await response.text());
  assert.equal(fixture.deliveredMessage.from, 'guardian-sender@example.test');
});

test('licence and admin OTP mail paths both use the shared runtime sender resolver', async () => {
  const source = await readFile(new URL('../src/license-api-runtime.mjs', import.meta.url), 'utf8');
  assert.match(source, /import \{ resolveSmtpFrom \} from '\.\.\/scripts\/smtp-sender\.mjs'/);
  assert.equal((source.match(/from: resolveSmtpFrom\(environment\)/g) || []).length, 2);
  assert.match(source, /environment\.GUARDIAN_ADMIN_SMTP_FROM \|\| environment\.GUARDIAN_ADMIN_SMTP_USER/);
});
