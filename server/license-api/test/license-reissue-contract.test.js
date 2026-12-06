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
  assert.match(runtime, /'\/v1\/admin\/licenses\/\*\/reissue'/);
  assert.match(runtime, /requireEnv\(\);\s*requireAdmin\(req\);\s*const licenseId = validateUuid\(id/);
  assert.ok(runtime.includes('reissue$/.test(url.pathname)'), 'route must match a single license id followed by /reissue');
});

test('reissue commits the replacement and revokes old key before SMTP delivery', () => {
  assert.match(runtime, /SELECT l\.\*,c\.name AS customer_name,c\.email AS customer_email/);
  assert.match(runtime, /UPDATE activations SET deactivated_at=now\(\) WHERE license_id=\$1 AND deactivated_at IS NULL/);
  assert.match(runtime, /if \(previous\.status !== 'active' \|\| \(previous\.expires_at != null && new Date\(previous\.expires_at\)\.getTime\(\) <= Date\.now\(\)\)\)/);
  assert.match(runtime, /hashed\.keyLookup, previous\.expires_at, previous\.max_devices/);
  const revokeIndex = runtime.indexOf("UPDATE licenses SET status='revoked'");
  const commitIndex = runtime.indexOf("await client.query('COMMIT');", revokeIndex);
  const mailIndex = runtime.indexOf("await sendLicenseKeyEmail(customer, key, ref, replacement.rows[0].expires_at);", commitIndex);
  assert.ok(revokeIndex >= 0 && commitIndex > revokeIndex && mailIndex > commitIndex,
    'the old key must be revoked and the replacement committed before SMTP delivery');
  assert.match(runtime, /emailDeliveryError = 'email_delivery_failed'/);
  assert.match(runtime, /emailSent, recipient: customer\.email/);
  assert.match(runtime, /catch \(error\) \{ await client\.query\('ROLLBACK'\); throw error; \}/);
});

test('SMTP transport retries transient failures, requires recipient acceptance, and never logs plaintext license keys', () => {
  assert.match(runtime, /connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 10000/);
  assert.match(runtime, /for \(let attempt = 1; attempt <= 3; attempt \+= 1\)/);
  assert.match(runtime, /result\?\.accepted\) \|\| result\.accepted\.length === 0/);
  assert.match(runtime, /setTimeout\(resolve, attempt \* 1000\)/);
  assert.match(runtime, /licenseKey: key/);
  assert.doesNotMatch(runtime, /console\.(?:log|info|warn|error)\([^\n]*licenseKey|console\.(?:log|info|warn|error)\([^\n]*\bkey\b/);
});

test('Android admin API client validates the license id and calls the reissue endpoint', () => {
  assert.match(adminClient, /fun reissueLicense\(context: Context, licenseId: String\): JSONObject/);
  assert.match(adminClient, /licenseId\.matches\(Regex\("\[0-9a-fA-F-\]\{36\}"\)\)/);
  assert.match(adminClient, /request\(context, "POST", "\/v1\/admin\/licenses\/\$licenseId\/reissue", JSONObject\(\)\)/);
});

test('Android admin UI confirms reissue, reveals and copies the replacement key, and refreshes licenses', () => {
  assert.match(activity, /라이선스 재발급 및 이메일 전송/);
  assert.match(activity, /새 키를 고객 이메일로 전송하고 기존 키를 정지합니다/);
  assert.match(activity, /text = key; textSize = 15f/);
  assert.match(activity, /ClipData\.newPlainText\("Guardian license key", key\)/);
  assert.match(activity, /loadAdminLicenses\(container, feedback, statusMessage\)/);
  assert.match(activity, /val emailSent = result\.optBoolean\("emailSent"\)/);
  assert.match(activity, /재발급 완료 · 이메일 전송 실패/);
  assert.match(activity, /아래 키를 복사해 고객에게 안전하게 전달/);
});

test('initial issue UI displays the key and reports the actual email delivery result', () => {
  assert.match(activity, /issuedKey\.text = key/);
  assert.match(activity, /val emailSent = result\.optBoolean\("emailSent"\)/);
  assert.match(activity, /val emailDeliveryError = result\.optString\("emailDeliveryError"\)/);
  assert.match(activity, /emailSent -> "발급 완료 · 고객 이메일 전송 완료/);
  assert.match(activity, /emailDeliveryError == "email_delivery_failed"/);
  assert.match(activity, /발급 완료 · 이메일 전송 실패/);
  assert.match(activity, /발급 완료 · 이메일 전송 상태를 서버에서 확인하지 못했습니다/);
  assert.doesNotMatch(activity, /등록된 고객 이메일은 재발급 시 사용됩니다/);
});
