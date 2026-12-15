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
  assert.ok(workflow.includes('workflow_dispatch:'));
  assert.doesNotMatch(workflow, /^  push:/m);
  assert.ok(workflow.includes("github.event_name == 'workflow_dispatch'"));
  assert.doesNotMatch(workflow, /github\.event_name == 'push'/);
  for (const step of [
    'Synchronize Gmail SMTP production credentials to Neon while preserving unrelated secrets',
    'Ensure production admin email OTP authentication is configured',
    'Verify Gmail SMTP authentication and send one safe test email to the sender mailbox'
  ]) {
    const section = workflow.split('- name: ' + step, 2)[1]?.split('\n      - name:', 1)[0] ?? '';
    assert.match(section, /if: github\.event_name == 'workflow_dispatch'/);
  }
  assert.match(workflow, /current_setting\('neon\.project_id', true\)/);
  assert.match(workflow, /current_setting\('neon\.branch_id', true\)/);
  assert.match(workflow, /NEON_DATABASE_URL is required to apply and verify production migrations 006 through 014/);
  assert.match(workflow, /NEON_DATABASE_URL does not point to the configured Neon project\/branch/);
  assert.match(workflow, /migrations\/007_admin_email_otp_sessions\.sql/);
  assert.match(workflow, /migrations\/008_default_license_device_cap\.sql/);
  assert.match(workflow, /migrations\/009_license_applications\.sql/);
  assert.match(workflow, /migrations\/010_lifetime_licenses\.sql/);
  assert.match(workflow, /lifetime_nullable/);
  assert.match(workflow, /migrations\/011_issued_license_key_delivery\.sql/);
  const schema = await readFile(new URL('../schema.sql', import.meta.url), 'utf8');
  assert.match(schema, /expires_at timestamptz,\s*-- NULL means lifetime/);
  assert.ok(workflow.includes("GUARDIAN_ADMIN_SMTP_FROM: 'justinhb.lee@gmail.com'"));
  assert.ok(workflow.includes("GUARDIAN_ADMIN_SMTP_USER: 'justinhb.lee@gmail.com'"));
  assert.ok(!workflow.includes('justinhb.lee2@gmail.com'));
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.match(neonConfig, /auth: true/);
  // The Android/admin UI signs in through Neon Managed Auth. The legacy
  // Guardian-owned SMTP OTP fallback is optional and is not a deployment gate.
  for (const key of [
    'GUARDIAN_ADMIN_TOKEN', 'GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET',
    'GUARDIAN_ADMIN_SMTP_HOST', 'GUARDIAN_ADMIN_SMTP_PORT', 'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER', 'GUARDIAN_ADMIN_SMTP_PASS', 'GUARDIAN_ADMIN_SMTP_FROM',
    'GUARDIAN_LICENSE_LOOKUP_SECRET', 'GUARDIAN_LICENSE_PRIVATE_KEY'
  ]) {
    assert.match(neonConfig, new RegExp(key + ': \\{ value: process\\.env\\.' + key + ', required: false, onUndefined: \'skip\' \\}'));
  }

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL/);
  assert.match(deployScript, /Omit the environment field entirely/);
  assert.doesNotMatch(deployScript, /form\.append\('environment'/);
  assert.match(deployScript, /Cannot establish the active Function readiness state/);
  assert.match(deployScript, /expectedReadyStatus = beforeReady\.status/);
  assert.match(deployScript, /database and license readiness were preserved/);
  assert.match(deployScript, /pre-existing non-ready license state was preserved/);
  assert.match(deployScript, /verifyEndpoint\('v1\/admin\/updates\?channel=dev', 401\)/);
  assert.match(deployScript, /verifyEndpoint\('v1\/updates\/dev\?versionCode=3985', 401\)/);
});
