import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { mkdtemp, mkdir, writeFile, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { verifySourceProvenance } from '../scripts/verify-source-provenance.mjs';

test('verifies signed provenance, approval metadata and final artifact digest', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-verify-provenance-'));
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicText = createPublicKeyText(publicKey);
  const bytes = Buffer.from('||verified.example^\\n');
  const digest = createHash('sha256').update(bytes).digest('hex');
  const source = {
    id: 'demo', url: 'https://raw.githubusercontent.com/example/demo/' + 'a'.repeat(40) + '/list.txt',
    upstreamRepository: 'https://github.com/example/demo', upstreamVersion: '1.0.0',
    upstreamCommitSha: 'a'.repeat(40), licenseId: 'GPL-3.0',
    licenseUrl: 'https://raw.githubusercontent.com/example/demo/' + 'a'.repeat(40) + '/LICENSE',
    thirdPartyProvenanceReviewed: true, complianceEvidenceRef: 'review-1',
    redistributionApproved: true, redistributionApprovalRef: 'approval-1', minimumRules: 1
  };
  try {
    await mkdir(path.join(root, 'filters', 'demo'), { recursive: true });
    await writeFile(path.join(root, 'filters', 'demo', 'v1.txt'), bytes);
    await writeFile(path.join(root, 'guardian-filter-public-key.x509.b64'), publicText + '\\n');
    await writeFile(path.join(root, 'demo.manifest'), [
      'manifestVersion=1', 'generatedAt=1', 'sourceId=demo', 'sourceVersion=v1',
      'url=https://filters.example.com/filters/demo/v1.txt', 'sha256=' + digest, 'minimumRules=1', ''
    ].join('\\n'));
    const document = {
      schemaVersion: 1, generatedAt: '2026-12-15T00:00:00.000Z', sourceCount: 1,
      sources: [{
        sourceId: 'demo', sourceType: 'direct-immutable-git', sourceUrl: source.url,
        upstreamRepository: source.upstreamRepository, upstreamVersion: source.upstreamVersion,
        upstreamCommitSha: source.upstreamCommitSha, license: { id: source.licenseId, url: source.licenseUrl },
        compliance: { thirdPartyProvenanceReviewed: true, complianceEvidenceRef: 'review-1', redistributionApproved: true, redistributionApprovalRef: 'approval-1' },
        input: { sha256: digest, bytes: bytes.length },
        transformation: { id: 'identity-utf8', version: '1' },
        artifact: { path: 'filters/demo/v1.txt', sha256: digest, bytes: bytes.length, ruleCount: 1 },
        registry: { used: false }
      }]
    };
    const documentBytes = Buffer.from(JSON.stringify(document, null, 2) + '\\n');
    await writeFile(path.join(root, 'sources.provenance.json'), documentBytes);
    await writeFile(path.join(root, 'sources.provenance.sig'), sign('RSA-SHA256', documentBytes, privateKey).toString('base64') + '\\n');
    assert.deepEqual(await verifySourceProvenance({ config: { sources: [source] }, outputDir: root }), { verifiedSourceCount: 1 });
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

test('requires stale provenance to be absent for a core-only distribution', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-core-only-provenance-'));
  try {
    assert.deepEqual(await verifySourceProvenance({ config: { sources: [] }, outputDir: root }), { verifiedSourceCount: 0 });
    await writeFile(path.join(root, 'sources.provenance.json'), '{}');
    await assert.rejects(verifySourceProvenance({ config: { sources: [] }, outputDir: root }), /Stale third-party provenance/);
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

function createPublicKeyText(key) {
  return key.export({ type: 'spki', format: 'der' }).toString('base64');
}
