import { lstat, readdir, rm } from 'node:fs/promises';
import path from 'node:path';
import process from 'node:process';
import { pathToFileURL } from 'node:url';

/**
 * Remove current public payload for any third-party source that no longer
 * passes the production approval gate. Old, approved versions remain
 * immutable for rollback; unapproved sources are removed in full.
 */
export async function pruneUnapprovedFilterArtifacts({ config, outputDir }) {
  if (!config || typeof config !== 'object' || !Array.isArray(config.sources)) {
    throw new Error('Approved source config must contain a sources array.');
  }
  if (typeof outputDir !== 'string' || !outputDir.trim()) {
    throw new Error('A filter distribution output directory is required.');
  }

  const approved = new Set(['guardian_base']);
  for (const source of config.sources) {
    if (!source || typeof source.id !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(source.id)) {
      throw new Error('Approved source config contains an invalid source id.');
    }
    const canonicalId = source.id.toLowerCase();
    if (canonicalId === 'guardian_base') {
      throw new Error('guardian_base is reserved for Guardian-owned first-party rules.');
    }
    approved.add(canonicalId);
  }

  const root = path.resolve(outputDir);
  let rootInfo;
  try {
    rootInfo = await lstat(root);
  } catch (error) {
    if (error.code === 'ENOENT') return { removed: [] };
    throw error;
  }
  if (!rootInfo.isDirectory() || rootInfo.isSymbolicLink()) {
    throw new Error('Filter output directory must be a real directory.');
  }

  const removed = [];\n  if (config.sources.length === 0) {\n    for (const name of ['sources.provenance.json', 'sources.provenance.sig']) {\n      const fullPath = path.join(root, name);\n      try {\n        await rm(fullPath);\n        removed.push(name);\n      } catch (error) {\n        if (error.code !== 'ENOENT') throw error;\n      }\n    }\n  }
  for (const entry of await readdir(root, { withFileTypes: true })) {
    const fullPath = path.join(root, entry.name);
    if (entry.isFile() && entry.name.endsWith('.manifest')) {
      const sourceId = entry.name.slice(0, -'.manifest'.length);
      if (/^[A-Za-z0-9_-]{1,64}$/.test(sourceId) && !approved.has(sourceId)) {
        await rm(fullPath);
        removed.push(entry.name);
      }
      continue;
    }
    if (entry.isFile() && entry.name.endsWith('.sig')) {
      const match = /^([A-Za-z0-9_-]{1,64})\./.exec(entry.name);
      if (match && !approved.has(match[1])) {
        await rm(fullPath);
        removed.push(entry.name);
      }
      continue;
    }
    if (entry.name === 'filters' && entry.isDirectory()) {
      for (const filterEntry of await readdir(fullPath, { withFileTypes: true })) {
        if (filterEntry.isDirectory() && /^[A-Za-z0-9_-]{1,64}$/.test(filterEntry.name) &&
            !approved.has(filterEntry.name)) {
          await rm(path.join(fullPath, filterEntry.name), { recursive: true, force: true });
          removed.push('filters/' + filterEntry.name);
        }
      }
    }
  }

  return { removed };
}

async function main() {
  const configPath = path.resolve(process.argv[2] || 'approved-sources.json');
  const outputDir = path.resolve(process.argv[3] || 'dist');
  const config = JSON.parse(await (await import('node:fs/promises')).readFile(configPath, 'utf8'));
  const result = await pruneUnapprovedFilterArtifacts({ config, outputDir });
  process.stdout.write('Removed unapproved filter artifacts: ' + result.removed.length + '\n');
  for (const item of result.removed) process.stdout.write('Removed ' + item + '\n');
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => {
    process.stderr.write(error.message + '\n');
    process.exitCode = 1;
  });
}
