import { readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import process from 'node:process';
import { pathToFileURL } from 'node:url';
import { verifyProductionRedistributionApprovals } from './verify-production-approvals.mjs';

/**
 * Keep the third-party rights gate strict while allowing the independently
 * owned Guardian core rules to be published in the same distribution batch.
 * A source is included only when the exact production approval validator
 * accepts that source on its own. Rejected sources are omitted, never mutated.
 */
export function prepareApprovedSources(config) {
  if (!config || typeof config !== 'object' || !Array.isArray(config.sources)) {
    throw new Error('Third-party filter config must contain a sources array.');
  }

  const seen = new Set();
  const approved = [];
  const rejected = [];

  for (const source of config.sources) {
    const id = typeof source?.id === 'string' ? source.id : '(invalid source id)';
    if (id === 'guardian_core') {
      throw new Error('guardian_core is reserved for Guardian-owned first-party rules.');
    }
    if (id === '(invalid source id)') {
      rejected.push({ id, reason: 'source id is missing or malformed' });
      continue;
    }
    if (seen.has(id)) {
      throw new Error('Third-party filter config contains a duplicate source id: ' + id);
    }
    seen.add(id);

    try {
      verifyProductionRedistributionApprovals({ sources: [source] });
      approved.push(source);
    } catch (error) {
      rejected.push({ id, reason: String(error?.message || error).split('\n').slice(1, 3).join(' ').trim() });
    }
  }

  return {
    config: { ...config, sources: approved },
    approvedSourceCount: approved.length,
    rejected
  };
}

async function main() {
  const input = path.resolve(process.argv[2] || 'sources.json');
  const output = path.resolve(process.argv[3] || 'approved-sources.json');
  const config = JSON.parse(await readFile(input, 'utf8'));
  const result = prepareApprovedSources(config);
  await writeFile(output, JSON.stringify(result.config, null, 2) + '\n', { mode: 0o600 });
  process.stdout.write('Approved third-party sources: ' + result.approvedSourceCount + '\n');
  for (const item of result.rejected) {
    process.stdout.write('Skipped unapproved source ' + item.id + ': ' + item.reason + '\n');
  }
  if (process.env.GITHUB_OUTPUT) {
    await writeFile(process.env.GITHUB_OUTPUT, 'approved_count=' + result.approvedSourceCount + '\n', { flag: 'a' });
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => {
    process.stderr.write(error.message + '\n');
    process.exitCode = 1;
  });
}
