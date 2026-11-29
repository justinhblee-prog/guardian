import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, verify as rsaVerify } from 'node:crypto';
import { createFilterManifestRuntime } from '../src/filter-manifest-runtime.mjs';

const commit = 'a'.repeat(40);
const sourceContent = Buffer.from('||ads.example^\n||tracker.example^\n', 'utf8');

function makeKeys() {
  const pair = generateKeyPairSync('rsa', { modulusLength: 2048 });
  return {
    privatePem: pair.privateKey.export({ type: 'pkcs8', format: 'pem' }).toString(),
    publicKey: pair.publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
    publicObject: pair.publicKey
  };
}

function makeSource(overrides = {}) {
  return {
    id: 'guardian_custom',
    url: `https://raw.githubusercontent.com/example/guardian-filter/${commit}/rules.txt`,
    minimumRules: 2,
    licenseId: 'Guardian-Owner-Created',
    licenseUrl: `https://github.com/example/guardian-filter/blob/${commit}/LICENSE`,
    upstreamRepository: 'https://github.com/example/guardian-filter',
    upstreamCommitSha: commit,
    upstreamVersion: 'v1.0.0',
    redistributionApproved: true,
    redistributionApprovalRef: 'docs/compliance/guardian-custom-filter-approval.md',
    thirdPartyProvenanceReviewed: true,
    complianceEvidenceRef: 'docs/compliance/guardian-custom-filter-approval.md',
    ...overrides
  };
}

function makePool() {
  let row = null;
  const client = {
    async query(sql, params = []) {
      if (sql === 'BEGIN' || sql === 'COMMIT' || sql === 'ROLLBACK') return { rows: [] };
      if (sql.includes('pg_advisory_xact_lock')) return { rows: [] };
      if (sql.startsWith('SELECT source_version')) return { rows: row ? [{ ...row }] : [] };
      if (sql.startsWith('INSERT INTO guardian_filter_manifests')) {
        row = {
          source_id: params[0],
          source_version: params[1],
          generated_at: params[2],
          sha256: params[3],
          bytes: params[4],
          rule_count: params[5]
        };
        return { rows: [] };
      }
      return { rows: [] };
    },
    release() {}
  };
  return {
    async connect() { return client; },
    async query() { return { rows: [] }; },
    get row() { return row; }
  };
}

function makeResponse() {
  return {
    statusCode: 0,
    headers: {},
    body: Buffer.alloc(0),
    writeHead(status, headers) {
      this.statusCode = status;
      this.headers = headers;
      return this;
    },
    end(body = '') {
      this.body = Buffer.isBuffer(body) ? body : Buffer.from(body);
      return this;
    }
  };
}

function makeRuntime({ source = makeSource(), content = sourceContent, now = () => 1_800_000_000_000, keys = makeKeys() } = {}) {
  const pool = makePool();
  const environment = {
    GUARDIAN_FILTER_API_BASE_URL: 'https://guardianapi.example',
    GUARDIAN_FILTER_SIGNING_PRIVATE_KEY: keys.privatePem,
    GUARDIAN_MANIFEST_PUBLIC_KEY: keys.publicKey,
    GUARDIAN_FILTER_SOURCES_JSON: JSON.stringify({ sources: [source] })
  };
  const runtime = createFilterManifestRuntime(environment, {
    pool,
    now,
    fetchImpl: async url => {
      assert.equal(url, source.url);
      return new Response(content, { status: 200, headers: { 'content-length': String(content.length) } });
    }
  });
  return { runtime, keys, pool, source, call: async (path, address = '127.0.0.1') => {
    const res = makeResponse();
    const req = { method: 'GET', headers: {}, socket: { remoteAddress: address } };
    const handled = await runtime.handle(req, res, new URL(path, 'https://guardianapi.example'));
    assert.equal(handled, true);
    return res;
  } };
}

