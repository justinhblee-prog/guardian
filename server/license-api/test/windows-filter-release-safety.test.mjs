import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const windowsDir = new URL('../windows/', import.meta.url);

async function readScript(name) {
  return readFile(new URL(name, windowsDir), 'utf8');
}

test('Windows filter updater applies source-specific approval filtering before network download', async () => {
  const script = await readScript('Invoke-GuardianFilterUpdate.ps1');

  assert.match(script, /prepare-approved-sources\.mjs/);
  assert.match(script, /approved-filter-sources-/);
  assert.match(script, /npm run update -- \$preparedSources/);
  assert.match(script, /필터 재배포 승인 검사 실패/);
  assert.match(script, /Remove-Item -LiteralPath \$preparedSources/);
  assert.doesNotMatch(script, /npm run update -- \$paths\.FilterSources/);
});

test('Windows production release verifies and exports only sources with full provenance and approval evidence', async () => {
  const script = await readScript('Prepare-GuardianProductionRelease.ps1');

  assert.match(script, /\$approvedSources = @\(\$filterConfig\.sources \| Where-Object/);
  assert.match(script, /redistributionApproved/);
  assert.match(script, /redistributionApprovalRef/);
  assert.match(script, /upstreamCommitSha/);
  assert.match(script, /thirdPartyProvenanceReviewed/);
  assert.match(script, /complianceEvidenceRef/);
  assert.match(script, /Verify-GuardianPublishedFilters\.ps1'\) -Sources @\(\$approvedSources\)/);
  assert.match(script, /\$approvalSources = @\(\$approvedSources \| ForEach-Object/);
  assert.match(script, /정식 릴리스에서 제외합니다/);
  assert.match(script, /승인된 외부 필터 원본이 없습니다/);
});

test('Windows cloud publisher permits only the exact MIT notice and verifies its hash against the reviewed source', async () => {
  const script = await readScript('Publish-GuardianFilterToCloud.ps1');

  assert.match(script, /licenses\/stevenblack-hosts-MIT\.txt/);
  assert.match(script, /THIRD_PARTY_LICENSES\\stevenblack-hosts-MIT\.txt/);
  assert.match(script, /Get-FileHash -LiteralPath \$expectedStevenBlackNotice -Algorithm SHA256/);
  assert.match(script, /Get-FileHash -LiteralPath \$file\.FullName -Algorithm SHA256/);
  assert.match(script, /공개 dist의 MIT 고지 파일이 저장소의 검토된 원본과 일치하지 않습니다/);
  assert.match(script, /security\.manifest/);
  assert.match(script, /필수 Steven Black MIT 저작권\/허가문이 dist에 없습니다/);
  assert.match(script, /VerifyData\(\$bytes, \$signature/);
});
