import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { readBoundedIntegerSetting } from '../src/license-api-runtime.mjs';

test('Neon deployment guard reads the explicit Android-pinned license key and API URL', async () => {
  const gradlePath = new URL('../../../android/app/build.gradle.kts', import.meta.url);
  const gradle = await readFile(gradlePath, 'utf8');
  const licenseKeyBlock = /val\s+guardianLicensePublicKey\s*=([\s\S]*?)(?=\nval\s+)/.exec(gradle)?.[1] ?? '';
  const apiUrlBlock = /val\s+guardianLicenseApiBaseUrl\s*=([\s\S]*?)(?=\nval\s+)/.exec(gradle)?.[1] ?? '';
  const publicKey = /\.getOrElse\("([^"]*)"\)/.exec(licenseKeyBlock)?.[1];
  const apiUrl = /\.getOrElse\("([^"]+)"\)/.exec(apiUrlBlock)?.[1];

  assert.equal(publicKey, '', 'Android must not silently embed an old license verifier key.');
  assert.ok(apiUrl, 'Android must define a default license API URL.');
  assert.ok(apiUrl.startsWith('https://'), 'Android license API URL must use HTTPS.');

  const publicKeyVariable = '  const deployWorkflow = await readFile(new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8');
  assert.ok(deployWorkflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ' + publicKeyVariable));

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /process\.env\.GUARDIAN_LICENSE_PUBLIC_KEY \|\| ''/);
  assert.match(deployScript, /'NEON_API_KEY',[\s\S]*'NEON_PROJECT_ID',[\s\S]*'NEON_BRANCH_ID'/);
  assert.doesNotMatch(deployScript.slice(deployScript.indexOf('const required = ['), deployScript.indexOf('];', deployScript.indexOf('const required = ['))), /GUARDIAN_ADMIN_TOKEN/);
  assert.match(deployScript, /const adminToken = process\.env\.GUARDIAN_ADMIN_TOKEN/);
  assert.match(deployScript, /hasCompleteManagedSecrets/);
  assert.match(deployScript, /if \(Object\.keys\(environment\)\.length\) form\.append\('environment'/);
  assert.match(deployScript, /const readinessPaths = values\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY is required when license signing is enabled/);
  assert.match(deployScript, /derivedPublicKey !== expectedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY:\s*values\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  assert.doesNotMatch(deployScript, /defaultPinnedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY must be a valid Base64 X\.509 RSA public key/);
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL !== invocationUrl/);
  assert.match(deployScript, /const lookupSecret = process\.env\.GUARDIAN_LICENSE_LOOKUP_SECRET/);
  assert.match(deployScript, /Boolean\(lookupSecret\) !== Boolean\(rawPrivateKey\)/);
  assert.ok(deployScript.includes('ready/updates'));
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.ok(neonConfig.includes("GUARDIAN_LICENSE_LOOKUP_SECRET: { value: process.env.GUARDIAN_LICENSE_LOOKUP_SECRET, required: false, onUndefined: 'skip' }"));
  assert.ok(neonConfig.includes("GUARDIAN_LICENSE_PRIVATE_KEY: { value: process.env.GUARDIAN_LICENSE_PRIVATE_KEY, required: false, onUndefined: 'skip' }"));
  assert.ok(neonConfig.includes("GUARDIAN_LICENSE_PUBLIC_KEY: { value: process.env.GUARDIAN_LICENSE_PUBLIC_KEY, required: false, onUndefined: 'skip' }"));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_PRODUCT_IDS: { value: process.env.GOOGLE_PLAY_PRODUCT_IDS, required: false, onUndefined: \'skip\' }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: { value: process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON, required: false, onUndefined: \'skip\' }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_RTDN_AUDIENCE: { value: process.env.GOOGLE_PLAY_RTDN_AUDIENCE, required: false, onUndefined: \'skip\' }'));
  assert.match(deployScript, /validateGooglePlayConfig/);
  assert.ok(deployScript.includes('ready/google-play-billing'));
  assert.match(deployScript, /GOOGLE_PLAY_SERVICE_ACCOUNT_JSON/);
  assert.ok(deployWorkflow.includes('NEON_PROJECT_ID: wispy-surf-33052072'));
  assert.ok(deployWorkflow.includes('NEON_BRANCH_ID: br-shiny-mountain-bi4ia7g2'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_NAME: guardian'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_ROLE: guardian'));
  assert.ok(deployWorkflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ${{ vars.GUARDIAN_LICENSE_PUBLIC_KEY }}'));
  assert.doesNotMatch(deployWorkflow, /secrets\.(?:GUARDIAN_ADMIN_TOKEN|GUARDIAN_LICENSE_LOOKUP_SECRET|GUARDIAN_LICENSE_PRIVATE_KEY)/);
  assert.match(deployScript, /async function applyProductionMigrations\(values\)/);
  assert.match(deployScript, /connection_uri\?/);
  assert.match(deployScript, /pooled: 'false'/);
  assert.match(deployScript, /008_perpetual_licenses\.sql/);
  assert.match(deployScript, /row\.expiry_nullable !== 'YES'/);
  assert.doesNotMatch(deployScript, /console\.log\([^)]*(?:connectionString|uri)/i);
  assert.match(deployScript, /await applyProductionMigrations\(values\)/);
  assert.match(deployScript, /NEON_DATABASE_NAME/);
  assert.match(deployScript, /NEON_DATABASE_ROLE/);
  const secretValidationIndex = deployScript.indexOf('const values = await validateSecrets()');
  const migrationIndex = deployScript.indexOf('await applyProductionMigrations(values)');
  const functionDeployIndex = deployScript.indexOf('const requested = await neonRequest');
  assert.ok(secretValidationIndex >= 0 && migrationIndex > secretValidationIndex && functionDeployIndex > migrationIndex,
    'deployment secrets and release bundle must pass before DB migrations, which must finish before Function deployment');
  const windowsMigration = await readFile(new URL('../windows/Apply-GuardianLicenseMigrations.ps1', import.meta.url), 'utf8');
  assert.ok(windowsMigration.includes("'migrations/008_perpetual_licenses.sql'"));
  assert.ok(windowsMigration.includes("column_name='expires_at'"));
  assert.ok(windowsMigration.includes("guardian-pro|YES"));
  const apiWorkflow = await readFile(new URL('../../../.github/workflows/license-api.yml', import.meta.url), 'utf8');
  assert.ok(apiWorkflow.includes('migrations/007_google_play_billing.sql'));
  assert.ok(apiWorkflow.includes('migrations/008_perpetual_licenses.sql'));
  assert.ok(deployWorkflow.includes('migrations/007_google_play_billing.sql'));
  assert.ok(deployWorkflow.includes('migrations/008_perpetual_licenses.sql'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_NAME: guardian'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_ROLE: guardian'));
  // Android purchase-product build wiring is validated by the client integration PR.
  // Keep this server-only deployment contract independent of that parallel PR.
});

