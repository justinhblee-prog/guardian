import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';

const migrationPath = fileURLToPath(new URL('../../cloudflare/migrations/0001_initial.sql', import.meta.url));
const migration = readFileSync(migrationPath, 'utf8');

function createDatabase() {
  const db = new DatabaseSync(':memory:');
  db.exec(migration);
  return db;
}

test('Cloudflare D1 initial migration applies cleanly to SQLite', () => {
  const db = createDatabase();
  try {
    const tables = db.prepare(
      "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name"
    ).all().map((row) => row.name);
    for (const table of [
      'products', 'customers', 'licenses', 'activations', 'license_events',
      'api_rate_limit_buckets', 'support_tickets', 'guardian_admin_auth_challenges',
      'guardian_admin_sessions', 'license_applications', 'guardian_update_manifests'
    ]) assert.ok(tables.includes(table), `missing D1 table: ${table}`);
  } finally {
    db.close();
  }
});

test('D1 schema preserves license expiry, device cap, and unique activation invariants', () => {
  const db = createDatabase();
  try {
    db.prepare('INSERT INTO products(id,code,name,entitlement,created_at) VALUES(?,?,?,?,?)')
      .run('product-1', 'guardian-pro', 'Guardian Pro', 'pro', 1000);
    db.prepare('INSERT INTO customers(id,name,email,created_at,updated_at) VALUES(?,?,?,?,?)')
      .run('customer-1', 'Test Customer', 'test@example.invalid', 1000, 1000);
    db.prepare(`INSERT INTO licenses
      (id,license_ref,product_id,customer_id,key_salt,key_hash,key_lookup,status,expires_at,max_devices,created_at)
      VALUES(?,?,?,?,?,?,?,?,?,?,?)`)
      .run('license-1', 'lic_test_0001', 'product-1', 'customer-1', 'salt', 'hash', 'lookup', 'active', null, 1, 1000);

    const license = db.prepare('SELECT expires_at,max_devices FROM licenses WHERE id=?').get('license-1');
    assert.equal(license.expires_at, null, 'NULL expiry must represent a lifetime license');
    assert.equal(license.max_devices, 1);

    const insertActivation = db.prepare(`INSERT INTO activations
      (id,license_id,device_binding,app_version,activated_at,last_seen_at)
      VALUES(?,?,?,?,?,?)`);
    insertActivation.run('activation-1', 'license-1', 'a'.repeat(64), '1.0', 1000, 1000);
    assert.throws(
      () => insertActivation.run('activation-2', 'license-1', 'a'.repeat(64), '1.0', 1001, 1001),
      /UNIQUE constraint failed/
    );
    assert.throws(
      () => db.prepare(`INSERT INTO licenses
        (id,license_ref,product_id,key_salt,key_hash,key_lookup,status,expires_at,max_devices,created_at)
        VALUES(?,?,?,?,?,?,?,?,?,?)`)
        .run('license-2', 'lic_test_0002', 'product-1', 'salt', 'hash', 'lookup-2', 'active', null, 21, 1000),
      /CHECK constraint failed/
    );
  } finally {
    db.close();
  }
});

test('D1 schema preserves license application state machine constraints', () => {
  const db = createDatabase();
  try {
    assert.throws(
      () => db.prepare(`INSERT INTO license_applications
        (id,request_ref,access_token_hash,customer_name,customer_email,status,delivery_status,created_at,updated_at)
        VALUES(?,?,?,?,?,?,?,?,?)`)
        .run('app-1', 'request-1', 'b'.repeat(64), 'Customer', 'test@example.invalid', 'approved', 'available', 1000, 1000),
      /CHECK constraint failed/
    );
    db.prepare(`INSERT INTO license_applications
      (id,request_ref,access_token_hash,customer_name,customer_email,status,delivery_status,created_at,updated_at)
      VALUES(?,?,?,?,?,?,?,?,?)`)
      .run('app-2', 'request-2', 'c'.repeat(64), 'Customer', 'test@example.invalid', 'pending', 'pending', 1000, 1000);
  } finally {
    db.close();
  }
});

test('D1 update manifests enforce the two product tracks and three release channels', () => {
  const db = createDatabase();
  try {
    const insert = db.prepare(`INSERT INTO guardian_update_manifests
      (channel,track,version_code,version_name,object_key,sha256,signer_sha256,size_bytes,created_at)
      VALUES(?,?,?,?,?,?,?,?,?)`);
    insert.run('dev', 'FREE', 4014, '0.7.105-dev', 'free.apk', 'd'.repeat(64), 'e'.repeat(64), 1024, 1000);
    insert.run('beta', 'PAID', 4014, '0.7.105-beta', 'paid.apk', 'f'.repeat(64), 'a'.repeat(64), 1024, 1000);
    assert.throws(
      () => insert.run('stable', 'PREMIUM', 4014, '1.0.0', 'invalid.apk', 'b'.repeat(64), 'c'.repeat(64), 1024, 1000),
      /CHECK constraint failed/
    );
    assert.throws(
      () => insert.run('preview', 'FREE', 4015, '1.0.1', 'invalid-channel.apk', 'b'.repeat(64), 'c'.repeat(64), 1024, 1000),
      /CHECK constraint failed/
    );
  } finally {
    db.close();
  }
});
