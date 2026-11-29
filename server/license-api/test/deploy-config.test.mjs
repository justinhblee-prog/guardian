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

  const publicKeyVariable = '$' + '{{ vars.GUARDIAN_LICENSE_PUBLIC_KEY }}';
  const androidWorkflow = await readFile(new URL('../../../.github/workflows/android-apk.yml', import.meta.url), 'utf8');
  assert.ok(androidWorkflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ' + publicKeyVariable));
  assert.ok(androidWorkflow.includes('expected_fingerprint = "626af64e80f01b925122945c4cc2c1f401553c452b7d37f6fcf37fdbb4b3b9ba"'));
  const deployWorkflow = await readFile(new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8');
  assert.ok(deployWorkflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ' + publicKeyVariable));

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /process\.env\.GUARDIAN_LICENSE_PUBLIC_KEY \|\| ''/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY is required when license signing is enabled/);
  assert.match(deployScript, /derivedPublicKey !== expectedPublicKey/);
  assert.match(deployScript, /environment\.GUARDIAN_LICENSE_PUBLIC_KEY = values\.GUARDIAN_LICENSE_PUBLIC_KEY/);
  assert.doesNotMatch(deployScript, /defaultPinnedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY must be a valid Base64 X\.509 RSA public key/);
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL !== invocationUrl/);
  assert.match(deployScript, /const lookupSecret = process\.env\.GUARDIAN_LICENSE_LOOKUP_SECRET/);
  assert.match(deployScript, /Boolean\(lookupSecret\) !== Boolean\(rawPrivateKey\)/);
  assert.ok(deployScript.includes('ready/updates'));
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.ok(neonConfig.includes('GUARDIAN_LICENSE_LOOKUP_SECRET: { value: process.env.GUARDIAN_LICENSE_LOOKUP_SECRET, required: false }'));
  assert.ok(neonConfig.includes('GUARDIAN_LICENSE_PRIVATE_KEY: { value: process.env.GUARDIAN_LICENSE_PRIVATE_KEY, required: false }'));
  assert.ok(neonConfig.includes('GUARDIAN_LICENSE_PUBLIC_KEY: { value: process.env.GUARDIAN_LICENSE_PUBLIC_KEY, required: false }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_PRODUCT_IDS: { value: process.env.GOOGLE_PLAY_PRODUCT_IDS, required: false, onUndefined: \'skip\' }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: { value: process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON, required: false, onUndefined: \'skip\' }'));
  assert.ok(neonConfig.includes('GOOGLE_PLAY_RTDN_AUDIENCE: { value: process.env.GOOGLE_PLAY_RTDN_AUDIENCE, required: false, onUndefined: \'skip\' }'));
  assert.match(deployScript, /validateGooglePlayConfig/);
  assert.match(deployScript, /ready\\/google-play-billing/);
  assert.match(deployScript, /GOOGLE_PLAY_SERVICE_ACCOUNT_JSON/);
  assert.match(deployWorkflow, /GOOGLE_PLAY_PRODUCT_IDS: \\$\\{\\{ vars\\.GOOGLE_PLAY_PRODUCT_IDS \\}\\}/);
  assert.match(deployWorkflow, /GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: \\$\\{\\{ secrets\\.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON \\}\\}/);
  const androidBuildWorkflow = await readFile(new URL('../../../.github/workflows/android-apk.yml', import.meta.url), 'utf8');
  const productionBuildWorkflow = await readFile(new URL('../../../.github/workflows/android-production-release.yml', import.meta.url), 'utf8');
  assert.match(androidBuildWorkflow, /GUARDIAN_PLAY_PRODUCT_IDS: \\$\\{\\{ vars\\.GUARDIAN_PLAY_PRODUCT_IDS \\}\\}/);
  assert.match(productionBuildWorkflow, /GUARDIAN_PLAY_PRODUCT_IDS: \\$\\{\\{ vars\\.GUARDIAN_PLAY_PRODUCT_IDS \\}\\}/);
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
