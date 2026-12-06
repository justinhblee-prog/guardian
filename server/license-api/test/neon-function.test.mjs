import test from 'node:test';
import { createHash, generateKeyPairSync } from 'node:crypto';
import assert from 'node:assert/strict';
import { createNeonLicenseHandler } from '../functions/guardianapi/index.mjs';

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

function readyDatabasePool() {
  const tableNames = new Proxy({}, { get: (_target, property) => String(property) });
  return {
    async query(sql) {
      if (String(sql).includes('to_regclass')) return { rows: [tableNames], rowCount: 1 };
      return { rows: [{ one: 1 }], rowCount: 1 };
    }
  };
}

test('Neon readiness confirms the server private key matches the Android-pinned public key', async () => {
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const privateKeyPem = privateKey.export({ type: 'pkcs8', format: 'pem' });
  const publicKeyDer = publicKey.export({ type: 'spki', format: 'der' });
  const publicKeyBase64 = publicKeyDer.toString('base64');
  const readyHandler = createNeonLicenseHandler({
    NODE_ENV: 'test',
    DATABASE_URL: 'postgres://guardian-test/guardian',
    GUARDIAN_LICENSE_LOOKUP_SECRET: 'test-lookup-secret-'.padEnd(40, 'x'),
    GUARDIAN_LICENSE_PRIVATE_KEY: privateKeyPem,
    GUARDIAN_LICENSE_PUBLIC_KEY: publicKeyBase64
  }, { pool: readyDatabasePool() });

  const response = await readyHandler.fetch(new Request('https://guardian.example/ready'));
  assert.equal(response.status, 200);
  const payload = await response.json();
  assert.equal(payload.licenseSigningPublicKeySha256, createHash('sha256').update(publicKeyDer).digest('hex'));
});

test('Neon readiness rejects a private key that does not match the Android-pinned public key', async () => {
  const signer = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const unrelated = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const readyHandler = createNeonLicenseHandler({
    NODE_ENV: 'test',
    DATABASE_URL: 'postgres://guardian-test/guardian',
    GUARDIAN_LICENSE_LOOKUP_SECRET: 'test-lookup-secret-'.padEnd(40, 'x'),
    GUARDIAN_LICENSE_PRIVATE_KEY: signer.privateKey.export({ type: 'pkcs8', format: 'pem' }),
    GUARDIAN_LICENSE_PUBLIC_KEY: unrelated.publicKey.export({ type: 'spki', format: 'der' }).toString('base64')
  }, { pool: readyDatabasePool() });

  const response = await readyHandler.fetch(new Request('https://guardian.example/ready'));
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), { ok: false, error: 'not_ready' });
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
