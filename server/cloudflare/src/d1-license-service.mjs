import {
  createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, randomUUID, scrypt as scryptCallback, timingSafeEqual
} from 'node:crypto';
import { promisify } from 'node:util';
import { activateDevice } from './d1-license-repository.mjs';
import { createEntitlementToken } from './entitlement-signer.mjs';

const scrypt = promisify(scryptCallback);
const KEY_PATTERN = /^[A-Z0-9-]{20,80}$/;
const SALT_PATTERN = /^[a-f0-9]{32}$/;
const DEVICE_PATTERN = /^[a-f0-9]{64}$/;
const PLAN_DURATIONS = Object.freeze({
  monthly_30d: 30, quarterly_90d: 90, annual_365d: 365, short_7d: 7, lifetime: 0
});

function fail(message, status = 400) {
  throw Object.assign(new Error(message), { status });
}
function statement(db, sql, values = []) {
  return db.prepare(sql).bind(...values);
}
function validatePepper(pepper) {
  if (typeof pepper !== 'string' || pepper.length < 32) {
    throw Object.assign(new Error('GUARDIAN_LICENSE_LOOKUP_SECRET must be at least 32 characters.'), { status: 503 });
  }
}
function validateDevice(device) {
  if (typeof device !== 'string' || !DEVICE_PATTERN.test(device)) fail('기기 바인딩 값이 올바르지 않습니다.');
  return device;
}
export function newCloudflareLicenseKey() {
  const raw = randomBytes(24).toString('hex').toUpperCase();
  return `GDN-${raw.match(/.{1,8}/g).join('-')}`;
}
export async function hashCloudflareLicenseKey(key, pepper, saltHex = randomBytes(16).toString('hex')) {
  validatePepper(pepper);
  if (typeof key !== 'string' || !KEY_PATTERN.test(key)) fail('라이선스 키 형식이 올바르지 않습니다.');
  if (typeof saltHex !== 'string' || !SALT_PATTERN.test(saltHex)) fail('라이선스 키 salt 형식이 올바르지 않습니다.');
  const derived = await scrypt(key, Buffer.from(saltHex, 'hex'), 64);
  return {
    saltHex,
    hashHex: Buffer.from(derived).toString('hex'),
    keyLookup: createHmac('sha256', pepper).update(key).digest('hex')
  };
}
export async function verifyCloudflareLicenseKey(key, saltHex, expectedHashHex, pepper) {
  const actualHex = await hashCloudflareLicenseKey(key, pepper, saltHex);
  const actual = Buffer.from(actualHex.hashHex, 'hex');
  const expected = Buffer.from(expectedHashHex, 'hex');
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}


