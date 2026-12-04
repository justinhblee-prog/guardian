import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, sign } from 'node:crypto';
import { clearNeonAuthJwksCacheForTests, verifyNeonAdminJwt } from '../src/neon-admin-auth.mjs';

const authBaseUrl = 'https://guardian.example.neonauth.test/guardian/auth';
const issuer = new URL(authBaseUrl).origin;
const jwksUrl = authBaseUrl + '/.well-known/jwks.json';
const subject = '2f8c91a1-3b1e-4b5d-9c71-2d8f7a3e5c11';
const { privateKey, publicKey } = generateKeyPairSync('ed25519');
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'test-key-1', use: 'sig', alg: 'EdDSA' };

function segment(value) {
  return Buffer.from(JSON.stringify(value)).toString('base64url');
}

function token(overrides = {}, key = privateKey, headerOverrides = {}) {
  const header = segment({ alg: 'EdDSA', typ: 'JWT', kid: 'test-key-1', ...headerOverrides });
  const claims = segment({
    iss: issuer,
    aud: issuer,
    sub: subject,
    iat: 1_800_000_000,
    exp: 1_800_000_900,
    ...overrides
  });
  const input = header + '.' + claims;
  return input + '.' + sign(null, Buffer.from(input), key).toString('base64url');
}

function fetchJwks(keys = [jwk]) {
  return async (url, options) => {
    assert.equal(url, jwksUrl);
    assert.equal(options.redirect, 'error');
    return new Response(JSON.stringify({ keys }), {
      status: 200,
      headers: { 'content-type': 'application/json' }
    });
  };
}

test('verifies a valid Neon Auth EdDSA token and returns claims', async () => {
  clearNeonAuthJwksCacheForTests();
  const claims = await verifyNeonAdminJwt(token(), {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  });
  assert.equal(claims.sub, subject);
  assert.equal(claims.iss, issuer);
});

test('rejects invalid signature, issuer, expiry and malformed subject', async () => {
  clearNeonAuthJwksCacheForTests();
  const { privateKey: unrelatedPrivateKey } = generateKeyPairSync('ed25519');
  const badSignature = token({}, unrelatedPrivateKey);
  await assert.rejects(verifyNeonAdminJwt(badSignature, {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_signature_invalid/);

  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token({ aud: 'https://attacker.invalid' }), {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_claims_invalid/);

  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token({ aud: 'https://attacker.invalid' }), {
    jwksUrl, issuer, audience: authBaseUrl, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_claims_invalid/);

  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token({ iss: 'https://attacker.invalid' }), {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_claims_invalid/);

  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token({ exp: 1_800_000_099 }), {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_token_expired_or_not_yet_valid/);

  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token({ sub: 'not-a-uuid' }), {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_claims_invalid/);
});

test('accepts Neon Auth audience as the full base URL or when omitted', async () => {
  clearNeonAuthJwksCacheForTests();
  const fullBaseUrlAudience = await verifyNeonAdminJwt(token({ aud: authBaseUrl }), {
    jwksUrl, issuer, audience: authBaseUrl, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  });
  assert.equal(fullBaseUrlAudience.sub, subject);

  clearNeonAuthJwksCacheForTests();
  const withoutAudience = await verifyNeonAdminJwt(token({ aud: undefined }), {
    jwksUrl, issuer, audience: authBaseUrl, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  });
  assert.equal(withoutAudience.sub, subject);
});

test('rejects unsigned and non-EdDSA tokens before trusting claims', async () => {
  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token({}, privateKey, { alg: 'none' }), {
    jwksUrl, issuer, fetchImpl: fetchJwks(), nowSeconds: 1_800_000_100
  }), /neon_auth_token_algorithm_invalid/);
});

test('fails closed when JWKS is unavailable or has no usable Ed25519 key', async () => {
  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token(), {
    jwksUrl, issuer, fetchImpl: async () => new Response('unavailable', { status: 503 }),
    nowSeconds: 1_800_000_100
  }), /neon_auth_jwks_unavailable/);

  clearNeonAuthJwksCacheForTests();
  await assert.rejects(verifyNeonAdminJwt(token(), {
    jwksUrl, issuer, fetchImpl: fetchJwks([{ kty: 'RSA', kid: 'wrong', n: 'abc', e: 'AQAB' }]),
    nowSeconds: 1_800_000_100
  }), /neon_auth_jwks_invalid/);
});

test('requires HTTPS JWKS and issuer configuration', async () => {
  await assert.rejects(verifyNeonAdminJwt(token(), {
    jwksUrl: 'http://example.invalid/jwks', issuer, fetchImpl: fetchJwks()
  }), /neon_auth_not_configured/);
  await assert.rejects(verifyNeonAdminJwt(token(), {
    jwksUrl, issuer: 'http://example.invalid', fetchImpl: fetchJwks()
  }), /neon_auth_not_configured/);
});
