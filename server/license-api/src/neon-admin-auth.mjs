import { createPublicKey, verify as verifySignature } from 'node:crypto';

const jwksCache = new Map();
const CLOCK_SKEW_SECONDS = 60;
const MAX_JWKS_BYTES = 64 * 1024;

function decodeSegment(segment, label) {
  if (typeof segment !== 'string' || !/^[A-Za-z0-9_-]+$/.test(segment)) {
    throw Object.assign(new Error('neon_auth_token_invalid'), { status: 401 });
  }
  try {
    return Buffer.from(segment, 'base64url');
  } catch {
    throw Object.assign(new Error('neon_auth_token_invalid'), { status: 401 });
  }
}

function parseJsonSegment(segment, label) {
  try {
    return JSON.parse(decodeSegment(segment, label).toString('utf8'));
  } catch {
    throw Object.assign(new Error('neon_auth_token_invalid'), { status: 401 });
  }
}

async function loadJwks(url, fetchImpl, now) {
  const cached = jwksCache.get(url);
  if (cached && cached.expiresAt > now) return cached.keys;

  const response = await fetchImpl(url, {
    method: 'GET',
    redirect: 'error',
    headers: { accept: 'application/json', 'cache-control': 'no-cache' },
    signal: AbortSignal.timeout(5000)
  });
  if (!response.ok) throw Object.assign(new Error('neon_auth_jwks_unavailable'), { status: 503 });
  const text = await response.text();
  if (Buffer.byteLength(text, 'utf8') > MAX_JWKS_BYTES) {
    throw Object.assign(new Error('neon_auth_jwks_invalid'), { status: 503 });
  }
  let document;
  try { document = JSON.parse(text); } catch {
    throw Object.assign(new Error('neon_auth_jwks_invalid'), { status: 503 });
  }
  if (!Array.isArray(document.keys) || document.keys.length < 1 || document.keys.length > 20) {
    throw Object.assign(new Error('neon_auth_jwks_invalid'), { status: 503 });
  }
  const keys = document.keys.filter(key =>
    key && key.kty === 'OKP' && key.crv === 'Ed25519' &&
    typeof key.kid === 'string' && key.kid.length <= 200 &&
    (!key.use || key.use === 'sig') && (!key.alg || key.alg === 'EdDSA') &&
    typeof key.x === 'string' && !('d' in key)
  );
  if (!keys.length) throw Object.assign(new Error('neon_auth_jwks_invalid'), { status: 503 });
  jwksCache.set(url, { keys, expiresAt: now + 5 * 60 * 1000 });
  return keys;
}

/**
 * Verify a Neon Managed Auth EdDSA access token. Authorization is deliberately
 * separate: callers must still resolve the subject against the live admin role.
 */
export async function verifyNeonAdminJwt(token, {
  jwksUrl,
  issuer,
  audience,
  fetchImpl = globalThis.fetch,
  nowSeconds = Math.floor(Date.now() / 1000)
} = {}) {
  if (typeof token !== 'string' || token.length > 16_384 || !token) {
    throw Object.assign(new Error('neon_auth_token_invalid'), { status: 401 });
  }
  if (typeof jwksUrl !== 'string' || !jwksUrl.startsWith('https://') ||
      typeof issuer !== 'string' || !issuer.startsWith('https://')) {
    throw Object.assign(new Error('neon_auth_not_configured'), { status: 503 });
  }

  const parts = token.split('.');
  if (parts.length !== 3) throw Object.assign(new Error('neon_auth_token_invalid'), { status: 401 });
  const header = parseJsonSegment(parts[0], 'header');
  const claims = parseJsonSegment(parts[1], 'claims');
  if (header.alg !== 'EdDSA' || typeof header.kid !== 'string' ||
      !header.kid || header.kid.length > 200) {
    throw Object.assign(new Error('neon_auth_token_algorithm_invalid'), { status: 401 });
  }

  const keys = await loadJwks(jwksUrl, fetchImpl, Date.now());
  const jwk = keys.find(key => key.kid === header.kid);
  if (!jwk) {
    jwksCache.delete(jwksUrl);
    throw Object.assign(new Error('neon_auth_signing_key_unknown'), { status: 401 });
  }

  let publicKey;
  try { publicKey = createPublicKey({ key: jwk, format: 'jwk' }); } catch {
    throw Object.assign(new Error('neon_auth_jwks_invalid'), { status: 503 });
  }
  const signingInput = Buffer.from(parts[0] + '.' + parts[1], 'ascii');
  const signature = decodeSegment(parts[2], 'signature');
  if (signature.length !== 64 || !verifySignature(null, signingInput, publicKey, signature)) {
    throw Object.assign(new Error('neon_auth_signature_invalid'), { status: 401 });
  }

  // Neon Managed Auth sets both iss and aud to the Auth URL origin.
  const allowedAudiences = new Set(
    [issuer, ...(Array.isArray(audience) ? audience : [audience])]
      .filter(value => typeof value === 'string' && value.startsWith('https://'))
  );
  // Neon Functions' documented verifier checks the Auth URL origin as iss.
  // Better Auth may emit aud as the full base URL (including its database path),
  // while older Neon tokens may use the origin; the Functions contract does not
  // require aud, so validate it only when present.
  const audienceMatches = claims.aud === undefined ||
    (typeof claims.aud === 'string' && allowedAudiences.has(claims.aud)) ||
    (Array.isArray(claims.aud) && claims.aud.some(value => allowedAudiences.has(value)));
  if (claims.iss !== issuer || !audienceMatches || typeof claims.sub !== 'string' ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(claims.sub)) {
    throw Object.assign(new Error('neon_auth_claims_invalid'), { status: 401 });
  }
  if (!Number.isSafeInteger(claims.exp) || claims.exp <= nowSeconds ||
      (claims.nbf !== undefined && (!Number.isSafeInteger(claims.nbf) || claims.nbf > nowSeconds + CLOCK_SKEW_SECONDS)) ||
      (claims.iat !== undefined && (!Number.isSafeInteger(claims.iat) || claims.iat > nowSeconds + CLOCK_SKEW_SECONDS))) {
    throw Object.assign(new Error('neon_auth_token_expired_or_not_yet_valid'), { status: 401 });
  }
  return claims;
}

export function clearNeonAuthJwksCacheForTests() {
  jwksCache.clear();
}
