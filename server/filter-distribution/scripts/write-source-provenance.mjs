import { createHash, sign as rsaSign } from 'node:crypto';
import { mkdir, open, readFile, rename, rm } from 'node:fs/promises';
import path from 'node:path';
import { randomUUID } from 'node:crypto';

const PROVENANCE_FILE = 'sources.provenance.json';
const SIGNATURE_FILE = 'sources.provenance.sig';

async function atomicWrite(filePath, bytes) {
  await mkdir(path.dirname(filePath), { recursive: true });
  const temporary = `${filePath}.${randomUUID()}.tmp`;
  let handle;
  try {
    handle = await open(temporary, 'wx', 0o644);
    await handle.writeFile(bytes);
    await handle.sync();
    await handle.close();
    handle = undefined;
    await rename(temporary, filePath);
  } finally {
    if (handle) await handle.close();
    await rm(temporary, { force: true });
  }
}

export async function writeSourceProvenance({ staged, published, outputDir, signingKey, generatedAt }) {
  if (!Array.isArray(staged) || !Array.isArray(published) || staged.length !== published.length) {
    throw new Error('Provenance requires a one-to-one staged and published source list.');
  }
  const sources = [];
  for (let index = 0; index < staged.length; index += 1) {
    const item = staged[index];
    const result = published[index];
    if (!item?.source || !result || item.source.id !== result.sourceId ||
        !/^[a-f0-9]{40,64}$/i.test(item.source.upstreamCommitSha || '')) {
      throw new Error('Provenance source identity does not match its published artifact.');
    }
    const artifactBytes = await readFile(result.filterPath);
    const artifactSha256 = createHash('sha256').update(artifactBytes).digest('hex');
    if (artifactSha256 !== item.digest || artifactSha256 !== result.sha256) {
      throw new Error(`Published filter hash does not match staged upstream bytes for ${item.source.id}.`);
    }
    sources.push({
      sourceId: item.source.id,
      sourceType: item.registry ? 'registry-immutable-git' : 'direct-immutable-git',
      sourceUrl: item.source.url,
      upstreamRepository: item.source.upstreamRepository,
      upstreamVersion: item.source.upstreamVersion,
      upstreamCommitSha: item.source.upstreamCommitSha.toLowerCase(),
      license: { id: item.source.licenseId, url: item.source.licenseUrl },
      compliance: {
        thirdPartyProvenanceReviewed: item.source.thirdPartyProvenanceReviewed,
        complianceEvidenceRef: item.source.complianceEvidenceRef,
        redistributionApproved: item.source.redistributionApproved,
        redistributionApprovalRef: item.source.redistributionApprovalRef
      },
      input: { sha256: item.digest, bytes: item.digestBytes ?? artifactBytes.length },
      transformation: item.registry ? {
        id: 'hostlistsregistry-compiled-asset',
        version: item.registry.compilerVersion,
        description: 'Pinned compiled Registry asset produced by ' + item.registry.compilerName + '; Guardian performs no additional content transformation.'
      } : {
        id: 'identity-utf8',
        version: '1',
        description: 'No content transformation; the exact validated upstream bytes are published.'
      },
      artifact: {
        path: path.relative(outputDir, result.filterPath).split(path.sep).join('/'),
        sha256: artifactSha256,
        bytes: artifactBytes.length,
        ruleCount: item.ruleCount
      },
      registry: item.registry ? { used: true, ...item.registry } : { used: false }
    });
  }
  sources.sort((a, b) => a.sourceId.localeCompare(b.sourceId));
  const document = {
    schemaVersion: 1,
    generatedAt: generatedAt.toISOString(),
    sourceCount: sources.length,
    sources
  };
  const bytes = Buffer.from(JSON.stringify(document, null, 2) + '\n', 'utf8');
  const signature = rsaSign('RSA-SHA256', bytes, signingKey).toString('base64') + '\n';
  await atomicWrite(path.join(outputDir, PROVENANCE_FILE), bytes);
  await atomicWrite(path.join(outputDir, SIGNATURE_FILE), Buffer.from(signature, 'ascii'));
  return { provenancePath: path.join(outputDir, PROVENANCE_FILE), signaturePath: path.join(outputDir, SIGNATURE_FILE), sourceCount: sources.length };
}
