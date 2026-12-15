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
  const bytes = Buffer.from('||verified.example^\n');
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
    await writeFile(path.join(root, 'guardian-filter-public-key.x509.b64'), publicText + '\n');
    await writeFile(path.join(root, 'demo.manifest'), [
      'manifestVersion=1', 'generatedAt=1', 'sourceId=demo', 'sourceVersion=v1',
      'url=https://filters.example.com/filters/demo/v1.txt', 'sha256=' + digest, 'minimumRules=1', ''
    ].join('\n'));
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
    const documentBytes = Buffer.from(JSON.stringify(document, null, 2) + '\n');
    await writeFile(path.join(root, 'sources.provenance.json'), documentBytes);
    await writeFile(path.join(root, 'sources.provenance.sig'), sign('RSA-SHA256', documentBytes, privateKey).toString('base64') + '\n');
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


test('verifies Registry commit, filters.json digest and compiled asset provenance', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-verify-registry-provenance-'));
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const bytes = Buffer.from('! Compiled by @adguard/hostlist-compiler v3.0.0\n||registry.example^\n');
  const digest = createHash('sha256').update(bytes).digest('hex');
  const commit = 'c'.repeat(40);
  const registry = {
    repository: 'https://github.com/AdguardTeam/HostlistsRegistry',
    commitSha: commit, metadataPath: 'assets/filters.json',
    metadataSha256: 'd'.repeat(64), filterId: 34, filterKey: 'hagezi_multinormal',
    assetPath: 'assets/filter_34.txt',
    metadataUrl: `https://raw.githubusercontent.com/AdguardTeam/HostlistsRegistry/${commit}/assets/filters.json`,
    assetUrl: `https://raw.githubusercontent.com/AdguardTeam/HostlistsRegistry/${commit}/assets/filter_34.txt`
  };
  const source = {
    id: 'hagezi_normal',
    url: 'https://adguardteam.github.io/HostlistsRegistry/assets/filter_34.txt',
    upstreamRepository: registry.repository, upstreamVersion: '1.0.34.36',
    upstreamCommitSha: commit, licenseId: 'GPL-3.0',
    licenseUrl: 'https://github.com/hagezi/dns-blocklists/blob/main/LICENSE',
    thirdPartyProvenanceReviewed: true, complianceEvidenceRef: 'review-registry',
    redistributionApproved: true, redistributionApprovalRef: 'approval-registry',
    minimumRules: 1, registry
  };
  try {
    await mkdir(path.join(root, 'filters', source.id), { recursive: true });
    await writeFile(path.join(root, 'filters', source.id, '1.0.34.36.txt'), bytes);
    await writeFile(path.join(root, 'guardian-filter-public-key.x509.b64'), createPublicKeyText(publicKey) + '\n');
    await writeFile(path.join(root, source.id + '.manifest'), [
      'manifestVersion=1', 'generatedAt=1', 'sourceId=' + source.id,
      'sourceVersion=1.0.34.36', 'url=https://filters.example.com/filters/' + source.id + '/1.0.34.36.txt',
      'sha256=' + digest, 'minimumRules=1', ''
    ].join('\n'));
    const document = {
      schemaVersion: 1, generatedAt: '2026-12-15T00:00:00.000Z', sourceCount: 1,
      sources: [{
        sourceId: source.id, sourceType: 'registry-immutable-git', sourceUrl: source.url,
        upstreamRepository: source.upstreamRepository, upstreamVersion: source.upstreamVersion,
        upstreamCommitSha: commit, license: { id: source.licenseId, url: source.licenseUrl },
        compliance: { thirdPartyProvenanceReviewed: true, complianceEvidenceRef: source.complianceEvidenceRef, redistributionApproved: true, redistributionApprovalRef: source.redistributionApprovalRef },
        input: { sha256: digest, bytes: bytes.length },
        transformation: { id: 'hostlistsregistry-compiled-asset', version: '3.0.0' },
        artifact: { path: 'filters/' + source.id + '/1.0.34.36.txt', sha256: digest, bytes: bytes.length, ruleCount: 1 },
        registry: { used: true, ...registry, compilerName: '@adguard/hostlist-compiler', compilerVersion: '3.0.0' }
      }]
    };
    const documentBytes = Buffer.from(JSON.stringify(document, null, 2) + '\n');
    await writeFile(path.join(root, 'sources.provenance.json'), documentBytes);
    await writeFile(path.join(root, 'sources.provenance.sig'), sign('RSA-SHA256', documentBytes, privateKey).toString('base64') + '\n');
    assert.deepEqual(await verifySourceProvenance({ config: { sources: [source] }, outputDir: root }), { verifiedSourceCount: 1 });
    const tampered = { ...document, sources: [{ ...document.sources[0], registry: { ...document.sources[0].registry, metadataSha256: '0'.repeat(64) } }] };
    const tamperedBytes = Buffer.from(JSON.stringify(tampered, null, 2) + '\n');
    await writeFile(path.join(root, 'sources.provenance.json'), tamperedBytes);
    await writeFile(path.join(root, 'sources.provenance.sig'), sign('RSA-SHA256', tamperedBytes, privateKey).toString('base64') + '\n');
    await assert.rejects(verifySourceProvenance({ config: { sources: [source] }, outputDir: root }), /Provenance metadata does not match/);
    const wrongCompiler = { ...document, sources: [{ ...document.sources[0], registry: { ...document.sources[0].registry, metadataSha256: registry.metadataSha256, compilerVersion: '99.0.0' }, transformation: { id: 'hostlistsregistry-compiled-asset', version: '99.0.0' } }] };
    const wrongCompilerBytes = Buffer.from(JSON.stringify(wrongCompiler, null, 2) + '\n');
    await writeFile(path.join(root, 'sources.provenance.json'), wrongCompilerBytes);
    await writeFile(path.join(root, 'sources.provenance.sig'), sign('RSA-SHA256', wrongCompilerBytes, privateKey).toString('base64') + '\n');
    await assert.rejects(verifySourceProvenance({ config: { sources: [source] }, outputDir: root }), /Registry compiler version does not match/);
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

function createPublicKeyText(key) {
  return key.export({ type: 'spki', format: 'der' }).toString('base64');
}
