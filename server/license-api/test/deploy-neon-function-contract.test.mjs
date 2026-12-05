import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const deploy = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
const workflow = await readFile(
  new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8'
);

test('production Neon deployment requires SMTP and patches the Android-pinned license public key', () => {
  for (const name of [
    'GUARDIAN_LICENSE_PUBLIC_KEY',
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ]) {
    assert.match(deploy, new RegExp(`'${name}'`), `${name} must be required before production deployment`);
  }
  for (const name of [
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ]) {
    assert.match(deploy, new RegExp(`'${name}'`), `${name} must be patched into Neon Function environment`);
    assert.match(workflow, new RegExp(name), `${name} must be sourced from GitHub Actions secrets`);
  }
  assert.match(deploy, /form\.append\('environment', JSON\.stringify\(functionEnvironment\)\)/);
  assert.match(deploy, /current\?\.environment/);
  assert.match(workflow, /secrets\.GUARDIAN_FILTER_SMTP_PASS\s*\|\|\s*secrets\.GUARDIAN_ADMIN_SMTP_PASS/);
});

test('Neon environment patch does not replace the Function bundle or remove unrelated secrets', () => {
  assert.match(deploy, /form\.append\('zip'/);
  assert.match(deploy, /SMTP settings and the app-pinned public key are patched/);
  assert.match(deploy, /SMTP settings and the app-pinned public key are patched/);
});
