import { createHash, createPublicKey, verify as rsaVerify } from 'node:crypto';
import { readFile, readdir, lstat } from 'node:fs/promises';
import path from 'node:path';

const FILE = 'sources.provenance.json';
const SIG = 'sources.provenance.sig';

export async function verifySourceProvenance({ config, outputDir }) {
  if (!config || !Array.isArray(config.sources)) throw new Error('Approved source config must contain a sources array.');
  const root = path.resolve(outputDir);
  const names = await readdir(root);
  const hasDocument = names.includes(FILE);
  const hasSignature = names.includes(SIG);
  if (config.sources.length === 0) {
    if (hasDocument || hasSignature) throw new Error('Stale third-party provenance remains when no third-party source is approved.');
    return { verifiedSourceCount: 0 };
  }
  if (!hasDocument || !hasSignature) throw new Error('Signed source provenance document and signature are required.');
  const [documentBytes, signatureText, keyText] = await Promise.all([
    readFile(path.join(root, FILE)),
    readFile(path.join(root, SIG), 'ascii'),
    readFile(path.join(root, 'guardian-filter-public-key.x509.b64'), 'ascii')
  ]);
  const publicKey = createPublicKey({ key: Buffer.from(keyText.trim(), 'base64'), format: 'der', type: 'spki' });
  const signature = Buffer.from(signatureText.trim(), 'base64');
  if (!rsaVerify('RSA-SHA256', documentBytes, publicKey, signature)) {
    throw new Error('Source provenance RSA signature verification failed.');
  }
  const document = JSON.parse(documentBytes.toString('utf8'));
  if (document.schemaVersion !== 1 || !Number.isSafeInteger(document.sourceCount) ||
      document.sourceCount !== config.sources.length || !Array.isArray(document.sources) ||
      document.sources.length !== config.sources.length || !Number.isFinite(Date.parse(document.generatedAt))) {
    throw new Error('Source provenance document schema or source count is invalid.');
  }
  const expected = new Map(config.sources.map(source => [source.id.toLowerCase(), source]));
  const seen = new Set();
  for (const source of document.sources) {
    const id = source?.sourceId;
    const approved = expected.get(id);
    if (!approved || seen.has(id)) throw new Error('Provenance contains an unapproved or duplicate source: ' + id);
    seen.add(id);
    const registryMode = approved.registry !== undefined;
    const expectedRegistry = approved.registry;
    if (source.sourceType !== (registryMode ? 'registry-immutable-git' : 'direct-immutable-git') ||
        source.sourceUrl !== approved.url ||
        source.upstreamRepository !== approved.upstreamRepository ||
        source.upstreamVersion !== approved.upstreamVersion ||
        source.upstreamCommitSha !== approved.upstreamCommitSha.toLowerCase() ||
        source.license?.id !== approved.licenseId ||
        source.license?.url !== approved.licenseUrl ||
        source.compliance?.thirdPartyProvenanceReviewed !== true ||
        source.compliance?.complianceEvidenceRef !== approved.complianceEvidenceRef ||
        source.compliance?.redistributionApproved !== true ||
        source.compliance?.redistributionApprovalRef !== approved.redistributionApprovalRef ||
        source.transformation?.id !== (registryMode ? 'hostlistsregistry-compiled-asset' : 'identity-utf8') ||
        source.transformation?.version !== (registryMode ? source.registry?.compilerVersion : '1') ||
        (registryMode && (source.registry.compilerName !== '@adguard/hostlist-compiler' ||
          !/^[0-9][A-Za-z0-9.+-]*$/.test(source.registry.compilerVersion || ''))) ||
        source.registry?.used !== registryMode ||
        (registryMode && (source.registry.repository !== expectedRegistry.repository ||
          source.registry.commitSha !== expectedRegistry.commitSha.toLowerCase() ||
          source.registry.metadataPath !== expectedRegistry.metadataPath ||
          source.registry.metadataSha256 !== expectedRegistry.metadataSha256.toLowerCase() ||
          source.registry.filterId !== expectedRegistry.filterId ||
          source.registry.filterKey !== expectedRegistry.filterKey ||
          source.registry.assetPath !== expectedRegistry.assetPath ||
          source.registry.metadataUrl !== expectedRegistry.metadataUrl ||
          source.registry.assetUrl !== expectedRegistry.assetUrl)) ||
        !/^[a-f0-9]{64}$/.test(source.artifact?.sha256 || '') ||
        source.artifact.sha256 !== source.input?.sha256 ||
        !Number.isSafeInteger(source.artifact.bytes) || source.artifact.bytes < 1 ||
        !Number.isSafeInteger(source.input?.bytes) || source.input.bytes !== source.artifact.bytes ||
        !Number.isSafeInteger(source.artifact.ruleCount) || source.artifact.ruleCount < approved.minimumRules) {
      throw new Error('Provenance metadata does not match the approved source: ' + id);
    }
    const artifactPath = path.resolve(root, source.artifact.path);
    const relative = path.relative(root, artifactPath);
    if (!relative || relative.startsWith('..') || path.isAbsolute(relative)) {
      throw new Error('Provenance artifact path escapes the distribution directory: ' + id);
    }
    const info = await lstat(artifactPath);
    if (!info.isFile() || info.isSymbolicLink()) throw new Error('Provenance artifact is not a regular file: ' + id);
    const artifactBytes = await readFile(artifactPath);
    const digest = createHash('sha256').update(artifactBytes).digest('hex');
    if (digest !== source.artifact.sha256 || artifactBytes.length !== source.artifact.bytes) {
      throw new Error('Provenance artifact hash or byte count mismatch: ' + id);
    }
    if (registryMode) {
      const compiler = /^!\\s*Compiled by @adguard\\/hostlist-compiler v([0-9][A-Za-z0-9.+-]*)\\s*$/m.exec(artifactBytes.toString('utf8'));
      if (!compiler || compiler[1] !== source.registry.compilerVersion) {
        throw new Error('Registry compiler version does not match the final compiled asset header: ' + id);
      }
    }
    const ruleCount = artifactBytes.toString('utf8').split(/\r?\n/).filter(line => {
      const value = line.trim();
      return value && !value.startsWith('!') && !value.startsWith('#') &&
        !value.startsWith('[') && !value.startsWith('@@');
    }).length;
    if (ruleCount !== source.artifact.ruleCount) {
      throw new Error('Provenance rule count does not match final artifact bytes: ' + id);
    }
    const manifest = (await readFile(path.join(root, id + '.manifest'), 'utf8')).trim().split(/\r?\n/);
    const fields = Object.fromEntries(manifest.map(line => {
      const index = line.indexOf('=');
      if (index < 1) throw new Error('Malformed source manifest: ' + id);
      return [line.slice(0, index), line.slice(index + 1)];
    }));
    if (fields.sourceId !== id || fields.sha256 !== digest ||
        !source.artifact.path.endsWith('/' + fields.sourceVersion + '.txt')) {
      throw new Error('Source manifest does not match provenance artifact: ' + id);
    }
  }
  if (seen.size !== expected.size) throw new Error('Provenance is missing one or more approved sources.');
  return { verifiedSourceCount: seen.size };
}
