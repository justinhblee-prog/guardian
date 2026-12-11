import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { activateDevice, deactivateDevice } from '../src/d1-license-repository.mjs';

class D1Shim {
  constructor() {
    this.sqlite = new DatabaseSync(':memory:');
    this.sqlite.exec('PRAGMA foreign_keys=ON');
    this.sqlite.exec(`
      CREATE TABLE licenses (
        id TEXT PRIMARY KEY, key_lookup TEXT NOT NULL UNIQUE,
        status TEXT NOT NULL, expires_at INTEGER, max_devices INTEGER NOT NULL
      );
      CREATE TABLE activations (
        id TEXT PRIMARY KEY, license_id TEXT NOT NULL REFERENCES licenses(id),
        device_binding TEXT NOT NULL, app_version TEXT NOT NULL DEFAULT '',
        activated_at INTEGER NOT NULL, last_seen_at INTEGER NOT NULL,
        deactivated_at INTEGER, UNIQUE(license_id, device_binding)
      );
    `);
  }
  prepare(sql) {
    const db = this.sqlite;
    return {
      bind(...values) {
        return {
          run() {
            const result = db.prepare(sql).run(...values);
            return { success: true, meta: { changes: Number(result.changes) } };
          },
          all() {
            return { results: db.prepare(sql).all(...values) };
          }
        };
      }
    };
  }
  async batch(statements) {
    this.sqlite.exec('BEGIN IMMEDIATE');
    try {
      const results = statements.map((statement) => {
        // Each D1 statement is already bound; the shim executes through the
        // prepared statement interface to preserve D1's ordered batch contract.
        if (typeof statement.all === 'function') return statement.all();
        return statement.run();
      });
      this.sqlite.exec('COMMIT');
      return results;
    } catch (error) {
      this.sqlite.exec('ROLLBACK');
      throw error;
    }
  }
  close() { this.sqlite.close(); }
  addLicense({ id = 'license-1', keyLookup = 'a'.repeat(64), expiresAt = null, maxDevices = 1, status = 'active' } = {}) {
    this.sqlite.prepare('INSERT INTO licenses(id,key_lookup,status,expires_at,max_devices) VALUES(?,?,?,?,?)')
      .run(id, keyLookup, status, expiresAt, maxDevices);
  }
}

const deviceA = '1'.repeat(64);
const deviceB = '2'.repeat(64);
const keyLookup = 'a'.repeat(64);
const input = (deviceBinding, now = 1_000) => ({
  keyLookup, deviceBinding, appVersion: '1.0.0', now
});

test('D1 activation is idempotent for the same device binding', async () => {
  const db = new D1Shim();
  try {
    db.addLicense();
    const first = await activateDevice(db, input(deviceA));
    const retry = await activateDevice(db, input(deviceA, 2_000));
    assert.equal(first.ok, true);
    assert.equal(retry.ok, true);
    assert.equal(first.activationId, retry.activationId);
    assert.equal(retry.activeDevices, 1);
    assert.equal(retry.lastSeenAt, 2_000);
  } finally { db.close(); }
});

test('D1 activation enforces the device cap for competing distinct devices', async () => {
  const db = new D1Shim();
  try {
    db.addLicense({ maxDevices: 1 });
    const results = await Promise.all([
      activateDevice(db, input(deviceA)),
      activateDevice(db, input(deviceB))
    ]);
    assert.equal(results.filter((result) => result.ok).length, 1);
    assert.equal(results.filter((result) => result.reason === 'device_limit').length, 1);
    const count = db.sqlite.prepare('SELECT count(*) AS count FROM activations WHERE deactivated_at IS NULL').get().count;
    assert.equal(count, 1);
  } finally { db.close(); }
});

test('D1 activation can reuse a deactivated device slot without creating a duplicate row', async () => {
  const db = new D1Shim();
  try {
    db.addLicense({ maxDevices: 1 });
    const first = await activateDevice(db, input(deviceA));
    const released = await deactivateDevice(db, {
      licenseId: first.licenseId, deviceBinding: deviceA, now: 2_000
    });
    const again = await activateDevice(db, input(deviceA, 3_000));
    assert.equal(released.deactivated, true);
    assert.equal(again.ok, true);
    assert.equal(again.activationId, first.activationId);
    assert.equal(db.sqlite.prepare('SELECT count(*) AS count FROM activations').get().count, 1);
  } finally { db.close(); }
});

test('D1 activation denies revoked and expired licenses', async () => {
  const revoked = new D1Shim();
  const expired = new D1Shim();
  try {
    revoked.addLicense({ status: 'revoked' });
    expired.addLicense({ expiresAt: 999 });
    assert.equal((await activateDevice(revoked, input(deviceA))).reason, 'inactive');
    assert.equal((await activateDevice(expired, input(deviceA))).reason, 'expired');
  } finally {
    revoked.close();
    expired.close();
  }
});

test('D1 deactivation is idempotent and only frees an active device once', async () => {
  const db = new D1Shim();
  try {
    db.addLicense();
    const active = await activateDevice(db, input(deviceA));
    const args = { licenseId: active.licenseId, deviceBinding: deviceA, now: 2_000 };
    assert.equal((await deactivateDevice(db, args)).deactivated, true);
    assert.equal((await deactivateDevice(db, args)).deactivated, false);
  } finally { db.close(); }
});
