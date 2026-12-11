import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { createHash, generateKeyPairSync, verify } from 'node:crypto';
import { hashLicenseKey } from '../../license-api/src/license-core.mjs';
import {
  activateD1License, deactivateD1License, hashCloudflareLicenseKey, issueD1License,
  listD1Licenses, refreshD1License, resendD1LicenseEmail, revokeD1License, verifyCloudflareLicenseKey
} from '../src/d1-license-service.mjs';

class D1Shim {
  constructor() {
    this.sqlite = new DatabaseSync(':memory:');
    this.sqlite.exec(readFileSync(new URL('../migrations/0001_initial.sql', import.meta.url), 'utf8'));
    this.sqlite.exec(readFileSync(new URL('../migrations/0002_seed_guardian_pro.sql', import.meta.url), 'utf8'));
    this.sqlite.exec(readFileSync(new URL('../migrations/0003_encrypted_license_delivery.sql', import.meta.url), 'utf8'));
    assert.equal(this.sqlite.prepare("SELECT count(*) AS n FROM products WHERE code='guardian-pro' AND active=1").get().n, 1);
  }
  prepare(sql) {
    const sqlite = this.sqlite;
    const prepared = {
      bind(...values) {
        const bound = {
          run() {
            const result = sqlite.prepare(sql).run(...values);
            return { success: true, meta: { changes: Number(result.changes) } };
          }
        };
        if (/^\s*(SELECT|PRAGMA)\b/i.test(sql) || /\bRETURNING\b/i.test(sql)) {
          bound.all = () => ({ results: sqlite.prepare(sql).all(...values) });
        }
        return bound;
      }
    };
    if (/^\s*(SELECT|PRAGMA)\b/i.test(sql)) {
      prepared.all = () => ({ results: sqlite.prepare(sql).all() });
    }
    return prepared;
  }
  async batch(statements) {
    this.sqlite.exec('BEGIN IMMEDIATE');
    try {
      const results = statements.map((statement) => (
        typeof statement.all === 'function' ? statement.all() : statement.run()
      ));
      this.sqlite.exec('COMMIT');
      return results;
    } catch (error) {
      this.sqlite.exec('ROLLBACK');
      throw error;
    }
  }
  close() { this.sqlite.close(); }
}

const pepper = 'guardian-cloudflare-test-pepper-at-least-32';
const privatePair = generateKeyPairSync('rsa', { modulusLength: 2048, publicExponent: 0x10001 });
const privateKeyPkcs8B64 = privatePair.privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64');
const env = { GUARDIAN_LICENSE_LOOKUP_SECRET: pepper, GUARDIAN_LICENSE_DELIVERY_SECRET: 'guardian-delivery-secret-at-least-32-characters', GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64: privateKeyPkcs8B64, GUARDIAN_EMAIL_API_URL: 'https://mail.example.test/send', GUARDIAN_EMAIL_API_TOKEN: 'test-token-at-least-16', GUARDIAN_EMAIL_FROM: 'Guardian <noreply@example.test>' };
const deviceA = 'a'.repeat(64);
const deviceB = 'b'.repeat(64);

test('Cloudflare scrypt and HMAC lookup exactly match the existing Neon license-key contract', async () => {
  const key = 'GDN-01234567-89ABCDEF-01234567-89ABCDEF-01234567';
  const salt = '0123456789abcdef0123456789abcdef';
  const neon = await hashLicenseKey(key, pepper, salt);
  const cloudflare = await hashCloudflareLicenseKey(key, pepper, salt);
  assert.equal(cloudflare.saltHex, neon.saltHex);
  assert.equal(cloudflare.hashHex, neon.hashHex);
  assert.equal(cloudflare.keyLookup, neon.keyLookup);
  assert.equal(await verifyCloudflareLicenseKey(key, salt, neon.hashHex, pepper), true);
  assert.equal(await verifyCloudflareLicenseKey('GDN-FFFFFFFF-FFFFFFFF-FFFFFFFF-FFFFFFFF-FFFFFFFF', salt, neon.hashHex, pepper), false);
});

