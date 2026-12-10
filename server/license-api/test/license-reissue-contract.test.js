import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const runtime = await readFile(new URL('../src/license-api-runtime.mjs', import.meta.url), 'utf8');
const adminClient = await readFile(
  new URL('../../../android/app/src/main/java/com/guardian/adblock/GuardianAdminApiClient.kt', import.meta.url), 'utf8'
);
const activity = await readFile(
  new URL('../../../android/app/src/main/java/com/guardian/adblock/MainActivity.kt', import.meta.url), 'utf8'
);

test('license reissue endpoint is authenticated, rate-limited, and UUID-scoped', () => {
  assert.ok(runtime.includes("'/v1/admin/licenses/*/reissue'"));
  assert.ok(runtime.includes("const licenseId = validateUuid(id, '라이선스 ID')"));
  assert.ok(runtime.includes("/^\\/v1\\/admin\\/licenses\\/[^/]+\\/reissue$/"));
});

test('reissue revokes the previous key and commits the replacement before SMTP delivery', () => {
  assert.ok(runtime.includes('SELECT l.*,c.name AS customer_name,c.email AS customer_email'));
  assert.ok(runtime.includes("UPDATE licenses SET status='revoked',revoked_at=now() WHERE id=$1 AND status='active'"));
  assert.ok(runtime.includes('UPDATE activations SET deactivated_at=now() WHERE license_id=$1 AND deactivated_at IS NULL'));
  assert.ok(runtime.includes("if (previous.status !== 'active' || (previous.expires_at != null"));
  const revokeIndex = runtime.indexOf("UPDATE licenses SET status='revoked'");
  const commitIndex = runtime.indexOf("await client.query('COMMIT');", revokeIndex);
  const mailIndex = runtime.indexOf('await sendLicenseKeyEmail(customer, key, ref, replacement.rows[0].expires_at)', commitIndex);
  assert.ok(revokeIndex >= 0 && commitIndex > revokeIndex && mailIndex > commitIndex,
    'the old key must be revoked and the replacement committed before SMTP delivery');
  assert.ok(runtime.includes("emailDeliveryError = error?.status === 503 ? 'smtp_not_configured' : 'email_delivery_failed'"));
  assert.ok(runtime.includes('licenseKey: key, emailSent, recipient: customer.email'));
  assert.ok(runtime.includes("if (!committed) await client.query('ROLLBACK')"));
});

test('SMTP transport retries transient failures, requires recipient acceptance, and closes transport', () => {
  assert.ok(runtime.includes('connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 10000'));
  assert.ok(runtime.includes('for (let attempt = 1; attempt <= 3; attempt += 1)'));
  assert.ok(runtime.includes('if (!Array.isArray(result?.accepted) || result.accepted.length === 0)'));
  assert.ok(runtime.includes('setTimeout(resolve, attempt * 1000)'));
  assert.ok(runtime.includes("'라이선스 키: ' + licenseKey"));
  assert.ok(runtime.includes("if (typeof transport.close === 'function') transport.close()"));
  assert.doesNotMatch(runtime, /console\.(?:log|info|warn|error)\([^\n]*licenseKey|console\.(?:log|info|warn|error)\([^\n]*\bkey\b/);
});

test('Android admin API validates license ids and calls the reissue endpoint', () => {
  assert.ok(adminClient.includes('fun reissueLicense(context: Context, licenseId: String): JSONObject'));
  assert.ok(adminClient.includes('licenseId.matches(Regex("[0-9a-fA-F-]{36}"))'));
  assert.ok(adminClient.includes('"/v1/admin/licenses/$licenseId/reissue"'));
});

test('Android admin UI confirms reissue, reveals and copies the replacement key, and refreshes licenses', () => {
  for (const expected of [
    '라이선스 키 재발급',
    '새 키를 발급하고 기존 키를 즉시 정지합니다',
    'ClipData.newPlainText("Guardian license key", key)',
    'loadAdminLicenses(container, feedback)',
    'result.optBoolean("emailSent", false)',
    '새 라이선스 발급 완료 · 이메일 발송 실패',
    '아래 키를 복사해 안전하게 전달'
  ]) assert.ok(activity.includes(expected), 'missing admin UI contract: ' + expected);
});
