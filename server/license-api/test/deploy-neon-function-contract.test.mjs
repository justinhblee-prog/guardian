import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const deploy = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
const workflow = await readFile(
  new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8'
);

test('production Neon deployment requires admin OTP secret, SMTP and the Android-pinned license public key', () => {
  for (const name of [
    'GUARDIAN_LICENSE_PUBLIC_KEY',
    'GUARDIAN_ADMIN_EMAIL',
    'GUARDIAN_ADMIN_AUTH_SECRET',
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ]) {
    assert.match(deploy, new RegExp(`'${name}'`), `${name} must be required before production deployment`);
  }
  for (const name of [
    'GUARDIAN_LICENSE_PUBLIC_KEY',
    'GUARDIAN_ADMIN_AUTH_SECRET',
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ]) {
    assert.match(deploy, new RegExp(`'${name}'`), `${name} must be patched into Neon Function environment`);
  }
  for (const name of [
    'GUARDIAN_ADMIN_AUTH_SECRET',
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ]) {
    assert.match(workflow, new RegExp(name), `${name} must be sourced from GitHub Actions secrets`);
  }
  assert.match(workflow, /GUARDIAN_ADMIN_EMAIL:\s*\$\{\{\s*vars\.GUARDIAN_ADMIN_EMAIL\s*\|\|\s*secrets\.GUARDIAN_ADMIN_EMAIL\s*\}\}/);
  assert.match(workflow, /secrets\.GUARDIAN_ADMIN_AUTH_SECRET/);
  assert.match(deploy, /GUARDIAN_ADMIN_AUTH_SECRET\.length\s*<\s*32/);
  assert.match(workflow, /GUARDIAN_LICENSE_PUBLIC_KEY:\s*\$\{\{\s*vars\.GUARDIAN_LICENSE_PUBLIC_KEY\s*\}\}/);
  assert.match(deploy, /form\.append\('environment', JSON\.stringify\(functionEnvironment\)\)/);
  assert.match(deploy, /current\?\.environment/);
  assert.match(deploy, /GUARDIAN_LICENSE_PUBLIC_KEY_SHA256/);
  assert.match(deploy, /licenseSigningPublicKeySha256/);
  assert.match(deploy, /Android-pinned public key/);
  assert.match(workflow, /secrets\.GUARDIAN_FILTER_SMTP_PASS\s*\|\|\s*secrets\.GUARDIAN_ADMIN_SMTP_PASS/);
});

test('production deployment verifies SMTP connectivity before patching the live Function', () => {
  assert.match(deploy, /async function verifyAdminSmtp\(values\)/);
  assert.match(deploy, /await transport\.verify\(\)/);
  assert.match(deploy, /await verifyAdminSmtp\(values\)/);
  assert.match(deploy, /refusing to deploy without working license email delivery/);
});

test('Neon partial environment patch preserves unrelated Function secrets', () => {
  assert.match(deploy, /form\.append\('zip'/);
  assert.match(deploy, /SMTP settings and the app-pinned public key are patched/);
  assert.match(deploy, /database, storage, private signing and Neon Auth secrets remain untouched/);
});