test('D1 issuance stores only scrypt/HMAC key material and links existing customer records', async () => {
  const db = new D1Shim();
  try {
    const now = Date.UTC(2026, 11, 11);
    const first = await issueD1License(db, {
      planCode: 'annual_365d', validDays: 365, maxDevices: 2,
      customer: { name: 'Guardian Test', email: 'test@example.com', orderRef: 'ORDER-1' }
    }, env, now);
    const second = await issueD1License(db, {
      planCode: 'lifetime', validDays: 0, maxDevices: 1,
      customer: { name: 'Guardian Test Updated', email: 'test@example.com' }
    }, env, now + 1000);
    assert.match(first.licenseKey, /^GDN-(?:[A-F0-9]{8}-){5}[A-F0-9]{8}$/);
    assert.equal(first.license.expiresAt, now + 365 * 86400000);
    assert.equal(second.license.expiresAt, null);
    assert.equal(db.sqlite.prepare('SELECT count(*) AS n FROM customers').get().n, 1);
    assert.equal(db.sqlite.prepare('SELECT count(*) AS n FROM licenses').get().n, 2);
    const row = db.sqlite.prepare('SELECT * FROM licenses WHERE id=?').get(second.license.id);
    assert.equal(row.customer_id, db.sqlite.prepare('SELECT id FROM customers WHERE lower(email)=lower(?)').get('test@example.com').id);
    assert.equal('licenseKey' in row, false);
    assert.equal(await verifyCloudflareLicenseKey(first.licenseKey, row.key_salt, row.key_hash, pepper), false);
    const listed = await listD1Licenses(db);
    assert.equal(listed.licenses.length, 2);
    assert.equal(listed.licenses[0].customer_email, 'test@example.com');
  } finally { db.close(); }
});

test('D1 activation signs the exact Android-compatible entitlement and refresh remains idempotent', async () => {
  const db = new D1Shim();
  try {
    const now = Date.UTC(2026, 11, 11);
    const issued = await issueD1License(db, { planCode: 'annual_365d', validDays: 365, maxDevices: 1 }, env, now);
    const activated = await activateD1License(db, {
      licenseKey: issued.licenseKey, deviceBinding: deviceA, appVersion: '1.0.0'
    }, env, now + 1000);
    const signature = Buffer.from(activated.signature, 'base64');
    assert.equal(verify('RSA-SHA256', Buffer.from(activated.payload, 'utf8'), privatePair.publicKey, signature), true);
    assert.match(activated.payload, /\nproduct=guardian\nentitlement=pro\n/);
    const retried = await activateD1License(db, {
      licenseKey: issued.licenseKey, deviceBinding: deviceA, appVersion: '1.0.1'
    }, env, now + 2000);
    assert.equal(retried.licenseRef, issued.license.licenseRef);
    const refreshed = await refreshD1License(db, {
      licenseRef: issued.license.licenseRef, deviceBinding: deviceA
    }, env, now + 3000);
    assert.equal(verify('RSA-SHA256', Buffer.from(refreshed.payload), privatePair.publicKey, Buffer.from(refreshed.signature, 'base64')), true);
    await assert.rejects(() => activateD1License(db, {
      licenseKey: issued.licenseKey, deviceBinding: deviceB
    }, env, now + 4000), /허용된 활성화 기기 수/);
  } finally { db.close(); }
});

