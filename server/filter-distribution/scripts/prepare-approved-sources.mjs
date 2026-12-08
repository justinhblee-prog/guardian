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
  const maxSources = 100;

  for (const [index, source] of config.sources.entries()) {
    const id = typeof source?.id === 'string' ? source.id : '(invalid source id)';
    if (id === '(invalid source id)') {
      rejected.push({ id, reason: 'source id is missing or malformed' });
      continue;
    }
    const canonicalId = id.toLowerCase();
    if (canonicalId === 'guardian_core') {
      rejected.push({ id, reason: 'source id is reserved for Guardian-owned first-party rules' });
      continue;
    }
    if (seen.has(canonicalId)) {
      rejected.push({ id, reason: 'duplicate source id (case-insensitive)' });
      continue;
    }
    seen.add(canonicalId);
    if (index >= maxSources) {
      rejected.push({ id, reason: 'source limit exceeded; at most 100 third-party sources are accepted' });
      continue;
    }

    try {
      verifyProductionRedistributionApprovals({ sources: [source] });
      approved.push({ ...source, id: canonicalId });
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
