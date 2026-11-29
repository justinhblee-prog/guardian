import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

test('Neon deployment guard reads the Android-pinned license key and API URL', async () => {
  const gradlePath = new URL('../../../android/app/build.gradle.kts', import.meta.url);
  const gradle = await readFile(gradlePath, 'utf8');
  // Parse each Gradle property within its own declaration block. This is
  // resilient to multiline provider chains and prevents another property's
  // getOrElse default from being mistaken for the pinned license key.
  const licenseKeyBlock = /val\s+guardianLicensePublicKey\s*=([\s\S]*?)(?=\nval\s+)/.exec(gradle)?.[1] ?? '';
  const apiUrlBlock = /val\s+guardianLicenseApiBaseUrl\s*=([\s\S]*?)(?=\nval\s+)/.exec(gradle)?.[1] ?? '';
  const publicKey = /\.getOrElse\("([^"]+)"\)/.exec(licenseKeyBlock)?.[1];
  const apiUrl = /\.getOrElse\("([^"]+)"\)/.exec(apiUrlBlock)?.[1];

  assert.ok(publicKey, 'Android must define a default license verifier public key.');
  assert.ok(publicKey.length >= 300, 'Android verifier key must be a substantial X.509 RSA key.');
  assert.ok(apiUrl, 'Android must define a default license API URL.');
  assert.ok(apiUrl.startsWith('https://'), 'Android license API URL must use HTTPS.');

  const deployScript = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
  assert.match(deployScript, /process\.env\.GUARDIAN_LICENSE_PUBLIC_KEY \|\| defaultPinnedPublicKey/);
  assert.match(deployScript, /derivedPublicKey !== expectedPublicKey/);
  assert.match(deployScript, /GUARDIAN_LICENSE_PUBLIC_KEY must be a valid Base64 X\.509 RSA public key/);
  assert.match(deployScript, /GUARDIAN_LICENSE_API_BASE_URL !== invocationUrl/);
  assert.match(deployScript, /const lookupSecret = process\.env\.GUARDIAN_LICENSE_LOOKUP_SECRET/);
  assert.match(deployScript, /Boolean\(lookupSecret\) !== Boolean\(rawPrivateKey\)/);
  assert.ok(deployScript.includes('ready/updates'));
  const neonConfig = await readFile(new URL('../neon.ts', import.meta.url), 'utf8');
  assert.ok(neonConfig.includes('GUARDIAN_LICENSE_LOOKUP_SECRET: { value: process.env.GUARDIAN_LICENSE_LOOKUP_SECRET, required: false }'));
  assert.ok(neonConfig.includes('GUARDIAN_LICENSE_PRIVATE_KEY: { value: process.env.GUARDIAN_LICENSE_PRIVATE_KEY, required: false }'));
  assert.ok(neonConfig.includes('GUARDIAN_LICENSE_PUBLIC_KEY: { value: process.env.GUARDIAN_LICENSE_PUBLIC_KEY, required: false }'));
});