test('approved pinned source returns an RSA-SHA256 signed manifest and matching content', async () => {
  const fixture = makeRuntime();
  const manifest = await fixture.call('/v1/filters/guardian_custom.manifest');
  assert.equal(manifest.statusCode, 200);
  const signature = Buffer.from(manifest.headers['x-guardian-signature'], 'base64');
  assert.ok(rsaVerify('RSA-SHA256', manifest.body, fixture.keys.publicObject, signature));

  const values = Object.fromEntries(manifest.body.toString('utf8').trim().split('\n').map(line => {
    const index = line.indexOf('=');
    return [line.slice(0, index), line.slice(index + 1)];
  }));
  assert.equal(values.sourceId, 'guardian_custom');
  assert.equal(values.sourceVersion, commit);
  assert.equal(values.sha256, createHash('sha256').update(sourceContent).digest('hex'));
  assert.equal(values.url, `https://guardianapi.example/v1/filters/guardian_custom/${commit}.txt`);

  const content = await fixture.call(`/v1/filters/guardian_custom/${commit}.txt`);
  assert.equal(content.statusCode, 200);
  assert.deepEqual(content.body, sourceContent);
});

test('unapproved sources are never exposed by the public manifest service', async () => {
  const fixture = makeRuntime({ source: makeSource({ redistributionApproved: false }) });
  const response = await fixture.call('/v1/filters/guardian_custom.manifest');
  assert.equal(response.statusCode, 404);
  assert.equal(response.body.toString('utf8'), JSON.stringify({ error: 'filter_source_not_approved' }));
});

test('manifest signing fails closed when the configured public key does not match', async () => {
  const keys = makeKeys();
  const other = makeKeys();
  const fixture = makeRuntime({ keys: { ...keys, publicKey: other.publicKey } });
  const response = await fixture.call('/v1/filters/guardian_custom.manifest');
  assert.equal(response.statusCode, 503);
  assert.equal(response.body.toString('utf8'), JSON.stringify({ error: 'filter_manifest_unavailable' }));
});

test('an immutable source version cannot change content after its first manifest', async () => {
  const keys = makeKeys();
  const pool = makePool();
  let content = sourceContent;
  const source = makeSource();
  const runtime = createFilterManifestRuntime({
    GUARDIAN_FILTER_API_BASE_URL: 'https://guardianapi.example',
    GUARDIAN_FILTER_SIGNING_PRIVATE_KEY: keys.privatePem,
    GUARDIAN_MANIFEST_PUBLIC_KEY: keys.publicKey,
    GUARDIAN_FILTER_SOURCES_JSON: JSON.stringify({ sources: [source] })
  }, {
    pool,
    now: () => 1_800_000_000_000,
    fetchImpl: async () => new Response(content, { status: 200, headers: { 'content-length': String(content.length) } })
  });
  const call = async () => {
    const res = makeResponse();
    await runtime.handle({ method: 'GET', headers: {}, socket: { remoteAddress: '127.0.0.2' } }, res,
      new URL('/v1/filters/guardian_custom.manifest', 'https://guardianapi.example'));
    return res;
  };
  assert.equal((await call()).statusCode, 200);
  content = Buffer.from('||changed.example^\n||tracker.example^\n', 'utf8');
  const changed = await call();
  assert.equal(changed.statusCode, 409);
  assert.equal(changed.body.toString('utf8'), JSON.stringify({ error: 'filter_source_version_content_changed' }));
});

test('clock rollback beyond the accepted skew fails closed', async () => {
  const keys = makeKeys();
  const pool = makePool();
  let currentTime = 1_800_000_000_000;
  const runtime = createFilterManifestRuntime({
    GUARDIAN_FILTER_API_BASE_URL: 'https://guardianapi.example',
    GUARDIAN_FILTER_SIGNING_PRIVATE_KEY: keys.privatePem,
    GUARDIAN_MANIFEST_PUBLIC_KEY: keys.publicKey,
    GUARDIAN_FILTER_SOURCES_JSON: JSON.stringify({ sources: [makeSource()] })
  }, {
    pool,
    now: () => currentTime,
    fetchImpl: async () => new Response(sourceContent, { status: 200, headers: { 'content-length': String(sourceContent.length) } })
  });
  const call = async () => {
    const res = makeResponse();
    await runtime.handle({ method: 'GET', headers: {}, socket: { remoteAddress: '127.0.0.3' } }, res,
      new URL('/v1/filters/guardian_custom.manifest', 'https://guardianapi.example'));
    return res;
  };
  assert.equal((await call()).statusCode, 200);
  currentTime -= 20 * 60_000;
  const rolledBack = await call();
  assert.equal(rolledBack.statusCode, 503);
});
