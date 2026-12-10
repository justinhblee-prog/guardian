import { createPublicKey, verify as verifySignature } from 'node:crypto';

const ISSUER = 'https://token.actions.githubusercontent.com';
const JWKS_URL = ISSUER + '/.well-known/jwks';
const EXPECTED = Object.freeze({
  audience: 'guardian-update-publish',
  repository: 'justinhblee-prog/guardian',
  repositoryId: '1456390200',
  ref: 'refs/heads/main',
  workflowRefs: [
    'justinhblee-prog/guardian/.github/workflows/android-apk.yml@refs/heads/main',
    'justinhblee-prog/guardian/.github/workflows/android-production-release.yml@refs/heads/main'
  ]
});

function decodePart(value) {
  return JSON.parse(Buffer.from(value, 'base64url').toString('utf8'));
}

export function createGitHubActionsOidcVerifier({ fetchImpl = globalThis.fetch, now = () => Math.floor(Date.now() / 1000), expected = EXPECTED } = {}) {
  let cachedKeys = null;
  let keysExpireAt = 0;

  async function getSigningKey(kid) {
    if (!cachedKeys || now() >= keysExpireAt) {
      const response = await fetchImpl(JWKS_URL, { signal: AbortSignal.timeout(5000) });
      if (!response.ok) throw new Error('GitHub OIDC signing keys unavailable');
      const body = await response.json();
      if (!Array.isArray(body.keys)) throw new Error('Invalid GitHub OIDC key set');
      cachedKeys = body.keys;
      keysExpireAt = now() + 300;
    }
    const jwk = cachedKeys.find(key => key.kid === kid && key.kty === 'RSA' && key.use === 'sig');
    if (!jwk) throw new Error('Unknown GitHub OIDC signing key');
    return createPublicKey({ key: jwk, format: 'jwk' });
  }

  return async function verifyGitHubActionsOidc(token) {
    try {
      if (typeof token !== 'string' || token.length > 16_384) return false;
      const parts = token.split('.');
      if (parts.length !== 3) return false;
      const header = decodePart(parts[0]);
      const claims = decodePart(parts[1]);
      if (header.alg !== 'RS256' || typeof header.kid !== 'string') return false;
      const current = now();
      if (claims.iss !== ISSUER || claims.aud !== expected.audience ||
          claims.repository !== expected.repository ||
          String(claims.repository_id) !== expected.repositoryId ||
          claims.ref !== expected.ref || !(Array.isArray(expected.workflowRefs) ? expected.workflowRefs.includes(claims.workflow_ref) : claims.workflow_ref === expected.workflowRef) ||
          !(expected.eventNames || ['push', 'workflow_dispatch']).includes(claims.event_name) ||
          !Number.isInteger(claims.exp) || claims.exp <= current ||
          !Number.isInteger(claims.iat) || claims.iat > current + 60 ||
          claims.exp - claims.iat > 600 ||
          (claims.nbf !== undefined && (!Number.isInteger(claims.nbf) || claims.nbf > current + 60))) return false;
      const key = await getSigningKey(header.kid);
      const signingInput = Buffer.from(parts[0] + '.' + parts[1]);
      const signature = Buffer.from(parts[2], 'base64url');
      return verifySignature('RSA-SHA256', signingInput, key, signature);
    } catch {
      return false;
    }
  };
}
