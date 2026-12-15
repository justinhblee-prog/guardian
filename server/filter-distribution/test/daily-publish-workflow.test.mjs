import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const workflowPath = new URL('../../../.github/workflows/guardian-daily-filter-publish.yml', import.meta.url);
const workflow = await readFile(workflowPath, 'utf8');
const firstPartyWorkflowPath = new URL('../../../.github/workflows/guardian-first-party-filter-publish.yml', import.meta.url);
const firstPartyWorkflow = await readFile(firstPartyWorkflowPath, 'utf8');

test('daily filter publication is restricted to the protected main branch', () => {
  const jobStart = workflow.indexOf('  build-and-publish:');
  assert.notEqual(jobStart, -1, 'daily publish job must exist');
  const publishJob = workflow.slice(jobStart);
  assert.ok(publishJob.includes("if: github.ref == 'refs/heads/main' && (github.event_name == 'schedule' || github.event_name == 'push' || (github.event_name == 'workflow_dispatch' && inputs.publish_live == true))"),
    'live publishing must be limited to main, scheduled runs, eligible pushes, or explicit manual opt-in');
  assert.ok(workflow.includes('publish_live:') && workflow.includes('default: false'),
    'manual publication must default to validation-only');
  assert.ok(publishJob.includes("github.event_name == 'schedule'"),
    'scheduled publication must remain enabled');
  assert.ok(publishJob.includes("github.event_name == 'workflow_dispatch' && inputs.publish_live == true"),
    'manual live publication requires explicit opt-in');
  assert.doesNotMatch(publishJob, /github\.event_name != 'pull_request'/);
  assert.match(workflow, /push:\s*\n\s+branches: \[main\]/,
    'only main pushes may trigger a publication');
  const dailyPush = workflow.split('\n  push:\n')[1]?.split('\n\npermissions:')[0] ?? '';
  assert.ok(!dailyPush.includes('.github/workflows/guardian-daily-filter-publish.yml'),
    'workflow-only changes must not trigger live filter publication');
  assert.match(workflow, /- 'server\/filter-distribution\/scripts\/update-filters\.mjs'/,
    'upstream filter changes must trigger production publication');
  assert.match(workflow, /- 'server\/filter-distribution\/scripts\/send-filter-notification\.mjs'/,
    'notification fixes must trigger production publisher validation');
  assert.match(workflow, /- 'server\/filter-distribution\/test\/notification\.test\.mjs'/,
    'notification regression changes must trigger production publisher validation');
  assert.doesNotMatch(workflow, /server\/filter-distribution\/scripts\/\*\*/,
    'first-party publisher changes must not trigger the third-party redistribution workflow');
  assert.doesNotMatch(workflow, /guardian-first-party-filter-publish\.yml/,
    'first-party workflow changes must not start third-party publication');
  assert.match(workflow, /id-token: write/,
    'filter publisher must use short-lived GitHub OIDC rather than stored SMTP credentials');
  assert.match(workflow, /GUARDIAN_FILTER_NOTIFICATION_API_URL:/,
    'filter notification must be routed through the Neon API');
  assert.doesNotMatch(workflow, /GUARDIAN_FILTER_SMTP_PASS:/,
    'SMTP credentials must never be injected into GitHub Actions');
});


test('first-party Guardian rules publish independently of third-party approvals', () => {
  assert.ok(workflow.includes('shared/filter_rules.txt'),
    'changes to Guardian-owned DNS rules must trigger the daily publisher');
  assert.ok(workflow.includes('prepare-approved-sources.mjs'),
    'third-party source approvals must be partitioned by the existing production gate');
  assert.ok(workflow.includes('approved_count'),
    'unapproved third-party feeds must be skipped without blocking first-party core publication');
  assert.ok(workflow.includes('--source-id guardian_base'),
    'the first-party baseline must have its own immutable signed manifest');
  assert.ok(workflow.includes("const allowedIds = new Set([...sourceConfig.sources.map(source => source.id), 'guardian_base']);"),
    'public payload validation must allow guardian_base plus approved third-party manifests only');
  assert.ok(workflow.includes("if (!actualIds.includes('guardian_base'))"),
    'the Guardian core manifest must remain mandatory');
  assert.ok(workflow.includes('continue-on-error: true'),
    'an approved community upstream outage must not block the first-party core publication');
  assert.ok(workflow.includes('--minimum-rules 10'),
    'the Guardian core source must enforce its minimum domain-rule threshold');
});


test('both signed publishers serialize writes to the same public origin branch', () => {
  const dailyGroup = workflow.match(/^  group: (.+)$/m)?.[1];
  const firstPartyGroup = firstPartyWorkflow.match(/^  group: (.+)$/m)?.[1];
  assert.ok(dailyGroup, 'daily publisher must declare a concurrency group');
  assert.equal(firstPartyGroup, dailyGroup,
    'first-party and daily publishers must share one concurrency group to prevent origin races');
});

