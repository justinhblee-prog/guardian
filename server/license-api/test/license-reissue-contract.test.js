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
const feedbackPolicy = await readFile(
  new URL('../../../android/app/src/main/java/com/guardian/adblock/AdminLicenseActionFeedback.kt', import.meta.url), 'utf8'
);

test('license reissue endpoint is authenticated, rate-limited, and UUID-scoped', () => {
  assert.ok(runtime.includes("'/v1/admin/licenses/*/reissue'"));
  assert.ok(runtime.includes("requireEnv(); requireAdmin(req);"));
  assert.ok(runtime.includes("validateUuid(id, '라이선스 ID')"));
  assert.ok(runtime.includes("reissue$/.test(url.pathname)"));
});

test('reissue commits the replacement and revokes old key before SMTP delivery', () => {
  assert.ok(runtime.includes('SELECT l.*,c.name AS customer_name,c.email AS customer_email'));
  assert.ok(runtime.includes('UPDATE activations SET deactivated_at=now() WHERE license_id=$1 AND deactivated_at IS NULL'));
  assert.ok(runtime.includes("previous.status !== 'active'"));
  assert.ok(runtime.includes('hashed.keyLookup, previous.expires_at, previous.max_devices'));
  const reissueIndex = runtime.indexOf('async function reissueLicense');
  const revokeIndex = runtime.indexOf("UPDATE licenses SET status='revoked'", reissueIndex);
  const commitIndex = runtime.indexOf("await client.query('COMMIT');", revokeIndex);
  const mailIndex = runtime.indexOf("await sendLicenseKeyEmail(customer, key, ref, replacement.rows[0].expires_at);", commitIndex);
  assert.ok(reissueIndex >= 0 && revokeIndex > reissueIndex && commitIndex > revokeIndex && mailIndex > commitIndex,
    'the old key must be revoked and the replacement committed before SMTP delivery');
  assert.ok(runtime.includes("emailDeliveryError = error?.status === 503 ? 'smtp_not_configured' : 'email_delivery_failed'"));
  assert.ok(runtime.includes('emailSent, recipient: customer.email'));
  assert.ok(runtime.includes("if (!committed) await client.query('ROLLBACK')"));
});

test('Android admin API client validates the license id and calls the reissue endpoint', () => {
  assert.ok(adminClient.includes('fun reissueLicense(context: Context, licenseId: String): JSONObject'));
  assert.ok(adminClient.includes('licenseId.matches(Regex("[0-9a-fA-F-]{36}"))'));
  assert.ok(adminClient.includes('request(context, "POST", "/v1/admin/licenses/$licenseId/reissue", JSONObject())'));
});

test('Android admin UI confirms reissue, reveals and copies the replacement key, and refreshes licenses', () => {
  assert.ok(activity.includes('라이선스 키 재발급'));
  assert.ok(activity.includes('새 키를 발급하고 기존 키를 즉시 정지합니다'));
  assert.ok(activity.includes('setMessage(key +'));
  assert.ok(activity.includes('ClipData.newPlainText("Guardian license key", key)'));
  assert.ok(activity.includes('loadAdminLicenses(container, feedback)'));
  assert.ok(activity.includes('val sent = result.optBoolean("emailSent", false)'));
  assert.ok(feedbackPolicy.includes('새 라이선스 발급 완료 · 이메일 발송 실패'));
  assert.ok(activity.includes('아래 키를 복사해 안전하게 전달'));
});
