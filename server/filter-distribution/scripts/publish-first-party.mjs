import { createHash, createPrivateKey, createPublicKey } from 'node:crypto';
import { mkdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { publishManifest } from './publish-manifest.mjs';

export const GUARDIAN_BASE_SOURCE_ID = 'guardian_base';
export const GUARDIAN_BASE_MINIMUM_RULES = 10;
export const GUARDIAN_FILTER_BASE_URL =
  'https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/';

function parseGuardianOwnedRules(bytes) {
  const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  if (!bytes.length || bytes.length > 10 * 1024 * 1024 || text.includes('\u0000')) {
    throw new Error('Guardian-owned filter must be a non-empty UTF-8 file no larger than 10 MiB.');
  }

  let blockCount = 0;
  let allowCount = 0;
  const seen = new Set();
  for (const [index, rawLine] of text.split(/\r?\n/).entries()) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#') || line.startsWith('!')) continue;
    const match = /^(block|allow)=([a-z0-9.-]{1,253})$/i.exec(line);
    if (!match) throw new Error(`Unsupported Guardian-owned rule at line ${index + 1}.`);
    const domain = match[2].toLowerCase();
    const labels = domain.split('.');
    if (labels.length < 2 || labels.some(label =>
      label.length < 1 || label.length > 63 ||
      !/^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/i.test(label)
    )) {
      throw new Error(`Invalid domain in Guardian-owned rule at line ${index + 1}.`);
    }
    const canonical = `${match[1].toLowerCase()}=${domain}`;
    if (seen.has(canonical)) throw new Error(`Duplicate Guardian-owned rule at line ${index + 1}.`);
    seen.add(canonical);
    if (match[1].toLowerCase() === 'block') blockCount += 1;
    else allowCount += 1;
  }

  if (blockCount < GUARDIAN_BASE_MINIMUM_RULES) {
    throw new Error(
      `Guardian-owned filter has ${blockCount} block rules; minimum is ${GUARDIAN_BASE_MINIMUM_RULES}.`
    );
  }
  return { text, blockCount, allowCount };
}

export async function publishGuardianOwnedFilter({
  sourcePath,
  outputDir,
  commitSha,
  env = process.env
}) {
  if (typeof commitSha !== 'string' || !/^[a-f0-9]{40,64}$/i.test(commitSha)) {
    throw new Error('A full immutable Git commit SHA is required for the Guardian-owned source version.');
  }
  const privateKeyText = env.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY;
  const expectedPublicKey = env.GUARDIAN_MANIFEST_PUBLIC_KEY?.trim().replace(/\s+/g, '');
  if (typeof privateKeyText !== 'string' || !privateKeyText.trim()) {
    throw new Error('GUARDIAN_FILTER_SIGNING_PRIVATE_KEY is required.');
  }
  if (!expectedPublicKey) {
    throw new Error('GUARDIAN_MANIFEST_PUBLIC_KEY is required.');
  }

  const bytes = await readFile(sourcePath);
  const { blockCount, allowCount } = parseGuardianOwnedRules(bytes);
  const privateKey = createPrivateKey(privateKeyText.replace(/\\n/g, '\n'));
  const modulusBits = privateKey.asymmetricKeyDetails?.modulusLength ?? 0;
  if (privateKey.asymmetricKeyType !== 'rsa' || modulusBits < 2048 || modulusBits > 4096) {
    throw new Error('Guardian filter signing key must be RSA 2048-4096 bits.');
  }
  const publicKey = createPublicKey(privateKey).export({
    type: 'spki',
    format: 'der'
  }).toString('base64');
  if (publicKey !== expectedPublicKey) {
    throw new Error('Guardian filter signing key does not match the Android pinned manifest public key.');
  }

  await mkdir(outputDir, { recursive: true });
  const sourceVersion = `guardian-${commitSha.slice(0, 12).toLowerCase()}`;
  const published = await publishManifest({
    'source-id': GUARDIAN_BASE_SOURCE_ID,
    'source-version': sourceVersion,
    input: sourcePath,
    'base-url': GUARDIAN_FILTER_BASE_URL,
    'minimum-rules': String(GUARDIAN_BASE_MINIMUM_RULES),
    'output-dir': outputDir,
    'public-key-out': path.join(outputDir, 'guardian-filter-public-key.x509.b64')
  }, env);

  return {
    sourceId: GUARDIAN_BASE_SOURCE_ID,
    sourceVersion,
    blockCount,
    allowCount,
    bytes: bytes.length,
    sha256: createHash('sha256').update(bytes).digest('hex'),
    manifestPath: published.manifestPath,
    signaturePath: published.signaturePath,
    publicKeySha256: createHash('sha256').update(Buffer.from(publicKey, 'base64')).digest('hex')
  };
}

async function main() {
  const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..');
  const sourcePath = path.join(repoRoot, 'shared', 'filter_rules.txt');
  const outputDir = path.resolve(process.env.GUARDIAN_FILTER_OUTPUT_DIR || path.join(
    repoRoot, 'server', 'filter-distribution', 'dist'
  ));
  const result = await publishGuardianOwnedFilter({
    sourcePath,
    outputDir,
    commitSha: process.env.GITHUB_SHA,
    env: process.env
  });
  process.stdout.write(JSON.stringify(result, null, 2) + '\n');
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch(error => {
    process.stderr.write(`Guardian first-party filter publish failed: ${error.message}\n`);
    process.exitCode = 1;
  });
}
