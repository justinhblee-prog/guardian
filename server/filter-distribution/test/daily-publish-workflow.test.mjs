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
  assert.match(
    publishJob,
    /^    if: github\.ref == 'refs\/heads\/main' && \(github\.event_name == 'schedule' \|\| github\.event_name == 'workflow_dispatch' \|\| github\.event_name == 'push'\)$/m
  );
  assert.doesNotMatch(publishJob, /github\.event_name != 'pull_request'/);
  assert.match(workflow, /push:\s*\n\s+branches: \[main\]/,
    'only main pushes may trigger a publication');
  assert.match(workflow, /paths:\s*\n\s+- '\.github\/workflows\/guardian-daily-filter-publish\.yml'/,
    'workflow fixes merged to main must trigger the publisher validation and publish pipeline');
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
