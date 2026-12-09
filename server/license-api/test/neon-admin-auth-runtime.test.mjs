import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, sign } from 'node:crypto';
import { createLicenseApiRuntime } from '../src/license-api-runtime.mjs';
import { clearNeonAuthJwksCacheForTests } from '../src/neon-admin-auth.mjs';
import { handleFetchRequest } from '../src/fetch-adapter.mjs';

const authBaseUrl = 'https://guardian.example.neonauth.test/guardian/auth';
const issuer = new URL(authBaseUrl).origin;
const jwksUrl = authBaseUrl + '/.well-known/jwks.json';
const subject = '2f8c91a1-3b1e-4b5d-9c71-2d8f7a3e5c11';
const { privateKey, publicKey } = generateKeyPairSync('ed25519');
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'admin-test-key', use: 'sig', alg: 'EdDSA' };

function encode(value) {
  return Buffer.from(JSON.stringify(value)).toString('base64url');
}

function makeJwt() {
  const header = encode({ alg: 'EdDSA', typ: 'JWT', kid: 'admin-test-key' });
  const claims = encode({
    iss: issuer, aud: authBaseUrl, sub: subject,
    iat: Math.floor(Date.now() / 1000),
    exp: Math.floor(Date.now() / 1000) + 300
  });
  const input = header + '.' + claims;
  return input + '.' + sign(null, Buffer.from(input), privateKey).toString('base64url');
}

function createRuntime({ isAdmin = true } = {}) {
  const pool = {
    async query(sql, params) {
      assert.match(sql, /neon_auth\."user"/);
      assert.deepEqual(params, [subject]);
      return isAdmin ? { rowCount: 1, rows: [{ id: subject }] } : { rowCount: 0, rows: [] };
    }
  };
  const fetchImpl = async (url) => {
    assert.equal(url, jwksUrl);
    return new Response(JSON.stringify({ keys: [jwk] }), { status: 200 });
  };
  return createLicenseApiRuntime({
    DATABASE_URL: 'postgres://test.invalid/guardian',
    NEON_AUTH_BASE_URL: authBaseUrl,
    NEON_AUTH_JWKS_URL: jwksUrl
  }, {
    pool,
    fetch: fetchImpl,
    rateLimit: async () => ({ allowed: true, limit: 30, remaining: 29, retryAfterSeconds: 0 })
  });
}

test('Neon Auth discovery endpoint exposes only the public base URL', async () => {
  const runtime = createLicenseApiRuntime({
    NEON_AUTH_BASE_URL: authBaseUrl,
    NEON_AUTH_JWKS_URL: jwksUrl
  });
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/config'), runtime);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { enabled: true, authBaseUrl, adminEmail: null });
});

test('Neon Auth administrator JWT passes the protected verify endpoint with a live admin role', async () => {
  clearNeonAuthJwksCacheForTests();
  const runtime = createRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/verify', {
    headers: { authorization: 'Bearer ' + makeJwt() }
  }), runtime, '127.0.0.1');
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.authenticated, true);
  assert.deepEqual(body.channels, ['admin']);
});

test('Neon Auth user without the live admin role is denied', async () => {
  clearNeonAuthJwksCacheForTests();
  const runtime = createRuntime({ isAdmin: false });
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/verify', {
    headers: { authorization: 'Bearer ' + makeJwt() }
  }), runtime, '127.0.0.1');
  assert.equal(response.status, 403);
  assert.equal((await response.json()).error, '관리자 계정 권한이 없거나 이메일 인증이 완료되지 않았습니다.');
});

test('legacy static admin token remains supported during migration', async () => {
  const pool = { async query() { throw new Error('static token must not query Neon Auth roles'); } };
  const runtime = createLicenseApiRuntime({
    DATABASE_URL: 'postgres://test.invalid/guardian',
    GUARDIAN_ADMIN_TOKEN: 'a'.repeat(48)
  }, {
    pool,
    rateLimit: async () => ({ allowed: true, limit: 30, remaining: 29, retryAfterSeconds: 0 })
  });
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/verify', {
    headers: { authorization: 'Bearer ' + 'a'.repeat(48) }
  }), runtime, '127.0.0.1');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { authenticated: true, channels: ['admin'] });
});


function createUpdateRuntime({ updates = [] } = {}) {
  const pool = {
    async query(sql, params) {
      if (sql.includes('neon_auth."user"')) {
        assert.deepEqual(params, [subject]);
        return { rowCount: 1, rows: [{ id: subject, email: 'admin@example.invalid' }] };
      }
      if (/FROM guardian_update_manifests/.test(sql)) {
        return { rowCount: updates.length, rows: updates };
      }
      throw new Error('Unexpected SQL in isolated update auth test');
    }
  };
  const fetchImpl = async (url) => {
    assert.equal(url, jwksUrl);
    return new Response(JSON.stringify({ keys: [jwk] }), { status: 200 });
  };
  return createLicenseApiRuntime({
    DATABASE_URL: 'postgres://test.invalid/guardian',
    NEON_AUTH_BASE_URL: authBaseUrl,
    NEON_AUTH_JWKS_URL: jwksUrl
  }, {
    pool,
    fetch: fetchImpl,
    rateLimit: async () => ({ allowed: true, limit: 30, remaining: 29, retryAfterSeconds: 0 })
  });
}

test('Neon Auth admin JWT can read the private development update manifest', async () => {
  clearNeonAuthJwksCacheForTests();
  const runtime = createUpdateRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/updates/dev', {
    headers: { authorization: 'Bearer ' + makeJwt() }
  }), runtime, '127.0.0.1');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { update: null });
});

test('Neon Auth admin JWT can list private development update versions', async () => {
  clearNeonAuthJwksCacheForTests();
  const runtime = createUpdateRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/updates?channel=dev', {
    headers: { authorization: 'Bearer ' + makeJwt() }
  }), runtime, '127.0.0.1');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { updates: [] });
});

test('Neon Auth admin JWT receives published private development version metadata', async () => {
  clearNeonAuthJwksCacheForTests();
  const update = {
    channel: 'dev', version_code: 3986, version_name: '0.7.77-dev',
    sha256: '87df1f4e38a960cef960513f2d0947e364121c5c2103f09bc0996c49e0cc2c12',
    size_bytes: '3322811', min_supported_version_code: 3985,
    published: true, published_at: '2026-12-04T23:57:38.400Z'
  };
  const runtime = createUpdateRuntime({ updates: [update] });
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/updates?channel=dev', {
    headers: { authorization: 'Bearer ' + makeJwt() }
  }), runtime, '127.0.0.1');
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { updates: [update] });
});

test('private development version list rejects unauthenticated callers', async () => {
  const runtime = createUpdateRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/updates?channel=dev'), runtime, '127.0.0.1');
  assert.equal(response.status, 401);
});

test('private development update manifest rejects unauthenticated callers', async () => {
  const runtime = createUpdateRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/updates/dev'), runtime, '127.0.0.1');
  assert.equal(response.status, 401);
});


test('verified GitHub Actions OIDC publisher remains authorized for private dev read-back', async () => {
  const runtime = createUpdateRuntime();
  const response = await handleFetchRequest(new Request('https://guardian.test/v1/updates/dev', {
    headers: { authorization: 'Bearer github-actions-oidc' }
  }), runtime, '127.0.0.1', {
    verifyUpdatePublisher: async token => token === 'github-actions-oidc'
  });
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { update: null });
});
