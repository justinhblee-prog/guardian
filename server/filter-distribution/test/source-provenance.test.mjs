import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, createPublicKey, generateKeyPairSync, verify } from 'node:crypto';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { writeSourceProvenance } from '../scripts/write-source-provenance.mjs';

test('writes deterministic signed provenance tied to the exact published bytes', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-provenance-'));
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const filterPath = path.join(root, 'filters', 'demo', 'v1.txt');
  const bytes = Buffer.from('||one.example^\n||two.example^\n');
  await mkdir(path.dirname(filterPath), { recursive: true });
  await writeFile(filterPath, bytes);
  const digest = createHash('sha256').update(bytes).digest('hex');
  const source = {
    id: 'demo', url: 'https://raw.githubusercontent.com/example/demo/' + 'a'.repeat(40) + '/list.txt',
    upstreamRepository: 'https://github.com/example/demo', upstreamVersion: '1.0.0',
    upstreamCommitSha: 'a'.repeat(40), licenseId: 'GPL-3.0',
    licenseUrl: 'https://raw.githubusercontent.com/example/demo/' + 'a'.repeat(40) + '/LICENSE',
    thirdPartyProvenanceReviewed: true, complianceEvidenceRef: 'review-1',
    redistributionApproved: true, redistributionApprovalRef: 'approval-1'
  };
  try {
    const result = await writeSourceProvenance({
      staged: [{ source, digest, digestBytes: bytes.length, ruleCount: 2 }],
      published: [{ sourceId: 'demo', sha256: digest, filterPath }],
      outputDir: root,
      signingKey: privateKey,
      generatedAt: new Date('2026-12-15T00:00:00.000Z')
    });
    const document = await readFile(result.provenancePath);
    const signature = Buffer.from((await readFile(result.signaturePath, 'ascii')).trim(), 'base64');
    assert.equal(verify('RSA-SHA256', document, publicKey, signature), true);
    const parsed = JSON.parse(document);
    assert.equal(parsed.sourceCount, 1);
    assert.equal(parsed.sources[0].input.sha256, digest);
    assert.equal(parsed.sources[0].artifact.sha256, digest);
    assert.equal(parsed.sources[0].artifact.bytes, bytes.length);
    assert.equal(parsed.sources[0].transformation.id, 'identity-utf8');
    assert.equal(document.includes(Buffer.from('PRIVATE KEY')), false);
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

test('refuses to write provenance when published artifact bytes differ from the staged input', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-provenance-mismatch-'));
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const filterPath = path.join(root, 'filter.txt');
  await writeFile(filterPath, '||tampered.example^\n');
  const source = {
    id: 'demo', url: 'https://raw.githubusercontent.com/example/demo/' + 'a'.repeat(40) + '/list.txt',
    upstreamRepository: 'https://github.com/example/demo', upstreamVersion: '1.0.0',
    upstreamCommitSha: 'a'.repeat(40), licenseId: 'GPL-3.0',
    licenseUrl: 'https://raw.githubusercontent.com/example/demo/' + 'a'.repeat(40) + '/LICENSE',
    thirdPartyProvenanceReviewed: true, complianceEvidenceRef: 'review-1',
    redistributionApproved: true, redistributionApprovalRef: 'approval-1'
  };
  try {
    await assert.rejects(writeSourceProvenance({
      staged: [{ source, digest: '0'.repeat(64), ruleCount: 1 }],
      published: [{ sourceId: 'demo', sha256: '0'.repeat(64), filterPath }],
      outputDir: root, signingKey: privateKey, generatedAt: new Date()
    }), /hash does not match/);
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});
