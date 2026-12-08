import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const here = dirname(fileURLToPath(import.meta.url));
const scriptPath = resolve(here, '../scripts/deploy-neon-smtp-env.mjs');

test('SMTP deployment skips without a GitHub app-password secret', () => {
  const result = spawnSync(process.execPath, [scriptPath], {
    cwd: dirname(scriptPath),
    encoding: 'utf8',
    env: { PATH: process.env.PATH || '' }
  });
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /SMTP secret is not configured.*skipped safely/);
  assert.doesNotMatch(result.stdout + result.stderr, /NEON_API_KEY|GUARDIAN_ADMIN_SMTP_PASS/);
});

test('SMTP deployment normalizes the Gmail credential, patches six SMTP keys plus a format marker, and verifies readiness', async () => {
  const source = await readFile(scriptPath, 'utf8');
  for (const name of [
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM',
    'GUARDIAN_ADMIN_SMTP_NORMALIZATION_VERSION'
  ]) assert.ok(source.includes(name), `missing SMTP setting ${name}`);

  assert.match(source, /const password = must\('GUARDIAN_ADMIN_SMTP_PASS'\)\.replace\(\/\\s\+\/g, ''\)/);
  assert.match(source, /password\.length !== 16/);
  assert.match(source, /form\.append\('environment', JSON\.stringify\(settings\)\)/);
  assert.match(source, /function unwrapFunction\(payload\)/);
  assert.match(source, /payload\?\.data\?\.function/);
  assert.match(source, /new URL\('ready', baseUrl\)/);
  assert.doesNotMatch(source, /form\.append\('zip'/);
  assert.doesNotMatch(source, /console\.log\([^\n]*password/i);
});

test('SMTP deployment prefers the explicit production API URL and keeps Neon metadata fallback', async () => {
  const source = await readFile(scriptPath, 'utf8');
  assert.match(source, /process\.env\.GUARDIAN_LICENSE_API_BASE_URL\s*\|\|\s*info\.invocation_url/);
  assert.match(source, /GUARDIAN_LICENSE_API_BASE_URL/);
});

test('SMTP deployment always synchronizes GitHub credentials for the configured production mailbox', async () => {
  const source = await readFile(scriptPath, 'utf8');
  assert.match(source, /Neon metadata exposes environment variable names, not their values/);
  assert.match(source, /Synchronizing SMTP settings from the GitHub production environment to Neon/);
  assert.ok(source.includes("GUARDIAN_ADMIN_SMTP_USER: 'justinhb.lee@gmail.com'"));
  assert.ok(source.includes("GUARDIAN_ADMIN_SMTP_FROM: 'justinhb.lee@gmail.com'"));
  assert.ok(!source.includes('justinhb.lee2@gmail.com'));
  assert.doesNotMatch(source, /const alreadyConfigured/);
  assert.doesNotMatch(source, /All SMTP settings and the credential-format marker are already present/);
});

test('SMTP deployment detects a completed config-only deployment when POST omits its ID', async () => {
  const source = await readFile(scriptPath, 'utf8');
  assert.match(source, /previousDeploymentId\s*=\s*info\.current_deployment\?\.id \?\? info\.active_deployment\?\.id/);
  assert.match(source, /accepted\.deployment\?\.id/);
  assert.match(source, /String\(currentId\)\s*!==\s*String\(previousDeploymentId\)/);
  assert.match(source, /const candidates = deploymentCandidates\(details\)/);
  assert.match(source, /const hasAllSettings = Object\.keys\(settings\)\.every/);
  assert.match(source, /const isNewDeployment = currentId != null/);
  assert.match(source, /const matchesAcceptedId = acceptedId != null/);
  assert.match(source, /Neon config-only deployments may expose the live deployment through active_deployment/);
  assert.match(source, /deploymentCandidates\(verifiedInfo\)/);
  assert.match(source, /Neon accepted the SMTP update but no new deployment was observed/);
  assert.match(source, /deployment\?\.status === 'completed' && \(hasAllSettings \|\| isNewDeployment \|\| matchesAcceptedId\)/);
  assert.match(source, /deployment metadata omits environment names/);
});


test("Gmail credential normalization is applied in both paths without logging the secret", async () => {
  const deploy = await readFile(new URL("../scripts/deploy-neon-smtp-env.mjs", import.meta.url), "utf8");
  const smoke = await readFile(new URL("../scripts/smoke-test-smtp.mjs", import.meta.url), "utf8");
  assert.match(deploy, /const password = must\('GUARDIAN_ADMIN_SMTP_PASS'\)\.replace\(\/\\s\+\/g, ''\)/);
  assert.match(smoke, /const pass = required\('GUARDIAN_ADMIN_SMTP_PASS'\)\.replace\(\/\\s\+\/g, ''\)/);
  assert.doesNotMatch(deploy, /console\.log\([^\n]*GUARDIAN_ADMIN_SMTP_PASS/i);
  assert.doesNotMatch(smoke, /console\.log\([^\n]*GUARDIAN_ADMIN_SMTP_PASS/i);
});
