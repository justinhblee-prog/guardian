import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const workflowPath = new URL('../../../.github/workflows/guardian-daily-filter-publish.yml', import.meta.url);
const workflow = await readFile(workflowPath, 'utf8');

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
  assert.match(workflow, /paths:\s*\n\s+- 'server\/filter-distribution\/scripts\/update-filters\.mjs'/,
    'third-party publication is limited to the upstream updater and production publisher inputs');
  assert.doesNotMatch(workflow, /server\/filter-distribution\/scripts\/\*\*/,
    'first-party publisher changes must not trigger the third-party redistribution workflow');
  assert.doesNotMatch(workflow, /guardian-first-party-filter-publish\.yml/,
    'first-party workflow changes must not start third-party publication');
});
