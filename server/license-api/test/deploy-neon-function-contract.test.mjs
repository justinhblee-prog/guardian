import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const deploy = await readFile(new URL('../scripts/deploy-neon-function.mjs', import.meta.url), 'utf8');
const workflow = await readFile(
  new URL('../../../.github/workflows/guardian-neon-production-deploy.yml', import.meta.url), 'utf8'
);

test('Neon Function deployment requires only deployment identity and the Android-pinned verifier key', () => {
  for (const name of [
    'NEON_API_KEY',
    'NEON_PROJECT_ID',
    'NEON_BRANCH_ID',
    'GUARDIAN_LICENSE_PUBLIC_KEY'
  ]) {
    assert.ok(deploy.includes("'" + name + "'"), name + ' must be validated before deployment');
  }
  assert.ok(deploy.includes('GUARDIAN_LICENSE_PUBLIC_KEY: values.GUARDIAN_LICENSE_PUBLIC_KEY'));
  assert.ok(deploy.includes('GUARDIAN_LICENSE_PUBLIC_KEY_SHA256'));
  assert.ok(deploy.includes('licenseSigningPublicKeySha256'));
  assert.ok(deploy.includes('Android-pinned public key'));

  // Admin OTP and SMTP secrets are bootstrapped by separate steps after the
  // code deployment. The deploy step must not require or rotate their values.
  for (const name of [
    'GUARDIAN_ADMIN_EMAIL',
    'GUARDIAN_ADMIN_AUTH_SECRET',
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS'
  ]) {
    assert.ok(!deploy.includes(name), name + ' must remain outside the function code deployment input');
  }
  assert.ok(!deploy.includes('nodemailer'));
  assert.ok(!deploy.includes('verifyAdminSmtp'));
  assert.ok(workflow.includes('GUARDIAN_LICENSE_PUBLIC_KEY: ${{ vars.GUARDIAN_LICENSE_PUBLIC_KEY }}'));
  assert.ok(workflow.includes('node scripts/deploy-neon-smtp-env.mjs'));
  assert.ok(workflow.includes('node scripts/ensure-neon-admin-auth-env.mjs'));
  assert.ok(workflow.includes('node scripts/smoke-test-smtp.mjs'));
  assert.ok(workflow.includes('secrets.GUARDIAN_ADMIN_SMTP_PASS'));
});

test('Neon Function deployment patches only the pinned public key and preserves existing secrets', () => {
  assert.ok(deploy.includes('const functionEnvironment = {'));
  assert.ok(deploy.includes('GUARDIAN_LICENSE_PUBLIC_KEY: values.GUARDIAN_LICENSE_PUBLIC_KEY'));
  assert.ok(deploy.includes("form.append('environment', JSON.stringify(functionEnvironment))"));
  assert.ok(deploy.includes('administrator OTP HMAC secret are synchronized by dedicated post-deploy'));
  assert.ok(deploy.includes("const missingEnvironment = ['GUARDIAN_LICENSE_PUBLIC_KEY']"));
});
