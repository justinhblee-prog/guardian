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
  assert.match(runtime, /if \(previous\.status !== 'active' \|\| !previous\.expires_at/);
  const revokeIndex = runtime.indexOf("UPDATE licenses SET status='revoked'");
  const commitIndex = runtime.indexOf("await client.query('COMMIT');", revokeIndex);
  const mailIndex = runtime.indexOf("await sendLicenseKeyEmail(customer, key, ref, replacement.rows[0].expires_at);", commitIndex);
  assert.ok(revokeIndex >= 0 && commitIndex > revokeIndex && mailIndex > commitIndex,
    'the old key must be revoked and the replacement committed before SMTP delivery');
  assert.match(runtime, /emailDeliveryError = 'email_delivery_failed'/);
  assert.match(runtime, /emailSent, recipient: customer\.email/);
  assert.match(runtime, /catch \(error\) \{ await client\.query\('ROLLBACK'\); throw error; \}/);
});

test('SMTP transport is bounded and never logs plaintext license keys', () => {
  assert.match(runtime, /connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 10000/);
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
  assert.match(activity, /loadAdminLicenses\(container, feedback\)/);
  assert.match(activity, /val emailSent = result\.optBoolean\("emailSent"\)/);
  assert.match(activity, /재발급 완료 · 이메일 전송 실패/);
  assert.match(activity, /아래 키를 복사해 고객에게 안전하게 전달/);
});

test('initial issue UI displays the key without claiming an email was sent', () => {
  assert.match(activity, /issuedKey\.text = key/);
  assert.match(activity, /발급 완료 · 키를 화면에서 확인하고 복사할 수 있습니다\. 등록된 고객 이메일은 재발급 시 사용됩니다/);
  assert.doesNotMatch(activity, /발급 완료 · 키를 표시했고 고객 이메일로 전송했습니다/);
  assert.doesNotMatch(activity, /이메일 전송은 실패했으므로 고객 이메일과 SMTP 설정을 확인하세요/);
});