test('D1 device deactivation releases one slot and records an audit event', async () => {
  const db = new D1Shim();
  try {
    const now = Date.UTC(2026, 11, 11);
    const issued = await issueD1License(db, { planCode: 'annual_365d', validDays: 365, maxDevices: 1 }, env, now);
    await activateD1License(db, { licenseKey: issued.licenseKey, deviceBinding: deviceA }, env, now + 1000);
    assert.deepEqual(await deactivateD1License(db, {
      licenseRef: issued.license.licenseRef, deviceBinding: deviceA
    }, now + 2000), { deactivated: 1 });
    assert.deepEqual(await deactivateD1License(db, {
      licenseRef: issued.license.licenseRef, deviceBinding: deviceA
    }, now + 3000), { deactivated: 0 });
    assert.equal(db.sqlite.prepare("SELECT count(*) AS n FROM license_events WHERE event_type='deactivated'").get().n, 1);
    const next = await activateD1License(db, {
      licenseKey: issued.licenseKey, deviceBinding: deviceB
    }, env, now + 4000);
    assert.equal(next.licenseRef, issued.license.licenseRef);
  } finally { db.close(); }
});

test('D1 revocation releases active devices and blocks subsequent entitlement refresh', async () => {
  const db = new D1Shim();
  try {
    const now = Date.UTC(2026, 11, 11);
    const issued = await issueD1License(db, { planCode: 'lifetime', validDays: 0 }, env, now);
    await activateD1License(db, { licenseKey: issued.licenseKey, deviceBinding: deviceA }, env, now + 1000);
    assert.equal((await revokeD1License(db, issued.license.id, now + 2000)).revoked, true);
    assert.equal((await revokeD1License(db, issued.license.id, now + 3000)).revoked, false);
    await assert.rejects(() => refreshD1License(db, {
      licenseRef: issued.license.licenseRef, deviceBinding: deviceA
    }, env, now + 4000), /활성 라이선스를 찾을 수 없습니다/);
    assert.equal(db.sqlite.prepare('SELECT count(*) AS n FROM activations WHERE deactivated_at IS NULL').get().n, 0);
  } finally { db.close(); }
});

test('issued license keys are AES-GCM encrypted at rest and can be emailed again without plaintext persistence', async () => {
  const db = new D1Shim();
  const originalFetch = globalThis.fetch;
  const sent = [];
  globalThis.fetch = async (url, init) => {
    sent.push({ url, body: JSON.parse(init.body) });
    return new Response('{}', { status: 200, headers: { 'content-type': 'application/json' } });
  };
  try {
    const now = Date.UTC(2026, 11, 11);
    const issued = await issueD1License(db, {
      planCode: 'annual_365d', validDays: 365,
      customer: { name: 'Encrypted Delivery', email: 'delivery@example.com' }
    }, env, now);
    const stored = db.sqlite.prepare('SELECT * FROM license_key_deliveries WHERE license_id=?').get(issued.license.id);
    assert.ok(stored);
    assert.notEqual(stored.key_ciphertext, issued.licenseKey);
    assert.equal(stored.send_status, 'pending');
    assert.equal(JSON.stringify(stored).includes(issued.licenseKey), false);
    const delivery = await resendD1LicenseEmail(db, issued.license.id, env, now + 1000);
    assert.deepEqual(delivery, { sent: true, recipient: 'delivery@example.com' });
    assert.equal(sent.length, 1);
    assert.deepEqual(sent[0].body.to, ['delivery@example.com']);
    assert.ok(sent[0].body.text.includes(issued.licenseKey));
    const updated = db.sqlite.prepare('SELECT send_status,send_attempts,last_sent_at FROM license_key_deliveries WHERE license_id=?').get(issued.license.id);
    assert.deepEqual({ ...updated }, { send_status: 'sent', send_attempts: 1, last_sent_at: now + 1000 });
    assert.equal(db.sqlite.prepare("SELECT count(*) AS n FROM license_events WHERE event_type='email_sent'").get().n, 1);
    await assert.rejects(() => resendD1LicenseEmail(db, issued.license.id, {
      ...env, GUARDIAN_LICENSE_DELIVERY_SECRET: 'wrong-secret-at-least-32-characters'
    }, now + 2000));
  } finally {
    globalThis.fetch = originalFetch;
    db.close();
  }
});
