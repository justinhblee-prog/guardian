import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

test('Neon deployment guard consumes the same build-time key and API URL as Android release', async () => {
  const gradlePath = new URL('../../../android/app/build.gradle.kts', import.meta.url);
  const gradle = await readFile(gradlePath, 'utf8');
  assert.match(gradle, /providers\.environmentVariable\("GUARDIAN_LICENSE_PUBLIC_KEY"\)/);
  assert.match(gradle, /providers\.environmentVariable\("GUARDIAN_LICENSE_API_BASE_URL"\)/);
  assert.match(gradle, /getOrElse\("https:\/\/br-shiny-mountain-bi4ia7g2-guardianapi\.compute\.c-5\.ap-southeast-1\.aws\.neon\.tech"\)/);

  const workflow = await readFile(new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8');
  assert.match(workflow, /current_setting\('neon\.project_id', true\)/);
  assert.match(workflow, /current_setting\('neon\.branch_id', true\)/);
  assert.match(workflow, /NEON_DATABASE_URL is required to apply and verify production migrations 006 through 011/);
  assert.match(workflow, /NEON_DATABASE_URL does not point to the configured Neon project\/branch/);
  assert.match(workflow, /migrations\/007_admin_email_otp_sessions\.sql/);
  assert.match(workflow, /migrations\/008_default_license_device_cap\.sql/);
  assert.match(workflow, /migrations\/009_license_applications\.sql/);
  assert.match(workflow, /migrations\/011_issued_license_key_delivery\.sql/);
  assert.ok(workflow.includes("GUARDIAN_ADMIN_SMTP_FROM: 'justinhb.lee@gmail.com'"));
  assert.ok(workflow.includes("GUARDIAN_ADMIN_SMTP_USER: 'justinhb.lee@gmail.com'"));
  assert.ok(!workflow.includes('justinhb.lee2@gmail.com'));
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.match(neonConfig, /auth: true/);
  // The Android/admin UI signs in through Neon Managed Auth. The legacy
  // Guardian-owned SMTP OTP fallback is optional and is not a deployment gate.
  for (const key of ['GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET', 'GUARDIAN_ADMIN_SMTP_HOST', 'GUARDIAN_ADMIN_SMTP_USER', 'GUARDIAN_ADMIN_SMTP_PASS', 'GUARDIAN_ADMIN_SMTP_FROM']) {
    assert.ok(neonConfig.includes(key + ': { value: process.env.' + key + ', required: false'), key + ' must remain an optional Neon environment setting');
  }

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL/);
  assert.match(deployScript, /form\\.append\\('environment', JSON\\.stringify\\(functionEnvironment\\)\\)/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY: values\\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  assert.doesNotMatch(deployScript, /GUARDIAN_ADMIN_AUTH_SECRET|GUARDIAN_ADMIN_SMTP_PASS/);
  assert.match(deployScript, /beforeReady\\.status !== 200 \\|\\| beforeReadyPayload\\?\\.ok !== true/);
  assert.match(deployScript, /const expectedReadyStatus = 200/);
  assert.match(deployScript, /The active Neon Function is not ready/);
  assert.match(deployScript, /database readiness and Android\\/server license signing key match verified/);
  assert.match(deployScript, /verifyEndpoint\('v1\/admin\/updates\?channel=dev', 401\)/);
  assert.match(deployScript, /verifyEndpoint\('v1\/updates\/dev\?versionCode=3985', 401\)/);
});
