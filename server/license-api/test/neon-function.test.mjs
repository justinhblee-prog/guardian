import test from 'node:test';
import assert from 'node:assert/strict';
import { createNeonLicenseHandler } from '../functions/guardianapi/index.mjs';

test('Neon database URLs pin the current strict TLS behavior explicitly', () => {
  const normalized = new URL(normalizeNeonDatabaseUrl(
    'postgresql://guardian:encoded%40password@ep-example.ap-southeast-1.aws.neon.tech/guardian?sslmode=require&application_name=guardian'
  ));
  assert.equal(normalized.searchParams.get('sslmode'), 'verify-full');
  assert.equal(normalized.searchParams.get('application_name'), 'guardian');
  assert.equal(normalized.username, 'guardian');
  assert.equal(normalized.password, 'encoded%40password');
  assert.equal(normalized.hostname, 'ep-example.ap-southeast-1.aws.neon.tech');
  assert.equal(normalized.pathname, '/guardian');
});

test('Neon database URL normalization preserves explicit non-legacy SSL modes', () => {
  const disabled = new URL(normalizeNeonDatabaseUrl('postgres://guardian:pw@localhost/db?sslmode=disable'));
  assert.equal(disabled.searchParams.get('sslmode'), 'disable');
  const absent = new URL(normalizeNeonDatabaseUrl('postgres://guardian:pw@localhost/db'));
  assert.equal(absent.searchParams.has('sslmode'), false);
  assert.equal(normalizeNeonDatabaseUrl(''), '');
});
import { normalizeNeonDatabaseUrl } from '../src/license-api-runtime.mjs';

const handler = createNeonLicenseHandler({
  NODE_ENV: 'test',
  DATABASE_URL: '',
  GUARDIAN_ADMIN_TOKEN: '',
  GUARDIAN_LICENSE_LOOKUP_SECRET: '',
  GUARDIAN_LICENSE_PRIVATE_KEY: ''
});

test('Neon Function serves the shared license API health endpoint', async () => {
  const response = await handler.fetch(new Request('https://guardian.example/health'));
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, service: 'guardian-license-api' });
});

test('Neon Function fails administrator authentication closed when the server token is absent', async () => {
  const response = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/verify'));
  assert.equal(response.status, 401);
});

test('Neon Function fails readiness closed until database and signing secrets exist', async () => {
  const response = await handler.fetch(new Request('https://guardian.example/ready'));
  assert.equal(response.status, 503);
});

const adminToken = 'guardian-admin-test-token-'.padEnd(64, 'x');
const adminHandler = createNeonLicenseHandler({
  NODE_ENV: 'test',
  DATABASE_URL: '',
  GUARDIAN_ADMIN_TOKEN: adminToken,
  GUARDIAN_LICENSE_LOOKUP_SECRET: '',
  GUARDIAN_LICENSE_PRIVATE_KEY: '',
  GUARDIAN_RATE_LIMIT_MAX: '2',
  GUARDIAN_RATE_LIMIT_WINDOW_MS: '60000'
});

test('Neon Function verifies administrator channel credentials without database readiness', async () => {
  const invalid = await adminHandler.fetch(new Request('https://guardian.example/v1/admin/auth/verify', {
    headers: { authorization: 'Bearer wrong-token' }
  }));
  assert.equal(invalid.status, 401);

  const valid = await adminHandler.fetch(new Request('https://guardian.example/v1/admin/auth/verify', {
    headers: { authorization: `Bearer ${adminToken}` }
  }));
  assert.equal(valid.status, 200);
  assert.deepEqual(await valid.json(), { authenticated: true, channels: ['admin'] });

  const limited = await adminHandler.fetch(new Request('https://guardian.example/v1/admin/auth/verify', {
    headers: { authorization: `Bearer ${adminToken}` }
  }));
  assert.equal(limited.status, 429);
});

