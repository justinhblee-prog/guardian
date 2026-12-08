import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const here = dirname(fileURLToPath(import.meta.url));

test('admin OTP bootstrap derives the admin email through the shared SMTP identity resolver', async () => {
  const script = await readFile(resolve(here, '../scripts/ensure-neon-admin-auth-env.mjs'), 'utf8');
  assert.match(script, /resolveAdminEmail\(process\.env\)/);
  const resolver = await readFile(resolve(here, '../scripts/smtp-sender.mjs'), 'utf8');
  assert.match(resolver, /GUARDIAN_ADMIN_SMTP_FROM\?\.trim\(\) \|\| env\.GUARDIAN_ADMIN_SMTP_USER\?\.trim\(\)/);
  assert.match(script, /const settings = \{ GUARDIAN_ADMIN_EMAIL: email \}/);
  assert.match(script, /GUARDIAN_ADMIN_AUTH_SECRET/);
  assert.match(script, /randomBytes\(32\)\.toString\('hex'\)/);
  assert.ok(resolver.includes(String.raw`if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email))`), 'email validation must use whitespace and dot escapes correctly');
});

test('admin OTP bootstrap preserves every existing setting while adding only missing keys', async () => {
  const script = await readFile(resolve(here, '../scripts/ensure-neon-admin-auth-env.mjs'), 'utf8');
  assert.match(script, /const requiredNames = \['GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET'\]/);
  assert.match(script, /const settings = \{ GUARDIAN_ADMIN_EMAIL: email \}/);
  assert.match(script, /if \(!existing\.has\('GUARDIAN_ADMIN_AUTH_SECRET'\)\)/);
  assert.match(script, /const settings = \{ GUARDIAN_ADMIN_EMAIL: email \}/);
  assert.match(script, /existing auth secret was preserved/);
  assert.match(script, /Generate it only when absent; never rotate an existing secret here/);
  assert.match(script, /refusing to generate or rotate the admin auth secret/);
  assert.match(script, /initialDeployments\.some\(deployment => Array\.isArray\(deployment\.environment\)\)/);
  assert.match(script, /secret value was not logged/);
  assert.doesNotMatch(script, /console\.log\([^\n]*settings\.GUARDIAN_ADMIN_AUTH_SECRET/);
  assert.doesNotMatch(script, /console\.log\([^\n]*randomBytes/);
});

test('admin OTP bootstrap uses normalized Neon metadata and verifies completed environment-only deployment', async () => {
  const script = await readFile(resolve(here, '../scripts/ensure-neon-admin-auth-env.mjs'), 'utf8');
  assert.match(script, /form\.append\('environment', JSON\.stringify\(settings\)\)/);
  assert.match(script, /function unwrapFunction\(payload\)/);
  assert.match(script, /payload\?\.data\?\.function/);
  assert.match(script, /deploymentCandidates\(details\)/);
  assert.match(script, /previousDeploymentId/);
  assert.match(script, /deployment\.status !== 'completed'/);
  assert.match(script, /Missing deployed admin auth setting/);
  assert.match(script, /deployment metadata omits environment names/);
  assert.match(script, /existing auth secret was preserved/);
});
