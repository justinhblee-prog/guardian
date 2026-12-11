const DEVICE_BINDING_PATTERN = /^[a-fA-F0-9]{64}$/;

function validateInput({ keyLookup, deviceBinding, appVersion, now }) {
  if (typeof keyLookup !== 'string' || !/^[a-f0-9]{64}$/.test(keyLookup)) {
    throw Object.assign(new Error('라이선스 조회 키가 올바르지 않습니다.'), { status: 400 });
  }
  if (typeof deviceBinding !== 'string' || !DEVICE_BINDING_PATTERN.test(deviceBinding)) {
    throw Object.assign(new Error('기기 바인딩 값이 올바르지 않습니다.'), { status: 400 });
  }
  if (typeof appVersion !== 'string' || appVersion.length > 64) {
    throw Object.assign(new Error('앱 버전 값이 올바르지 않습니다.'), { status: 400 });
  }
  if (!Number.isSafeInteger(now) || now < 0) {
    throw new TypeError('now must be a non-negative UTC epoch millisecond value');
  }
}

function statement(db, sql, values) {
  return db.prepare(sql).bind(...values);
}

/**
 * Atomically activate a device using a single D1 batch transaction.
 *
 * The conditional INSERT checks status, expiry and active-device capacity in
 * the same SQLite write statement. The preceding UPDATE only reactivates the
 * same previously-deactivated device when a slot is available. A UNIQUE
 * (license_id, device_binding) constraint makes retries idempotent.
 */
export async function activateDevice(db, input) {
  validateInput(input);
  if (!db || typeof db.prepare !== 'function' || typeof db.batch !== 'function') {
    throw Object.assign(new Error('D1 database binding is unavailable.'), { status: 503 });
  }

  const keyLookup = input.keyLookup;
  const deviceBinding = input.deviceBinding.toLowerCase();
  const appVersion = input.appVersion;
  const now = input.now;

  const reactivate = statement(db, `
    UPDATE activations
       SET deactivated_at=NULL, last_seen_at=?, app_version=?
     WHERE license_id=(SELECT id FROM licenses WHERE key_lookup=?)
       AND device_binding=? AND deactivated_at IS NOT NULL
       AND EXISTS (
         SELECT 1 FROM licenses l
          WHERE l.key_lookup=? AND l.status='active'
            AND (l.expires_at IS NULL OR l.expires_at>?)
            AND (SELECT count(*) FROM activations a
                  WHERE a.license_id=l.id AND a.deactivated_at IS NULL) < l.max_devices
       )
  `, [now, appVersion, keyLookup, deviceBinding, keyLookup, now]);

  const insert = statement(db, `
    INSERT INTO activations
      (id, license_id, device_binding, app_version, activated_at, last_seen_at)
    SELECT lower(hex(randomblob(16))), l.id, ?, ?, ?, ?
      FROM licenses l
     WHERE l.key_lookup=? AND l.status='active'
       AND (l.expires_at IS NULL OR l.expires_at>?)
       AND (
         EXISTS (SELECT 1 FROM activations existing
                  WHERE existing.license_id=l.id AND existing.device_binding=?
                    AND existing.deactivated_at IS NULL)
         OR (SELECT count(*) FROM activations a
              WHERE a.license_id=l.id AND a.deactivated_at IS NULL) < l.max_devices
       )
    ON CONFLICT(license_id, device_binding) DO UPDATE
      SET last_seen_at=excluded.last_seen_at, app_version=excluded.app_version
      WHERE activations.deactivated_at IS NULL
  `, [deviceBinding, appVersion, now, now, keyLookup, now, deviceBinding]);

  const readState = statement(db, `
    SELECT l.id AS license_id, l.status, l.expires_at, l.max_devices,
           a.id AS activation_id, a.device_binding, a.activated_at, a.last_seen_at,
           (SELECT count(*) FROM activations active
             WHERE active.license_id=l.id AND active.deactivated_at IS NULL) AS active_devices
      FROM licenses l
      LEFT JOIN activations a
        ON a.license_id=l.id AND a.device_binding=?
     WHERE l.key_lookup=?
     LIMIT 1
  `, [deviceBinding, keyLookup]);

  const results = await db.batch([reactivate, insert, readState]);
  const state = results?.[2]?.results?.[0] || null;
  if (!state) return { ok: false, reason: 'not_found' };
  if (state.status !== 'active') return { ok: false, reason: 'inactive' };
  if (state.expires_at !== null && state.expires_at <= now) {
    return { ok: false, reason: 'expired' };
  }
  if (!state.activation_id || state.device_binding !== deviceBinding) {
    return {
      ok: false,
      reason: Number(state.active_devices) >= Number(state.max_devices) ? 'device_limit' : 'activation_denied'
    };
  }
  return {
    ok: true,
    licenseId: state.license_id,
    activationId: state.activation_id,
    deviceBinding: state.device_binding,
    activatedAt: state.activated_at,
    lastSeenAt: state.last_seen_at,
    activeDevices: Number(state.active_devices),
    maxDevices: Number(state.max_devices)
  };
}

export async function deactivateDevice(db, { licenseId, deviceBinding, now }) {
  if (typeof licenseId !== 'string' || !licenseId ||
      typeof deviceBinding !== 'string' || !DEVICE_BINDING_PATTERN.test(deviceBinding) ||
      !Number.isSafeInteger(now) || now < 0) {
    throw Object.assign(new Error('기기 비활성화 요청이 올바르지 않습니다.'), { status: 400 });
  }
  const result = await db.prepare(`
    UPDATE activations SET deactivated_at=?, last_seen_at=?
     WHERE license_id=? AND device_binding=? AND deactivated_at IS NULL
  `).bind(now, now, licenseId, deviceBinding.toLowerCase()).run();
  return { deactivated: Number(result?.meta?.changes || 0) === 1 };
}
