import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const here = dirname(fileURLToPath(import.meta.url));

test('live SMTP smoke test only sends to the configured sender mailbox', async () => {
  const source = await readFile(resolve(here, '../scripts/smoke-test-smtp.mjs'), 'utf8');
  assert.match(source, /from\.toLowerCase\(\) !== user\.toLowerCase\(\)/);
  assert.match(source, /to:\s*from/);
  assert.match(source, /await transport\.verify\(\)/);
  assert.match(source, /result\.accepted/);
  assert.doesNotMatch(source, /process\.env\.GUARDIAN_ADMIN_SMTP_TO/);
  assert.doesNotMatch(source, /licenseKey|INSERT INTO licenses|INSERT INTO customers/i);
});