function deliveryKey(secret) {
  if (typeof secret !== 'string' || secret.length < 32) {
    throw Object.assign(new Error('GUARDIAN_LICENSE_DELIVERY_SECRET must be at least 32 characters.'), { status: 503 });
  }
  return createHash('sha256').update('guardian-license-delivery:v1:').update(secret).digest();
}
function encryptLicenseKey(key, licenseId, secret) {
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', deliveryKey(secret), iv);
  cipher.setAAD(Buffer.from(`guardian-license:${licenseId}`));
  const ciphertext = Buffer.concat([cipher.update(key, 'utf8'), cipher.final()]);
  return { ciphertext: ciphertext.toString('base64'), iv: iv.toString('hex'), tag: cipher.getAuthTag().toString('hex') };
}
function decryptLicenseKey(record, secret) {
  const decipher = createDecipheriv('aes-256-gcm', deliveryKey(secret), Buffer.from(record.key_iv, 'hex'));
  decipher.setAAD(Buffer.from(`guardian-license:${record.license_id}`));
  decipher.setAuthTag(Buffer.from(record.key_tag, 'hex'));
  return Buffer.concat([decipher.update(Buffer.from(record.key_ciphertext, 'base64')), decipher.final()]).toString('utf8');
}
async function sendLicenseKeyEmail(env, recipient, key, licenseRef) {
  if (typeof env?.GUARDIAN_EMAIL_API_URL !== 'string' || !env.GUARDIAN_EMAIL_API_URL.startsWith('https://') ||
      typeof env.GUARDIAN_EMAIL_API_TOKEN !== 'string' || env.GUARDIAN_EMAIL_API_TOKEN.length < 16 ||
      typeof env.GUARDIAN_EMAIL_FROM !== 'string' || !env.GUARDIAN_EMAIL_FROM.trim()) {
    throw Object.assign(new Error('HTTPS 라이선스 이메일 설정이 구성되지 않았습니다.'), { status: 503 });
  }
  const response = await fetch(env.GUARDIAN_EMAIL_API_URL, {
    method: 'POST',
    headers: { authorization: `Bearer ${env.GUARDIAN_EMAIL_API_TOKEN}`, 'content-type': 'application/json' },
    body: JSON.stringify({
      from: env.GUARDIAN_EMAIL_FROM, to: [recipient],
      subject: '[Guardian] 프리미엄 라이선스 발급 안내',
      text: `Guardian 프리미엄 라이선스가 발급되었습니다.\\n라이선스 참조: ${licenseRef}\\n라이선스 키: ${key}\\n앱의 프리미엄 활성화 화면에 입력해 주세요.`
    })
  });
  if (!response.ok) throw Object.assign(new Error('라이선스 이메일 발송에 실패했습니다.'), { status: 503 });
}
export async function resendD1LicenseEmail(db, licenseId, env, now = Date.now()) {
  const result = await db.prepare(`
    SELECT d.license_id,d.recipient_email,d.key_ciphertext,d.key_iv,d.key_tag,l.license_ref,l.status
      FROM license_key_deliveries d JOIN licenses l ON l.id=d.license_id
     WHERE d.license_id=? LIMIT 1
  `).bind(licenseId).all();
  const record = result.results?.[0];
  if (!record || record.status !== 'active') fail('전송 가능한 활성 라이선스를 찾을 수 없습니다.', 404);
  const key = decryptLicenseKey(record, env?.GUARDIAN_LICENSE_DELIVERY_SECRET);
  await db.prepare(`UPDATE license_key_deliveries SET send_attempts=send_attempts+1,send_status='pending',updated_at=? WHERE license_id=?`)
    .bind(now, licenseId).run();
  try {
    await sendLicenseKeyEmail(env, record.recipient_email, key, record.license_ref);
    await db.batch([
      statement(db, `UPDATE license_key_deliveries SET send_status='sent',last_sent_at=?,updated_at=? WHERE license_id=?`, [now, now, licenseId]),
      statement(db, `INSERT INTO license_events(license_id,event_type,actor,metadata,created_at) VALUES(?,'email_sent','admin',?,?)`,
        [licenseId, JSON.stringify({ recipient: record.recipient_email }), now])
    ]);
    return { sent: true, recipient: record.recipient_email };
  } catch (error) {
    await db.prepare(`UPDATE license_key_deliveries SET send_status='failed',updated_at=? WHERE license_id=?`)
      .bind(now, licenseId).run();
    throw error;
  }
}

function validateIssueInput(body) {
  const planCode = typeof body.planCode === 'string' ? body.planCode : 'custom';
  const expectedDays = PLAN_DURATIONS[planCode];
  const lifetime = planCode === 'lifetime';
  const days = Number.isInteger(body.validDays) ? body.validDays : 365;
  const maxDevices = Number.isInteger(body.maxDevices) ? body.maxDevices : 3;
  if (!['custom', ...Object.keys(PLAN_DURATIONS)].includes(planCode) ||
      (lifetime ? days !== 0 : ((expectedDays !== undefined && days !== expectedDays) || days < 1 || days > 36500)) ||
      maxDevices < 1 || maxDevices > 20) {
    fail('기기 수 또는 유효 기간 설정이 올바르지 않습니다.');
  }
  let customer = null;
  if (body.customer !== undefined && body.customer !== null) {
    const name = typeof body.customer.name === 'string' ? body.customer.name.trim() : '';
    const email = typeof body.customer.email === 'string' ? body.customer.email.trim().toLowerCase() : '';
    const orderRef = typeof body.customer.orderRef === 'string' ? body.customer.orderRef.trim() : '';
    if (!name || name.length > 120 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ||
        email.length > 254 || orderRef.length > 120 || /[\r\n\0]/.test(name + email + orderRef)) {
      fail('고객명, 올바른 이메일, 주문번호를 확인하세요.');
    }
    customer = { id: randomUUID(), name, email, orderRef: orderRef || null };
  }
  return { planCode, days, maxDevices, customer };
}

