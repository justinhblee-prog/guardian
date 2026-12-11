import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync } from 'node:crypto';
import { handleRequest } from '../src/worker.mjs';

test('public license-key diagnostics exposes only the derived RSA public key', async () => {
  const pair = generateKeyPairSync('rsa', { modulusLength: 2048, publicExponent: 0x10001 });
  const privateKeyPkcs8B64 = pair.privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64');
  const response = await handleRequest(
    new Request('https://guardian-staging.example/v1/diagnostics/license-key'),
    { GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64: privateKeyPkcs8B64 }
  );
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.algorithm, 'RSA-SHA256');
  assert.match(body.publicKey, /^[A-Za-z0-9+/]+=*$/);
  assert.match(body.publicKeySha256, /^[a-f0-9]{64}$/);
  assert.equal('privateKey' in body, false);
});

test('public license-key diagnostics fail closed when the signer is absent', async () => {
  const response = await handleRequest(
    new Request('https://guardian-staging.example/v1/diagnostics/license-key'),
    {}
  );
  assert.equal(response.status, 503);
});
