import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync } from 'node:crypto';
import { validateLicenseSignerKeyPair } from '../src/license-api-runtime.mjs';

function createSignerPair() {
  const pair = generateKeyPairSync('rsa', {
    modulusLength: 2048,
    publicExponent: 0x10001
  });
  return {
    privatePem: pair.privateKey.export({ type: 'pkcs8', format: 'pem' }).toString(),
    publicBase64: pair.publicKey.export({ type: 'spki', format: 'der' }).toString('base64')
  };
}

test('license signer accepts the exact Android-pinned RSA verifier key', () => {
  const pair = createSignerPair();
  const signer = validateLicenseSignerKeyPair(pair.privatePem, pair.publicBase64);
  assert.equal(signer.asymmetricKeyType, 'rsa');
  assert.equal(signer.asymmetricKeyDetails.modulusLength, 2048);
});

test('license signer rejects a public key that does not match the private key', () => {
  const signer = createSignerPair();
  const unrelated = createSignerPair();
  assert.throws(
    () => validateLicenseSignerKeyPair(signer.privatePem, unrelated.publicBase64),
    /license_signer_key_mismatch/
  );
});

test('license signer rejects malformed verifier key material', () => {
  const pair = createSignerPair();
  assert.throws(
    () => validateLicenseSignerKeyPair(pair.privatePem, 'not-base64!'),
    /license_verifier_key_invalid/
  );
});

test('license signer rejects a missing private key', () => {
  assert.throws(
    () => validateLicenseSignerKeyPair('', ''),
    /license_signer_missing/
  );
});
