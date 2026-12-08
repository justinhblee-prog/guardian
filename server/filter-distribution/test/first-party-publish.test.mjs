import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, verify } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { publishGuardianOwnedFilter } from '../scripts/publish-first-party.mjs';

const rules = [
  '# Guardian AdBlock shared DNS rules',
  '# First-party source; no third-party filter data is imported.',
  'block=doubleclick.net',
  'block=googlesyndication.com',
  'block=googleadservices.com',
  'block=adnxs.com',
  'block=adform.net',
  'block=taboola.com',
  'block=outbrain.com',
  'block=criteo.com',
  'block=scorecardresearch.com',
  'block=quantserve.com',
  ''
].join('\n');

async function fixture() {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-first-party-filter-'));
  const sourcePath = path.join(root, 'filter_rules.txt');
  const outputDir = path.join(root, 'dist');
  const pair = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const privateKey = pair.privateKey.export({ type: 'pkcs8', format: 'pem' }).toString();
  const publicKey = pair.publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  await writeFile(sourcePath, rules, 'utf8');
  return {
    root, sourcePath, outputDir, pair, privateKey, publicKey,
    env: {
      GUARDIAN_FILTER_SIGNING_PRIVATE_KEY: privateKey,
      GUARDIAN_MANIFEST_PUBLIC_KEY: publicKey
    }
  };
}

test('publishes only Guardian-authored block and allow rules as a signed immutable source', async () => {
  const f = await fixture();
  try {
    const result = await publishGuardianOwnedFilter({
      sourcePath: f.sourcePath,
      outputDir: f.outputDir,
      commitSha: 'a'.repeat(40),
      env: f.env
    });
    assert.equal(result.sourceId, 'guardian_base');
    assert.equal(result.sourceVersion, 'guardian-aaaaaaaaaaaa');
    assert.equal(result.blockCount, 10);
    assert.equal(result.allowCount, 0);

    const manifestBytes = await readFile(result.manifestPath);
    const manifest = Object.fromEntries(
      manifestBytes.toString('utf8').trim().split(/\r?\n/).map(line => {
        const separator = line.indexOf('=');
        return [line.slice(0, separator), line.slice(separator + 1)];
      })
    );
    assert.equal(manifest.sourceId, 'guardian_base');
    assert.equal(manifest.sourceVersion, result.sourceVersion);
    assert.equal(Number(manifest.minimumRules), 10);
    assert.equal(manifest.url,
      `https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/filters/guardian_base/${result.sourceVersion}.txt`);

    const signatureName = path.basename(result.signaturePath);
    const signature = Buffer.from((await readFile(result.signaturePath, 'ascii')).trim(), 'base64');
    assert.equal(verify('RSA-SHA256', manifestBytes, f.pair.publicKey, signature), true);

    const filterPath = path.join(f.outputDir, 'filters', 'guardian_base', `${result.sourceVersion}.txt`);
    const filterBytes = await readFile(filterPath);
    assert.equal(createHash('sha256').update(filterBytes).digest('hex'), manifest.sha256);
    assert.equal(filterBytes.toString('utf8'), rules);
    assert((await readdir(f.outputDir)).includes(signatureName));
    assert.equal(
      (await readFile(path.join(f.outputDir, 'guardian-filter-public-key.x509.b64'), 'ascii')).trim(),
      f.publicKey
    );
  } finally {
    await rm(f.root, { recursive: true, force: true });
  }
});

test('rejects fewer than ten first-party block rules before creating any manifest', async () => {
  const f = await fixture();
  try {
    await writeFile(f.sourcePath, 'block=one.example\n', 'utf8');
    await assert.rejects(
      publishGuardianOwnedFilter({
        sourcePath: f.sourcePath, outputDir: f.outputDir,
        commitSha: 'b'.repeat(40), env: f.env
      }),
      /minimum is 10/
    );
    await assert.rejects(readFile(path.join(f.outputDir, 'guardian_base.manifest')));
  } finally {
    await rm(f.root, { recursive: true, force: true });
  }
});

test('rejects malformed, duplicate, wildcard and third-party-style source lines', async () => {
  const f = await fixture();
  try {
    for (const invalid of [
      rules.replace('block=doubleclick.net', 'include=https://external.example/list.txt'),
      rules.replace('block=doubleclick.net', 'block=*.example.com'),
      rules.replace('block=doubleclick.net', 'block=bad..example'),
      rules.replace('block=doubleclick.net', 'block=doubleclick.net\nblock=doubleclick.net')
    ]) {
      await writeFile(f.sourcePath, invalid, 'utf8');
      await assert.rejects(publishGuardianOwnedFilter({
        sourcePath: f.sourcePath, outputDir: f.outputDir,
        commitSha: 'c'.repeat(40), env: f.env
      }));
    }
    await assert.rejects(readFile(path.join(f.outputDir, 'guardian_base.manifest')));
  } finally {
    await rm(f.root, { recursive: true, force: true });
  }
});

test('rejects a mismatched signing key and mutable commit identity before publication', async () => {
  const f = await fixture();
  try {
    await assert.rejects(publishGuardianOwnedFilter({
      sourcePath: f.sourcePath, outputDir: f.outputDir,
      commitSha: 'd'.repeat(40),
      env: { ...f.env, GUARDIAN_MANIFEST_PUBLIC_KEY: 'd3Jvbmc=' }
    }), /does not match/);
    await assert.rejects(publishGuardianOwnedFilter({
      sourcePath: f.sourcePath, outputDir: f.outputDir,
      commitSha: 'main',
      env: f.env
    }), /full immutable Git commit SHA/);
    await assert.rejects(readFile(path.join(f.outputDir, 'guardian_base.manifest')));
  } finally {
    await rm(f.root, { recursive: true, force: true });
  }
});

test('requires RSA signing credentials and pinned public-key configuration', async () => {
  const f = await fixture();
  try {
    await assert.rejects(publishGuardianOwnedFilter({
      sourcePath: f.sourcePath, outputDir: f.outputDir,
      commitSha: 'e'.repeat(40),
      env: {}
    }), /GUARDIAN_FILTER_SIGNING_PRIVATE_KEY/);
    await assert.rejects(publishGuardianOwnedFilter({
      sourcePath: f.sourcePath, outputDir: f.outputDir,
      commitSha: 'e'.repeat(40),
      env: { GUARDIAN_FILTER_SIGNING_PRIVATE_KEY: f.privateKey }
    }), /GUARDIAN_MANIFEST_PUBLIC_KEY/);
    await assert.rejects(readFile(path.join(f.outputDir, 'guardian_base.manifest')));
  } finally {
    await rm(f.root, { recursive: true, force: true });
  }
});
