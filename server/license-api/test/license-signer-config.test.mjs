import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, verify as rsaVerify } from 'node:crypto';
import {
  createLicenseSignerProof,
  createLicenseSignerPublicKeyMetadata,
  validateLicenseSignerKeyPair
} from '../src/license-api-runtime.mjs';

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


test('live signer proof is an RSA-SHA256 challenge signed by the configured private key', () => {
  const pair = createSignerPair();
  const proof = createLicenseSignerProof(createPrivateKey(pair.privatePem), 1_800_000_000_000);
  assert.match(proof.payload, /^guardian-license-signer-proof-v1\nissuedAt=1800000000\nnonce=[A-Za-z0-9_-]{43}$/);
  assert.equal(
    rsaVerify('RSA-SHA256', Buffer.from(proof.payload, 'utf8'),
      createPublicKey({ key: Buffer.from(pair.publicBase64, 'base64'), format: 'der', type: 'spki' }), Buffer.from(proof.signature, 'base64')),
    true
  );
});

test('public signer metadata exposes only the matching X.509 public key and stable fingerprint', () => {
  const pair = createSignerPair();
  const metadata = createLicenseSignerPublicKeyMetadata(pair.publicBase64);
  assert.equal(metadata.publicKey, pair.publicBase64);
  assert.equal(metadata.fingerprint, createHash('sha256')
    .update(Buffer.from(pair.publicBase64, 'base64'))
    .digest('hex'));
  assert.match(metadata.fingerprint, /^[a-f0-9]{64}$/);
});
