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
  assert.match(workflow, /NEON_DATABASE_URL is not configured; no database write permission is required/);
  assert.match(workflow, /The Neon Function \/ready gate will verify production schema and signing readiness before and after deployment/);
  assert.match(workflow, /NEON_DATABASE_URL does not point to the configured Neon project\/branch/);
  assert.match(workflow, /to_regclass\('public\.guardian_update_manifests'\)/);
  assert.match(workflow, /to_regclass\('public\.guardian_admin_auth_challenges'\)/);
  assert.match(workflow, /to_regclass\('public\.guardian_admin_sessions'\)/);
  assert.match(workflow, /column_default='3'/);
  assert.match(workflow, /to_regclass\('public\.license_applications'\)/);
  assert.match(workflow, /Production schema migrations 006 through 009 verified using read-only database access/);
  assert.doesNotMatch(workflow, /psql "\$NEON_DATABASE_URL"[^\n]*-f migrations\//);
  assert.match(workflow, /migrations\/006_private_update_channels\.sql/);
  assert.match(workflow, /migrations\/007_admin_email_otp_sessions\.sql/);
  assert.match(workflow, /migrations\/008_default_license_device_cap\.sql/);
  assert.match(workflow, /migrations\/009_license_applications\.sql/);
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.match(neonConfig, /auth: true/);
  // Guardian's administrator OTP flow uses a dedicated HMAC secret and SMTP.
  // SMTP credentials may be shared with signed filter distribution; the OTP secret
  // must also remain in the deployed Function environment.
  assert.match(neonConfig, /GUARDIAN_LICENSE_PUBLIC_KEY: \{ value: process\.env\.GUARDIAN_LICENSE_PUBLIC_KEY, required: false, onUndefined: 'skip' \}/);
  for (const key of ['GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET', 'GUARDIAN_ADMIN_SMTP_HOST', 'GUARDIAN_ADMIN_SMTP_PORT', 'GUARDIAN_ADMIN_SMTP_SECURE', 'GUARDIAN_ADMIN_SMTP_USER', 'GUARDIAN_ADMIN_SMTP_PASS', 'GUARDIAN_ADMIN_SMTP_FROM']) {
    assert.match(neonConfig, new RegExp(key + ': \\{ value: process\\.env\\.' + key + ', required: false, onUndefined: \'skip\' \\}'));
  }

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY_SHA256/);
  assert.match(deployScript, /licenseSigningPublicKeySha256/);
  assert.match(workflow, /GUARDIAN_ADMIN_EMAIL: \$\{\{ vars\.GUARDIAN_ADMIN_EMAIL \|\| secrets\.GUARDIAN_ADMIN_EMAIL \}\}/);
  assert.match(workflow, /secrets\.GUARDIAN_ADMIN_AUTH_SECRET/);
  assert.match(workflow, /GUARDIAN_LICENSE_PUBLIC_KEY: \$\{\{ vars\.GUARDIAN_LICENSE_PUBLIC_KEY \}\}/);
  assert.match(deployScript, /form\.append\('environment', JSON\.stringify\(functionEnvironment\)\)/);
  assert.match(deployScript, /OTP HMAC secret, SMTP settings and the app-pinned public key are patched/);
  assert.match(deployScript, /Neon deployment completed without required environment keys/);
  assert.match(deployScript, /beforeReady\.status !== 200/);
  assert.match(deployScript, /expectedReadyStatus = 200/);
  assert.match(deployScript, /beforeReadyPayload\?\.licenseSigningPublicKeySha256 &&/);
  assert.match(deployScript, /payload\?\.licenseSigningPublicKeySha256 === values\.GUARDIAN_LICENSE_PUBLIC_KEY_SHA256/);
  assert.match(deployScript, /verifyEndpoint\(\s*'ready',\s*200/);
  assert.match(deployScript, /database readiness and Android\/server license signing key match verified/);
  assert.match(deployScript, /verifyEndpoint\('v1\/admin\/updates\?channel=dev', 401\)/);
  assert.match(deployScript, /verifyEndpoint\('v1\/updates\/dev\?versionCode=3985', 401\)/);
});
