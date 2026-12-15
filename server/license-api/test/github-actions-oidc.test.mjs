import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, createSign } from 'node:crypto';
import { createGitHubActionsOidcVerifier } from '../src/github-actions-oidc.mjs';

const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'guardian-test-key', use: 'sig', alg: 'RS256' };
const now = 1_800_000_000;

function token(overrides = {}) {
  const header = Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid: jwk.kid })).toString('base64url');
  const claims = Buffer.from(JSON.stringify({
    iss: 'https://token.actions.githubusercontent.com',
    aud: 'guardian-update-publish',
    repository: 'justinhblee-prog/guardian',
    repository_id: '1456390200',
    ref: 'refs/heads/main',
    workflow_ref: 'justinhblee-prog/guardian/.github/workflows/android-apk.yml@refs/heads/main',
    event_name: 'push',
    iat: now - 30,
    exp: now + 300,
    ...overrides
  })).toString('base64url');
  const input = header + '.' + claims;
  const signer = createSign('RSA-SHA256');
  signer.update(input);
  signer.end();
  return input + '.' + signer.sign(privateKey).toString('base64url');
}

function verifier() {
  return createGitHubActionsOidcVerifier({
    now: () => now,
    fetchImpl: async url => {
      assert.equal(url, 'https://token.actions.githubusercontent.com/.well-known/jwks');
      return new Response(JSON.stringify({ keys: [jwk] }), { status: 200, headers: { 'content-type': 'application/json' } });
    }
  });
}

test('GitHub OIDC accepts only the pinned main-branch Android publisher workflow', async () => {
  assert.equal(await verifier()(token()), true);
});

test('GitHub OIDC rejects other repositories, refs, workflows and events', async () => {
  const verify = verifier();
  for (const claims of [
    { repository: 'attacker/guardian' },
    { repository_id: '1' },
    { ref: 'refs/heads/feature' },
    { workflow_ref: 'justinhblee-prog/guardian/.github/workflows/other.yml@refs/heads/main' },
    { event_name: 'pull_request' }
  ]) assert.equal(await verify(token(claims)), false);
});

test('GitHub OIDC rejects expired, overlong and malformed tokens', async () => {
  const verify = verifier();
  assert.equal(await verify(token({ exp: now - 1 })), false);
  assert.equal(await verify(token({ exp: now + 900 })), false);
  assert.equal(await verify('not-a-jwt'), false);
  assert.equal(await verify(token() + 'tampered'), false);
});


test('GitHub OIDC can be scoped to the filter publisher and scheduled runs', async () => {
  const expected = {
    audience: 'guardian-filter-publish',
    repository: 'justinhblee-prog/guardian',
    repositoryId: '1456390200',
    ref: 'refs/heads/main',
    workflowRef: 'justinhblee-prog/guardian/.github/workflows/guardian-daily-filter-publish-v2.yml@refs/heads/main',
    eventNames: ['push', 'schedule', 'workflow_dispatch']
  };
  const verify = createGitHubActionsOidcVerifier({
    now: () => now,
    expected,
    fetchImpl: async () => new Response(JSON.stringify({ keys: [jwk] }), { status: 200 })
  });
  assert.equal(await verify(token({
    aud: 'guardian-filter-publish',
    workflow_ref: expected.workflowRef,
    event_name: 'schedule'
  })), true);
  assert.equal(await verify(token({
    aud: 'guardian-filter-publish',
    workflow_ref: expected.workflowRef,
    event_name: 'pull_request'
  })), false);
});

test('GitHub OIDC accepts the pinned production direct-release publisher workflow', async () => {
  const verify = verifier();
  assert.equal(await verify(token({
    workflow_ref: 'justinhblee-prog/guardian/.github/workflows/android-production-release.yml@refs/heads/main',
    event_name: 'workflow_dispatch'
  })), true);
  assert.equal(await verify(token({
    workflow_ref: 'justinhblee-prog/guardian/.github/workflows/android-production-release.yml@refs/heads/main',
    ref: 'refs/heads/feature',
    event_name: 'workflow_dispatch'
  })), false);
});