test('runtime rejects malformed or unsafe operational limit settings', () => {
  assert.equal(readBoundedIntegerSetting({}, 'GUARDIAN_RATE_LIMIT_MAX', 30, 1, 10000), 30);
  assert.equal(readBoundedIntegerSetting({ LIMIT: '250' }, 'LIMIT', 30, 1, 10000), 250);
  for (const value of ['0', '-1', 'NaN', '1.5', '10001']) {
    assert.throws(
      () => readBoundedIntegerSetting({ LIMIT: value }, 'LIMIT', 30, 1, 10000),
      /LIMIT must be an integer between 1 and 10000/
    );
  }
});
 + '{{ vars.GUARDIAN_LICENSE_PUBLIC_KEY }}';
  const androidWorkflow = await readFile(new URL('../../../.github/workflows/android-apk.yml', import.meta.url), 'utf8');
  assert.ok(androidWorkflow.includes('id: live_signer'));
  assert.ok(androidWorkflow.includes('python3 scripts/verify_live_guardian_signer.py'));
  assert.ok(androidWorkflow.includes('signer_ready: ${{ steps.live_signer.outputs.ready }}'));
  assert.ok(androidWorkflow.includes('expected_fingerprint = "626af64e80f01b925122945c4cc2c1f401553c452b7d37f6fcf37fdbb4b3b9ba"'));
  assert.doesNotMatch(androidWorkflow, /GUARDIAN_LICENSE_PUBLIC_KEY: \\$\\{\\{\\s*vars\\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  const deployWorkflow = await readFile(new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8');
  assert.ok(deployWorkflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ' + publicKeyVariable));

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /process\.env\.GUARDIAN_LICENSE_PUBLIC_KEY \|\| ''/);
  assert.match(deployScript, /'NEON_API_KEY',[\s\S]*'NEON_PROJECT_ID',[\s\S]*'NEON_BRANCH_ID'/);
  assert.doesNotMatch(deployScript.slice(deployScript.indexOf('const required = ['), deployScript.indexOf('];', deployScript.indexOf('const required = ['))), /GUARDIAN_ADMIN_TOKEN/);
  assert.match(deployScript, /const adminToken = process\.env\.GUARDIAN_ADMIN_TOKEN/);
  assert.match(deployScript, /hasCompleteManagedSecrets/);
  assert.match(deployScript, /if \(Object\.keys\(environment\)\.length\) form\.append\('environment'/);
  assert.match(deployScript, /const readinessPaths = values\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY is required when license signing is enabled/);
  assert.match(deployScript, /derivedPublicKey !== expectedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY:\s*values\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  assert.doesNotMatch(deployScript, /defaultPinnedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY must be a valid Base64 X\.509 RSA public key/);
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL !== invocationUrl/);
  assert.match(deployScript, /const lookupSecret = process\.env\.GUARDIAN_LICENSE_LOOKUP_SECRET/);
  assert.match(deployScript, /Boolean\(lookupSecret\) !== Boolean\(rawPrivateKey\)/);
  assert.ok(deployScript.includes('ready/updates'));
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.ok(neonConfig.includes("GUARDIAN_LICENSE_LOOKUP_SECRET: { value: process.env.GUARDIAN_LICENSE_LOOKUP_SECRET, required: false, onUndefined: 'skip' }"));
  assert.ok(neonConfig.includes("GUARDIAN_LICENSE_PRIVATE_KEY: { value: process.env.GUARDIAN_LICENSE_PRIVATE_KEY, required: false, onUndefined: 'skip' }"));
  assert.ok(neonConfig.includes("GUARDIAN_LICENSE_PUBLIC_KEY: { value: process.env.GUARDIAN_LICENSE_PUBLIC_KEY, required: false, onUndefined: 'skip' }"));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_PRODUCT_IDS: { value: process.env.GOOGLE_PLAY_PRODUCT_IDS, required: false, onUndefined: \'skip\' }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: { value: process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON, required: false, onUndefined: \'skip\' }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_RTDN_AUDIENCE: { value: process.env.GOOGLE_PLAY_RTDN_AUDIENCE, required: false, onUndefined: \'skip\' }'));
  assert.match(deployScript, /validateGooglePlayConfig/);
  assert.ok(deployScript.includes('ready/google-play-billing'));
  assert.match(deployScript, /GOOGLE_PLAY_SERVICE_ACCOUNT_JSON/);
  assert.ok(deployWorkflow.includes('NEON_PROJECT_ID: wispy-surf-33052072'));
  assert.ok(deployWorkflow.includes('NEON_BRANCH_ID: br-shiny-mountain-bi4ia7g2'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_NAME: guardian'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_ROLE: guardian'));
  assert.ok(deployWorkflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ${{ vars.GUARDIAN_LICENSE_PUBLIC_KEY }}'));
  assert.doesNotMatch(deployWorkflow, /secrets\.(?:GUARDIAN_ADMIN_TOKEN|GUARDIAN_LICENSE_LOOKUP_SECRET|GUARDIAN_LICENSE_PRIVATE_KEY)/);
  assert.match(deployScript, /async function applyProductionMigrations\(values\)/);
  assert.match(deployScript, /connection_uri\?/);
  assert.match(deployScript, /pooled: 'false'/);
  assert.match(deployScript, /008_perpetual_licenses\.sql/);
  assert.match(deployScript, /row\.expiry_nullable !== 'YES'/);
  assert.doesNotMatch(deployScript, /console\.log\([^)]*(?:connectionString|uri)/i);
  assert.match(deployScript, /await applyProductionMigrations\(values\)/);
  assert.match(deployScript, /NEON_DATABASE_NAME/);
  assert.match(deployScript, /NEON_DATABASE_ROLE/);
  const secretValidationIndex = deployScript.indexOf('const values = await validateSecrets()');
  const migrationIndex = deployScript.indexOf('await applyProductionMigrations(values)');
  const functionDeployIndex = deployScript.indexOf('const requested = await neonRequest');
  assert.ok(secretValidationIndex >= 0 && migrationIndex > secretValidationIndex && functionDeployIndex > migrationIndex,
    'deployment secrets and release bundle must pass before DB migrations, which must finish before Function deployment');
  const windowsMigration = await readFile(new URL('../windows/Apply-GuardianLicenseMigrations.ps1', import.meta.url), 'utf8');
  assert.ok(windowsMigration.includes("'migrations/008_perpetual_licenses.sql'"));
  assert.ok(windowsMigration.includes("column_name='expires_at'"));
  assert.ok(windowsMigration.includes("guardian-pro|YES"));
  const apiWorkflow = await readFile(new URL('../../../.github/workflows/license-api.yml', import.meta.url), 'utf8');
  assert.ok(apiWorkflow.includes('migrations/007_google_play_billing.sql'));
  assert.ok(apiWorkflow.includes('migrations/008_perpetual_licenses.sql'));
  assert.ok(deployWorkflow.includes('migrations/007_google_play_billing.sql'));
  assert.ok(deployWorkflow.includes('migrations/008_perpetual_licenses.sql'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_NAME: guardian'));
  assert.ok(deployWorkflow.includes('NEON_DATABASE_ROLE: guardian'));
  // Android purchase-product build wiring is validated by the client integration PR.
  // Keep this server-only deployment contract independent of that parallel PR.
});

test('runtime rejects malformed or unsafe operational limit settings', () => {
  assert.equal(readBoundedIntegerSetting({}, 'GUARDIAN_RATE_LIMIT_MAX', 30, 1, 10000), 30);
  assert.equal(readBoundedIntegerSetting({ LIMIT: '250' }, 'LIMIT', 30, 1, 10000), 250);
  for (const value of ['0', '-1', 'NaN', '1.5', '10001']) {
    assert.throws(
      () => readBoundedIntegerSetting({ LIMIT: value }, 'LIMIT', 30, 1, 10000),
      /LIMIT must be an integer between 1 and 10000/
    );
  }
});