test('approved third-party collection failures cannot be reported as full success', () => {
  const collectStart = workflow.indexOf('      - name: Collect only fully approved third-party filters');
  const collectEnd = workflow.indexOf('      - name: Publish Guardian-owned first-party baseline');
  const collectStep = workflow.slice(collectStart, collectEnd);
  assert.ok(collectStart >= 0 && collectEnd > collectStart);
  assert.ok(collectStep.includes('id: collect_third_party'));
  assert.ok(collectStep.includes('continue-on-error: true'));
  assert.ok(collectStep.includes('npm run update'));
  assert.match(workflow, /Reject a false full-success result after third-party collection failure/);
  assert.ok(workflow.includes("steps.collect_third_party.outcome == 'failure'"));
  assert.match(workflow, /Fall back to Guardian core after approved upstream collection failure/);
  assert.match(workflow, /Fall back to Guardian core after approved upstream collection failure[\s\S]*?approved-sources\.json/);
  assert.match(workflow, /Guardian core 필터만 게시했습니다/);
  assert.ok(workflow.includes("GUARDIAN_FILTER_SOURCE_COUNT: ${{ steps.collect_third_party.outcome == 'failure' && '0' || steps.approved_sources.outputs.approved_count }}"));
});

test('core-only publication is explicitly distinguished from full filter coverage', () => {
  assert.match(workflow, /현재 승인된 외부 필터 소스가 0개이므로 외부 필터 전체 갱신 성공을 의미하지 않습니다/);
});

test('core publication completes before a third-party partial result fails the workflow', () => {
  const publishIndex = workflow.indexOf('Publish immutable assets and manifests to GitHub Pages origin branch');
  const partialGateIndex = workflow.indexOf('Reject a false full-success result after third-party collection failure');
  const successEmailIndex = workflow.indexOf('Email filter update success through Neon');
  assert.ok(publishIndex >= 0 && partialGateIndex > publishIndex,
    'the first-party core must be published before the partial result is marked failed');
  assert.ok(successEmailIndex > partialGateIndex,
    'a partial third-party failure must prevent the success notification path');
});

test('malformed third-party source configuration fails instead of silently downgrading to core-only', () => {
  assert.match(workflow, /const configured = raw\?\.trim\(\) \? JSON\.parse\(raw\) : null;/);
  assert.match(workflow, /readFile\('sources\.example\.json', 'utf8'\)/);
  assert.match(workflow, /disableThirdParty === true/,
    'core-only publishing requires an explicit opt-out rather than an empty variable');
  assert.match(workflow, /const configured = process\.env\.FILTER_SOURCES_JSON\?\.trim\(\)\s*\?/);
  assert.match(workflow, /Ignoring repository source overrides; the reviewed sources\.example\.json is authoritative/,
    'a stale repository variable must not suppress the newly reviewed source pins');
  assert.match(workflow, /GUARDIAN_FILTER_SOURCES_JSON must be a JSON object with a sources array/);
  assert.doesNotMatch(workflow, /Third-party source JSON is malformed; it will be skipped/);
  assert.doesNotMatch(workflow, /Invalid third-party source JSON; publishing only Guardian-owned core rules/);
});


test('merging publisher workflow-only edits cannot trigger a live filter publication', () => {
  const dailyPush = workflow.split('\n  push:\n')[1]?.split('\n\npermissions:')[0] ?? '';
  const firstPartyPush = firstPartyWorkflow.split('\n  push:\n')[1]?.split('\n\npermissions:')[0] ?? '';
  assert.ok(dailyPush.includes('branches: [main]'));
  assert.ok(firstPartyPush.includes('branches: [main]'));
  assert.ok(!dailyPush.includes('.github/workflows/guardian-daily-filter-publish.yml'),
    'workflow-only edits must not start the live daily publisher on merge');
  assert.ok(!firstPartyPush.includes('.github/workflows/guardian-first-party-filter-publish.yml'),
    'workflow-only edits must not start the live first-party publisher on merge');
});

test('daily publisher verifies signed source provenance after collection and before public origin commit', () => {
  const collection = workflow.indexOf('      - name: Collect only fully approved third-party filters');
  const fallback = workflow.indexOf('      - name: Fall back to Guardian core after approved upstream collection failure');
  const provenance = workflow.indexOf('      - name: Verify signed source provenance before publishing');
  const payload = workflow.indexOf('      - name: Verify complete public payload before publishing');
  const publish = workflow.indexOf('      - name: Publish immutable assets and manifests to GitHub Pages origin branch');
  assert.ok(collection >= 0 && fallback > collection && provenance > fallback && payload > provenance && publish > payload,
    'source collection, safe core-only fallback, provenance verification, payload verification and origin publication must remain ordered');
  assert.match(workflow, /verifySourceProvenance/);
});
