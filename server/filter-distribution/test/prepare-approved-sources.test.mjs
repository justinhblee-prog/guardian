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

test('first-party publication can continue while unapproved example feeds remain excluded', () => {
  const result = prepareApprovedSources(exampleConfig);
  assert.equal(result.approvedSourceCount, 0);
  assert.deepEqual(result.config.sources, []);
  assert.equal(result.rejected.length, exampleConfig.sources.length);
  for (const item of result.rejected) assert.ok(item.id);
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

test('duplicate third-party source ids fail the batch rather than choosing one by order', () => {
  assert.throws(() => prepareApprovedSources({
    sources: [approvedSource({ id: 'same' }), approvedSource({ id: 'same' })]
  }), /duplicate source id/);
});

test('malformed third-party config cannot become an empty approved list implicitly', () => {
  assert.throws(() => prepareApprovedSources({}), /sources array/);
});

test('Guardian core source id is reserved for the first-party publisher', () => {
  assert.throws(
    () => prepareApprovedSources({ sources: [approvedSource({ id: 'guardian_core' })] }),
    /reserved/
  );
});
