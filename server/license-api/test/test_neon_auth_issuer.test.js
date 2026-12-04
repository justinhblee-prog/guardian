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
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'origin-test-key', use: 'sig', alg: 'EdDSA' };

function makeJwt() {
  const encode = value => Buffer.from(JSON.stringify(value)).toString('base64url');
  const header = encode({ alg: 'EdDSA', typ: 'JWT', kid: 'origin-test-key' });
  // Neon Managed Auth's issuer is the origin. The configured base URL contains
  // the database/Auth path, and the documented contract does not require aud.
  const claims = encode({
    iss: issuer,
    aud: issuer,
    sub: subject,
    iat: Math.floor(Date.now() / 1000),
    exp: Math.floor(Date.now() / 1000) + 300
  });
  const input = header + '.' + claims;
  return input + '.' + sign(null, Buffer.from(input), privateKey).toString('base64url');
}

test('Neon Auth JWT with origin issuer is accepted when configured Auth URL has a database path', async () => {
  clearNeonAuthJwksCacheForTests();
  const pool = {
    async query(sql, params) {
      assert.match(sql, /neon_auth\."user"/);
      assert.deepEqual(params, [subject]);
      return { rowCount: 1, rows: [{ id: subject, email: 'admin@example.invalid' }] };
    }
  };
  const runtime = createLicenseApiRuntime({
    DATABASE_URL: 'postgres://test.invalid/guardian',
    NEON_AUTH_BASE_URL: authBaseUrl,
    NEON_AUTH_JWKS_URL: jwksUrl
  }, {
    pool,
    fetch: async url => {
      assert.equal(url, jwksUrl);
      return new Response(JSON.stringify({ keys: [jwk] }), { status: 200 });
    },
    rateLimit: async () => ({ allowed: true, limit: 30, remaining: 29, retryAfterSeconds: 0 })
  });

  const response = await handleFetchRequest(new Request('https://guardian.test/v1/admin/auth/verify', {
    headers: { authorization: 'Bearer ' + makeJwt() }
  }), runtime, '127.0.0.1');

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { authenticated: true, channels: ['admin'] });
});
