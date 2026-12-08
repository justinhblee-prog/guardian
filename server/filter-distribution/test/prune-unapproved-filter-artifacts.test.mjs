import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { pruneUnapprovedFilterArtifacts } from '../scripts/prune-unapproved-filter-artifacts.mjs';

test('removes public payload for unapproved sources while retaining approved and first-party data', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-filter-prune-'));
  try {
    await mkdir(path.join(root, 'filters', 'unapproved'), { recursive: true });
    await mkdir(path.join(root, 'filters', 'approved'), { recursive: true });
    await mkdir(path.join(root, 'filters', 'guardian_core'), { recursive: true });
    const files = [
      'unapproved.manifest',
      'unapproved.v1.123.sig',
      'approved.manifest',
      'approved.v1.123.sig',
      'guardian_core.manifest',
      'guardian_core.v1.123.sig',
      'filters/unapproved/v1.txt',
      'filters/approved/v1.txt',
      'filters/guardian_core/v1.txt'
    ];
    for (const file of files) {
      const target = path.join(root, file);
      await mkdir(path.dirname(target), { recursive: true });
      await writeFile(target, 'payload');
    }

    const result = await pruneUnapprovedFilterArtifacts({
      config: { sources: [{ id: 'approved' }] },
      outputDir: root
    });

    assert.ok(result.removed.includes('unapproved.manifest'));
    assert.ok(result.removed.includes('unapproved.v1.123.sig'));
    assert.ok(result.removed.includes('filters/unapproved'));
    await assert.rejects(readFile(path.join(root, 'unapproved.manifest')));
    await assert.rejects(readFile(path.join(root, 'unapproved.v1.123.sig')));
    await assert.rejects(readFile(path.join(root, 'filters/unapproved/v1.txt')));
    for (const file of ['approved.manifest', 'approved.v1.123.sig', 'filters/approved/v1.txt',
      'guardian_core.manifest', 'guardian_core.v1.123.sig', 'filters/guardian_core/v1.txt']) {
      assert.equal(await readFile(path.join(root, file), 'utf8'), 'payload');
    }
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

test('does not follow a symbolic-link output root', async () => {
  const parent = await mkdtemp(path.join(os.tmpdir(), 'guardian-filter-prune-link-'));
  const real = path.join(parent, 'real');
  const link = path.join(parent, 'link');
  try {
    await mkdir(real);
    const { symlink } = await import('node:fs/promises');
    await symlink(real, link, 'dir');
    await assert.rejects(
      pruneUnapprovedFilterArtifacts({ config: { sources: [] }, outputDir: link }),
      /real directory/
    );
  } finally {
    await rm(parent, { recursive: true, force: true });
  }
});

test('rejects reserved and malformed source identifiers', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-filter-prune-id-'));
  try {
    await assert.rejects(
      pruneUnapprovedFilterArtifacts({ config: { sources: [{ id: 'GUARDIAN_CORE' }] }, outputDir: root }),
      /reserved/
    );
    await assert.rejects(
      pruneUnapprovedFilterArtifacts({ config: { sources: [{ id: '../escape' }] }, outputDir: root }),
      /invalid source id/
    );
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

test('approved third-party source ids are canonicalized before pruning', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'guardian-filter-prune-case-'));
  try {
    await writeFile(path.join(root, 'partner.manifest'), 'payload');
    await assert.doesNotReject(pruneUnapprovedFilterArtifacts({
      config: { sources: [{ id: 'Partner' }] },
      outputDir: root
    }));
    assert.equal(await readFile(path.join(root, 'partner.manifest'), 'utf8'), 'payload');
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});
