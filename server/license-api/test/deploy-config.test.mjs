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
  assert.match(workflow, /NEON_DATABASE_URL is not configured/);
  assert.match(workflow, /NEON_DATABASE_URL does not point to the configured Neon project\/branch/);

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /process\.env\.GUARDIAN_LICENSE_PUBLIC_KEY \|\| defaultPinnedPublicKey/);
  assert.match(deployScript, /derivedPublicKey !== expectedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY must be supplied as a repository variable/);
  assert.match(deployScript, /License issuance remains disabled until HMAC and RSA signing secrets are provisioned/);
  assert.match(deployScript, /v1\/admin\/updates/);
  assert.match(deployScript, /Deployment storage capability probe/);
  assert.match(deployScript, /private APK storage upload-URL probe failed/);
  assert.match(deployScript, /process\.env\.GUARDIAN_LICENSE_API_BASE_URL \|\| apiUrlMatch/);
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL must be supplied when enabling license issuance/);
  assert.match(deployScript, /LICENSE_READY/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY must be a valid Base64 X\.509 RSA public key/);
});
