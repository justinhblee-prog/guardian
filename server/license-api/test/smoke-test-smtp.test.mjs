import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const here = dirname(fileURLToPath(import.meta.url));

async function source() {
  return readFile(resolve(here, '../scripts/smoke-test-smtp.mjs'), 'utf8');
}

test('live SMTP smoke test only sends to the configured sender mailbox', async () => {
  const script = await source();
  assert.match(script, /const pass = required\('GUARDIAN_ADMIN_SMTP_PASS'\)\.replace\(\/\\s\+\/g, ''\)/);
  assert.match(script, /pass\.length !== 16/);
  assert.match(script, /from\.toLowerCase\(\) !== user\.toLowerCase\(\)/);
  assert.match(script, /to:\s*from/);
  assert.match(script, /await transport\.verify\(\)/);
  assert.match(script, /result\.accepted/);
  assert.doesNotMatch(script, /process\.env\.GUARDIAN_ADMIN_SMTP_TO/);
  assert.doesNotMatch(script, /licenseKey|INSERT INTO licenses|INSERT INTO customers/i);
});

test('live SMTP smoke test requires transport credentials and supports sender fallback', async () => {
  const script = await source();
  for (const name of [
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS'
  ]) {
    assert.match(script, new RegExp(name));
  }
  assert.match(script, /resolveSmtpFrom\(process\.env\)/);
  assert.doesNotMatch(script, /required\('GUARDIAN_ADMIN_SMTP_FROM'\)/);
});

test('live SMTP smoke test bounds network waits and always closes the transport', async () => {
  const script = await source();
  assert.match(script, /connectionTimeout:\s*15000/);
  assert.match(script, /greetingTimeout:\s*15000/);
  assert.match(script, /socketTimeout:\s*30000/);
  assert.match(script, /finally\s*\{\s*transport\.close\(\)/);
});