export async function issueD1License(db, body, env, now = Date.now()) {
  validatePepper(env?.GUARDIAN_LICENSE_LOOKUP_SECRET);
  if (!db || typeof db.batch !== 'function' || typeof db.prepare !== 'function') {
    throw Object.assign(new Error('D1 database binding is unavailable.'), { status: 503 });
  }
  const { planCode, days, maxDevices, customer } = validateIssueInput(body);
  const key = newCloudflareLicenseKey();
  const hashed = await hashCloudflareLicenseKey(key, env.GUARDIAN_LICENSE_LOOKUP_SECRET);
  const id = randomUUID();
  const licenseRef = randomUUID();
  const expiresAt = planCode === 'lifetime' ? null : now + days * 86400000;
  const statements = [];
  if (customer) {
    statements.push(statement(db, `
      INSERT INTO customers(id,name,email,created_at,updated_at)
      VALUES(?,?,?,?,?)
      ON CONFLICT DO NOTHING
    `, [customer.id, customer.name, customer.email, now, now]));
    statements.push(statement(db, `
      UPDATE customers SET name=?,updated_at=?
       WHERE lower(email)=lower(?)
    `, [customer.name, now, customer.email]));
  }
  statements.push(statement(db, `
    INSERT INTO licenses
      (id,license_ref,product_id,customer_id,order_ref,key_salt,key_hash,key_lookup,status,expires_at,max_devices,created_at)
    SELECT ?,?,p.id,(SELECT id FROM customers WHERE lower(email)=lower(?)), ?,?,?,?,'active',?,?,?
      FROM products p WHERE p.code='guardian-pro' AND p.active=1
  `, [id, licenseRef, customer?.email || null, customer?.orderRef || null,
    hashed.saltHex, hashed.hashHex, hashed.keyLookup, expiresAt, maxDevices, now]));
  if (customer) {
    const encrypted = encryptLicenseKey(key, id, env?.GUARDIAN_LICENSE_DELIVERY_SECRET);
    statements.push(statement(db, `
      INSERT INTO license_key_deliveries
        (license_id,recipient_email,key_ciphertext,key_iv,key_tag,send_status,created_at,updated_at)
      SELECT ?,?,?,?,?, 'pending',?,? WHERE EXISTS(SELECT 1 FROM licenses WHERE id=?)
    `, [id, customer.email, encrypted.ciphertext, encrypted.iv, encrypted.tag, now, now, id]));
  }
  statements.push(statement(db, `
    INSERT INTO license_events(license_id,event_type,actor,metadata,created_at)
    SELECT ?,'issued','admin',?,? WHERE EXISTS(SELECT 1 FROM licenses WHERE id=?)
  `, [id, JSON.stringify({ planCode, days, maxDevices, customerLinked: Boolean(customer) }), now, id]));
  const result = await db.batch(statements);
  const insertResult = result[statements.length - (customer ? 2 : 1)];
  if (Number(insertResult?.meta?.changes || 0) !== 1) {
    throw Object.assign(new Error('활성 Guardian Pro 제품을 찾을 수 없습니다.'), { status: 409 });
  }
  return {
    license: { id, licenseRef, status: 'active', expiresAt, maxDevices, createdAt: now },
    licenseKey: key,
    customer: customer ? { name: customer.name, email: customer.email } : null
  };
}

export async function activateD1License(db, body, env, now = Date.now()) {
  validatePepper(env?.GUARDIAN_LICENSE_LOOKUP_SECRET);
  const deviceBinding = validateDevice(body?.deviceBinding);
  if (typeof body?.licenseKey !== 'string') fail('라이선스 키가 필요합니다.');
  const appVersion = typeof body.appVersion === 'string' ? body.appVersion.slice(0, 40) : '';
  const lookup = createHmac('sha256', env.GUARDIAN_LICENSE_LOOKUP_SECRET).update(body.licenseKey).digest('hex');
  const result = await db.prepare(`
    SELECT l.id,l.license_ref,l.key_salt,l.key_hash,l.expires_at,l.status,p.active AS product_active
      FROM licenses l JOIN products p ON p.id=l.product_id
     WHERE l.key_lookup=? LIMIT 1
  `).bind(lookup).all();
  const license = result?.results?.[0];
  if (!license || license.status !== 'active' || Number(license.product_active) !== 1 ||
      (license.expires_at !== null && license.expires_at <= now) ||
      !(await verifyCloudflareLicenseKey(body.licenseKey, license.key_salt, license.key_hash, env.GUARDIAN_LICENSE_LOOKUP_SECRET))) {
    fail('라이선스 키를 찾을 수 없거나 만료·정지되었습니다.', 403);
  }
  const token = await createEntitlementToken({
    licenseRef: license.license_ref, deviceBinding, expiresAt: license.expires_at === null
      ? null : new Date(license.expires_at).toISOString(),
    privateKeyPkcs8B64: env.GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64, now
  });
  const activated = await activateDevice(db, {
    keyLookup: lookup, deviceBinding, appVersion, now
  });
  if (!activated.ok) {
    const status = activated.reason === 'device_limit' ? 409 : 403;
    fail(activated.reason === 'device_limit' ? '허용된 활성화 기기 수를 초과했습니다.' : '라이선스를 활성화할 수 없습니다.', status);
  }
  return { ...token, licenseStatus: 'pro', licenseRef: license.license_ref };
}

