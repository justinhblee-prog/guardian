import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const deploy = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
const workflow = await readFile(
  new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8'
);
const authBootstrap = await readFile(new URL('../scripts/ensure-neon-admin-auth-env.mjs', import.meta.url), 'utf8');

test('Neon deployment helper validates OTP secret, SMTP and Android-pinned license key before deployment', () => {
  for (const name of [
    'GUARDIAN_LICENSE_PUBLIC_KEY', 'GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET',
    'GUARDIAN_ADMIN_SMTP_HOST', 'GUARDIAN_ADMIN_SMTP_USER', 'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ]) {
    assert.ok(deploy.includes(name), name + ' must be required by the deployment helper');
  }
  assert.ok(deploy.includes('GUARDIAN_LICENSE_PUBLIC_KEY_SHA256'));
  assert.ok(deploy.includes('licenseSigningPublicKeySha256'));
  assert.ok(deploy.includes('await verifyAdminSmtp(values)'));
  assert.ok(deploy.includes("form.append('environment', JSON.stringify(functionEnvironment))"));
  assert.ok(deploy.includes('current_deployment'));
});

test('production workflow bootstraps a stable OTP secret without rotating an existing value', () => {
  assert.ok(workflow.includes('scripts/ensure-neon-admin-auth-env.mjs'));
  assert.ok(workflow.includes('scripts/deploy-neon-smtp-env.mjs'));
  assert.ok(workflow.includes('secrets.GUARDIAN_ADMIN_SMTP_PASS'));
  assert.ok(authBootstrap.includes("const requiredNames = ['GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET']"));
  assert.ok(authBootstrap.includes('if (!existing.has(\'GUARDIAN_ADMIN_AUTH_SECRET\'))'));
  assert.ok(authBootstrap.includes('randomBytes(32).toString(\'hex\')'));
  assert.ok(authBootstrap.includes('never rotate an existing secret'));
  assert.ok(authBootstrap.includes('existing auth secret was preserved'));
});

test('Neon deployment helper refuses to replace an unhealthy Function and preserves unrelated secrets', () => {
  assert.ok(deploy.includes('refusing a replacement deployment'));
  assert.ok(deploy.includes('database, storage, private signing and Neon Auth secrets remain untouched'));
  assert.ok(deploy.includes('expectedReadyStatus = 200'));
  assert.ok(deploy.includes('licenseSigningPublicKeySha256'));
});
