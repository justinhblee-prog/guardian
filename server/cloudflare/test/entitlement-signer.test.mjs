import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, verify } from 'node:crypto';
import { createEntitlementToken, licenseSigningPublicKeyInfo } from '../src/entitlement-signer.mjs';

function fixture() {
  const pair = generateKeyPairSync('rsa', {
    modulusLength: 2048,
    publicExponent: 0x10001
  });
  const privateDer = pair.privateKey.export({ type: 'pkcs8', format: 'der' });
  return {
    privateKeyPkcs8B64: privateDer.toString('base64'),
    publicKey: pair.publicKey
  };
}

test('Workers WebCrypto entitlement signature verifies with the existing Node Android-compatible RSA verifier', async () => {
  const { privateKeyPkcs8B64, publicKey } = fixture();
  const now = Date.UTC(2026, 11, 11, 3, 0, 0);
  const result = await createEntitlementToken({
    licenseRef: 'GDN-TEST-00000001',
    deviceBinding: 'A'.repeat(64),
    expiresAt: null,
    privateKeyPkcs8B64,
    now
  });
  assert.equal(result.payload, [
    'tokenVersion=1',
    'product=guardian',
    'entitlement=pro',
    `issuedAt=${Math.floor(now / 1000)}`,
    'licenseExpiresAt=253402300799',
    `expiresAt=${Math.floor(now / 1000) + 86400}`,
    'licenseRef=GDN-TEST-00000001',
    `deviceBinding=${'a'.repeat(64)}`
  ].join('\\n'));
  assert.equal(
    verify('RSA-SHA256', Buffer.from(result.payload, 'utf8'), publicKey, Buffer.from(result.signature, 'base64')),
    true
  );
});

test('Cloudflare public-key diagnostic exports the exact SPKI and SHA-256 fingerprint', async () => {
  const { privateKeyPkcs8B64, publicKey } = fixture();
  const info = await licenseSigningPublicKeyInfo(privateKeyPkcs8B64);
  const expectedDer = createPublicKey(publicKey).export({ type: 'spki', format: 'der' });
  assert.equal(Buffer.from(info.publicKey, 'base64').equals(expectedDer), true);
  assert.equal(info.publicKeySha256, createHash('sha256').update(expectedDer).digest('hex'));
});

test('perpetual, expired and malformed entitlement claims preserve the Neon contract', async () => {
  const { privateKeyPkcs8B64 } = fixture();
  const perpetual = await createEntitlementToken({
    licenseRef: 'GDN-TEST-00000002',
    deviceBinding: 'b'.repeat(64),
    expiresAt: null,
    privateKeyPkcs8B64,
    now: 1_800_000_000_000
  });
  assert.match(perpetual.payload, /licenseExpiresAt=253402300799/);
  await assert.rejects(() => createEntitlementToken({
    licenseRef: 'GDN-TEST-00000002',
    deviceBinding: 'b'.repeat(64),
    expiresAt: '2020-01-01T00:00:00.000Z',
    privateKeyPkcs8B64,
    now: 1_800_000_000_000
  }), /만료 시각/);
  await assert.rejects(() => createEntitlementToken({
    licenseRef: 'bad ref',
    deviceBinding: 'b'.repeat(64),
    expiresAt: null,
    privateKeyPkcs8B64
  }), /참조 값/);
});

test('public-key diagnostics reject RSA keys smaller than 2048 bits', async () => {
  const pair = generateKeyPairSync('rsa', { modulusLength: 1024, publicExponent: 0x10001 });
  const privateKeyPkcs8B64 = pair.privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64');
  await assert.rejects(() => licenseSigningPublicKeyInfo(privateKeyPkcs8B64), /2048-bit/);
});
