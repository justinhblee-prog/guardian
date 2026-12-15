import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { prepareApprovedSources } from '../scripts/prepare-approved-sources.mjs';

const examplePath = new URL('../sources.example.json', import.meta.url);
const exampleConfig = JSON.parse(await readFile(examplePath, 'utf8'));

const approvedSource = overrides => ({
  id: 'guardian_partner',
  url: 'https://raw.githubusercontent.com/example/filter/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/filter.txt',
  minimumRules: 1,
  upstreamRepository: 'https://github.com/example/filter.git',
  licenseUrl: 'https://github.com/example/filter/blob/main/LICENSE',
  upstreamVersion: '1.0.0',
  upstreamCommitSha: 'a'.repeat(40),
  thirdPartyProvenanceReviewed: true,
  complianceEvidenceRef: 'PROVENANCE-REVIEW-2026-001',
  licenseId: 'GPL-3.0',
  redistributionApproved: true,
  redistributionApprovalRef: 'LEGAL-REVIEW-2026-001',
  ...overrides
});

test('only the individually authored, MIT-licensed Steven Black security source is approved by default', () => {
  const result = prepareApprovedSources(exampleConfig);
  assert.equal(result.approvedSourceCount, 1);
  assert.deepEqual(result.config.sources.map(source => source.id), ['security']);
  assert.equal(result.rejected.length, exampleConfig.sources.length - 1);
  assert.equal(result.config.sources[0].licenseId, 'MIT');
  assert.equal(result.config.sources[0].redistributionApproved, true);
  assert.equal(result.config.sources[0].upstreamCommitSha, 'a487e56cbcf32ba9ee9b52183d45361d289b5c12');
  assert.equal(result.config.sources[0].complianceEvidenceRef, 'docs/THIRD_PARTY_FILTER_LICENSES_KO.md:stevenblack-security');
  assert.equal(result.config.baseUrl, exampleConfig.baseUrl);
  assert.equal(result.config.outputDir, exampleConfig.outputDir);
});

test('only sources accepted by the production redistribution validator are retained', () => {
  const result = prepareApprovedSources({
    baseUrl: 'https://filters.example.com',
    outputDir: 'dist',
    sources: [
      approvedSource(),
      approvedSource({
        id: 'unapproved_partner',
        redistributionApproved: false,
        redistributionApprovalRef: ''
      })
    ]
  });
  assert.equal(result.approvedSourceCount, 1);
  assert.deepEqual(result.config.sources.map(source => source.id), ['guardian_partner']);
  assert.deepEqual(result.rejected.map(item => item.id), ['unapproved_partner']);
  assert.equal(result.config.sources[0].redistributionApproved, true);
  assert.equal(result.config.sources[0].redistributionApprovalRef, 'LEGAL-REVIEW-2026-001');
});

test('duplicate third-party source ids are skipped without blocking first-party publishing', () => {
  const result = prepareApprovedSources({
    sources: [approvedSource({ id: 'same' }), approvedSource({ id: 'SAME' })]
  });
  assert.deepEqual(result.config.sources.map(source => source.id), ['same']);
  assert.deepEqual(result.rejected.map(item => item.reason), ['duplicate source id (case-insensitive)']);
});

test('third-party source count is capped without blocking first-party publishing', () => {
  const sources = Array.from({ length: 101 }, (_, index) =>
    approvedSource({ id: 'source_' + index })
  );
  const result = prepareApprovedSources({ sources });
  assert.equal(result.approvedSourceCount, 100);
  assert.equal(result.rejected.length, 1);
  assert.match(result.rejected[0].reason, /source limit exceeded/);
});

test('malformed third-party config cannot become an empty approved list implicitly', () => {
  assert.throws(() => prepareApprovedSources({}), /sources array/);
});

test('Guardian core source id is skipped as a third-party alias without blocking first-party publishing', () => {
  const result = prepareApprovedSources({
    sources: [approvedSource({ id: 'GUARDIAN_BASE' })]
  });
  assert.equal(result.approvedSourceCount, 0);
  assert.deepEqual(result.config.sources, []);
  assert.match(result.rejected[0].reason, /reserved/);
});

test('approved source identifiers are canonicalized to the Android and publisher form', () => {
  const result = prepareApprovedSources({ sources: [approvedSource({ id: 'Guardian_Partner' })] });
  assert.deepEqual(result.config.sources.map(source => source.id), ['guardian_partner']);
});