test('Neon Function serves admin HTML and all ES module assets', async () => {
  const html = await handler.fetch(new Request('https://guardian.example/admin'));
  assert.equal(html.status, 200);
  assert.match(await html.text(), /<html/i);

  const js = await handler.fetch(new Request('https://guardian.example/admin.js'));
  assert.equal(js.status, 200);
  const adminScript = await js.text();
  assert.match(adminScript, /email-otp\/send-verification-otp/);
  assert.match(adminScript, /sign-in\/email-otp/);
  assert.match(adminScript, /get-session/);
  assert.match(adminScript, /neon-session/);
  assert.doesNotMatch(adminScript, /provider: 'google'/);

  const model = await handler.fetch(new Request('https://guardian.example/admin-model.mjs'));
  assert.equal(model.status, 200);
  assert.match(await model.text(), /effectiveLicenseStatus/);
});

test('Neon Function rejects oversized request bodies', async () => {
  const response = await handler.fetch(new Request('https://guardian.example/v1/licenses/activate', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: 'x'.repeat(16 * 1024 + 1)
  }));
  assert.equal(response.status, 413);
});

test('Neon Function refuses administrator email OTP until database and SMTP configuration are present', async () => {
  const response = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/request-code', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ email: 'admin@example.com' })
  }));
  assert.equal(response.status, 503);
});

test('Neon Function requires a strong administrator OTP HMAC secret even when SMTP is configured', async () => {
  for (const authSecret of [undefined, 'too-short']) {
    const environment = {
      NODE_ENV: 'test',
      DATABASE_URL: 'postgres://guardian-test/guardian',
      GUARDIAN_ADMIN_EMAIL: 'admin@example.com',
      GUARDIAN_ADMIN_SMTP_HOST: 'smtp.example.com',
      GUARDIAN_ADMIN_SMTP_USER: 'guardian@example.com',
      GUARDIAN_ADMIN_SMTP_PASS: 'test-only-password',
      GUARDIAN_ADMIN_SMTP_FROM: 'guardian@example.com'
    };
    if (authSecret !== undefined) environment.GUARDIAN_ADMIN_AUTH_SECRET = authSecret;
    const configuredHandler = createNeonLicenseHandler(environment);
    const response = await configuredHandler.fetch(new Request('https://guardian.example/v1/admin/auth/request-code', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ email: 'admin@example.com' })
    }));
    assert.equal(response.status, 503);
  }
});


test('Neon Function protects filter notification with publisher OIDC and sends through server SMTP', async () => {
  let sentMessage;
  const notificationHandler = createNeonLicenseHandler({
    NODE_ENV: 'test',
    DATABASE_URL: '',
    GUARDIAN_ADMIN_EMAIL: 'admin@example.com',
    GUARDIAN_ADMIN_SMTP_HOST: 'smtp.example.test',
    GUARDIAN_ADMIN_SMTP_PORT: '587',
    GUARDIAN_ADMIN_SMTP_USER: 'guardian@example.test',
    GUARDIAN_ADMIN_SMTP_PASS: 'test-only-password',
    GUARDIAN_ADMIN_SMTP_FROM: 'Guardian <guardian@example.test>'
  }, {
    verifyFilterPublisher: async token => token === 'signed-test-token',
    nodemailer: {
      createTransport: () => ({
        sendMail: async message => {
          sentMessage = message;
          return { accepted: ['admin@example.com'], messageId: 'test-message' };
        },
        close() {}
      })
    }
  });
  const url = 'https://guardian.example/v1/internal/filter-notification';
  const body = JSON.stringify({
    status: 'success',
    runUrl: 'https://github.com/justinhblee-prog/guardian/actions/runs/12345',
    commit: 'a'.repeat(40),
    sourceCount: 1,
    to: 'attacker@example.invalid'
  });
  const denied = await notificationHandler.fetch(new Request(url, {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: 'Bearer wrong-token' }, body
  }));
  assert.equal(denied.status, 401);

  const accepted = await notificationHandler.fetch(new Request(url, {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: 'Bearer signed-test-token' }, body
  }));
  assert.equal(accepted.status, 200);
  assert.equal((await accepted.json()).sent, true);
  assert.equal(sentMessage.to, 'admin@example.com');
});