export async function refreshD1License(db, body, env, now = Date.now()) {
  const deviceBinding = validateDevice(body?.deviceBinding);
  if (typeof body?.licenseRef !== 'string' || !/^[a-zA-Z0-9._-]{8,128}$/.test(body.licenseRef)) {
    fail('라이선스 참조 값이 올바르지 않습니다.');
  }
  const results = await db.batch([
    statement(db, `
      SELECT l.id,l.license_ref,l.expires_at,l.status,a.device_binding
        FROM licenses l JOIN activations a ON a.license_id=l.id
        JOIN products p ON p.id=l.product_id
       WHERE l.license_ref=? AND a.device_binding=? AND a.deactivated_at IS NULL
         AND l.status='active' AND p.active=1 AND (l.expires_at IS NULL OR l.expires_at>?)
       LIMIT 1
    `, [body.licenseRef, deviceBinding, now]),
    statement(db, `
      UPDATE activations SET last_seen_at=?
       WHERE device_binding=? AND deactivated_at IS NULL
         AND license_id=(SELECT id FROM licenses WHERE license_ref=? AND status='active'
           AND (expires_at IS NULL OR expires_at>?)
           AND EXISTS(SELECT 1 FROM products p WHERE p.id=licenses.product_id AND p.active=1))
    `, [now, deviceBinding, body.licenseRef, now])
  ]);
  const license = results?.[0]?.results?.[0];
  if (!license || Number(results?.[1]?.meta?.changes || 0) !== 1) fail('활성 라이선스를 찾을 수 없습니다.', 403);
  const token = await createEntitlementToken({
    licenseRef: license.license_ref, deviceBinding,
    expiresAt: license.expires_at === null ? null : new Date(license.expires_at).toISOString(),
    privateKeyPkcs8B64: env.GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64, now
  });
  return { ...token, licenseStatus: 'pro', licenseRef: license.license_ref };
}

export async function deactivateD1License(db, body, now = Date.now()) {
  if (typeof body?.licenseRef !== 'string' || !/^[a-zA-Z0-9._-]{8,128}$/.test(body.licenseRef)) {
    fail('라이선스 참조 값이 올바르지 않습니다.');
  }
  const deviceBinding = validateDevice(body.deviceBinding);
  const results = await db.batch([
    statement(db, 'SELECT id FROM licenses WHERE license_ref=? LIMIT 1', [body.licenseRef]),
    statement(db, `
      UPDATE activations SET deactivated_at=?,last_seen_at=?
       WHERE license_id=(SELECT id FROM licenses WHERE license_ref=?)
         AND device_binding=? AND deactivated_at IS NULL
    `, [now, now, body.licenseRef, deviceBinding]),
    statement(db, `
      INSERT INTO license_events(license_id,event_type,actor,metadata,created_at)
      SELECT id,'deactivated','device','{}',? FROM licenses WHERE license_ref=?
        AND EXISTS(SELECT 1 FROM activations WHERE license_id=licenses.id AND device_binding=? AND deactivated_at=?)
    `, [now, body.licenseRef, deviceBinding, now])
  ]);
  if (!results?.[0]?.results?.length) return { deactivated: 0 };
  return { deactivated: Number(results?.[1]?.meta?.changes || 0) };
}

export async function revokeD1License(db, licenseId, now = Date.now()) {
  if (typeof licenseId !== 'string' || !/^[0-9a-f-]{36}$/i.test(licenseId)) fail('라이선스 ID 형식이 올바르지 않습니다.');
  const result = await db.batch([
    statement(db, "UPDATE licenses SET status='revoked',revoked_at=? WHERE id=? AND status<>'revoked'", [now, licenseId]),
    statement(db, 'UPDATE activations SET deactivated_at=? WHERE license_id=? AND deactivated_at IS NULL', [now, licenseId]),
    statement(db, "INSERT INTO license_events(license_id,event_type,actor,metadata,created_at) SELECT ?,'revoked','admin','{}',? WHERE EXISTS(SELECT 1 FROM licenses WHERE id=? AND status='revoked' AND revoked_at=?)", [licenseId, now, licenseId, now])
  ]);
  return { revoked: Number(result?.[0]?.meta?.changes || 0) === 1 };
}

export async function listD1Licenses(db) {
  const result = await db.prepare(`
    SELECT l.id,l.license_ref,l.status,l.expires_at,l.max_devices,l.created_at,
           c.name AS customer_name,c.email AS customer_email,
           (SELECT count(*) FROM activations a WHERE a.license_id=l.id AND a.deactivated_at IS NULL) AS active_devices,
           d.send_status AS email_status,d.last_sent_at AS email_last_sent_at
      FROM licenses l LEFT JOIN customers c ON c.id=l.customer_id
      LEFT JOIN license_key_deliveries d ON d.license_id=l.id
     ORDER BY l.created_at DESC LIMIT 200
  `).all();
  return { licenses: result.results || [] };
}
