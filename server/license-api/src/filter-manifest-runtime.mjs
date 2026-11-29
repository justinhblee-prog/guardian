import {
  createHash,
  createPrivateKey,
  createPublicKey,
  sign as rsaSign
} from 'node:crypto';

const MAX_FILTER_BYTES = 10 * 1024 * 1024;
const MAX_SOURCE_RULES = 2_000_000;
const MAX_CLOCK_SKEW_SECONDS = 10 * 60;
const RATE_WINDOW_MS = 60_000;
const RATE_LIMIT_PER_SOURCE = 30;
const rateBuckets = new Map();

function fail(status, code) {
  const error = new Error(code);
  error.status = status;
  throw error;
}

function cleanHttpsUrl(value) {
  if (typeof value !== 'string' || !value.trim()) return null;
  try {
    const url = new URL(value);
    if (url.protocol !== 'https:' || !url.hostname || url.username || url.password ||
        url.search || url.hash) return null;
    return url;
  } catch {
    return null;
  }
}

function sourceUrlPinsCommit(source) {
  if (!/^[a-f0-9]{40,64}$/i.test(source.upstreamCommitSha || '')) return false;
  const sourceUrl = cleanHttpsUrl(source.url);
  const repositoryUrl = cleanHttpsUrl(source.upstreamRepository);
  if (!sourceUrl || !repositoryUrl || repositoryUrl.hostname.toLowerCase() !== 'github.com') return false;
  const repositoryParts = repositoryUrl.pathname.split('/').filter(Boolean);
  const sourceParts = sourceUrl.pathname.split('/').filter(Boolean);
  if (repositoryParts.length !== 2) return false;
  const owner = repositoryParts[0].toLowerCase();
  const repository = repositoryParts[1].replace(/\.git$/i, '').toLowerCase();
  const revision = source.upstreamCommitSha.toLowerCase();
  if (sourceUrl.hostname.toLowerCase() === 'raw.githubusercontent.com') {
    return sourceParts.length >= 4 &&
      sourceParts[0].toLowerCase() === owner &&
      sourceParts[1].toLowerCase() === repository &&
      sourceParts[2].toLowerCase() === revision;
  }
  if (sourceUrl.hostname.toLowerCase() === 'cdn.jsdelivr.net') {
    return sourceParts.length >= 4 &&
      sourceParts[0] === 'gh' &&
      sourceParts[1].toLowerCase() === owner &&
      sourceParts[2].toLowerCase() === repository + '@' + revision;
  }
  return false;
}

function validateApprovedSource(source) {
  const id = typeof source?.id === 'string' ? source.id : '';
  if (!/^[A-Za-z0-9_-]{1,64}$/.test(id)) return null;
  if (source.redistributionApproved !== true || source.thirdPartyProvenanceReviewed !== true) return null;
  if (typeof source.licenseId !== 'string' || !/^[A-Za-z0-9.+-]{1,64}$/.test(source.licenseId) ||
      !cleanHttpsUrl(source.licenseUrl) || !cleanHttpsUrl(source.upstreamRepository) ||
      !sourceUrlPinsCommit(source) ||
      typeof source.upstreamVersion !== 'string' ||
      !/^[A-Za-z0-9._+-]{1,128}$/.test(source.upstreamVersion) ||
      /^(rolling(?:-unpinned)?|unpinned|latest|main|master|head)$/i.test(source.upstreamVersion) ||
      !Number.isSafeInteger(source.minimumRules) || source.minimumRules < 1 ||
      typeof source.redistributionApprovalRef !== 'string' ||
      !/^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$/.test(source.redistributionApprovalRef) ||
      typeof source.complianceEvidenceRef !== 'string' ||
      !/^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$/.test(source.complianceEvidenceRef)) {
    throw new Error('approved_filter_source_configuration_invalid');
  }
  const sourceUrl = cleanHttpsUrl(source.url);
  if (!sourceUrl || !['raw.githubusercontent.com', 'cdn.jsdelivr.net'].includes(sourceUrl.hostname.toLowerCase())) {
    throw new Error('approved_filter_source_host_not_allowed');
  }
  return Object.freeze({
    id,
    url: sourceUrl.toString(),
    minimumRules: source.minimumRules,
    licenseId: source.licenseId,
    licenseUrl: cleanHttpsUrl(source.licenseUrl).toString(),
    upstreamRepository: cleanHttpsUrl(source.upstreamRepository).toString(),
    upstreamCommitSha: source.upstreamCommitSha.toLowerCase(),
    sourceVersion: source.upstreamCommitSha.toLowerCase(),
    redistributionApprovalRef: source.redistributionApprovalRef,
    complianceEvidenceRef: source.complianceEvidenceRef
  });
}

function parseApprovedSources(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return new Map();
  let parsed;
  try { parsed = JSON.parse(raw); } catch { throw new Error('filter_sources_json_invalid'); }
  if (!parsed || typeof parsed !== 'object' || !Array.isArray(parsed.sources)) {
    throw new Error('filter_sources_config_invalid');
  }
  const sources = new Map();
  for (const candidate of parsed.sources) {
    const source = validateApprovedSource(candidate);
    if (!source) continue;
    if (sources.has(source.id)) throw new Error('filter_source_id_duplicate');
    sources.set(source.id, source);
  }
  return sources;
}

function signerFromEnvironment(environment) {
  const privateText = environment.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY;
  const expectedPublic = String(environment.GUARDIAN_MANIFEST_PUBLIC_KEY || '').trim().replace(/\s+/g, '');
  if (typeof privateText !== 'string' || !privateText.trim() || !expectedPublic) {
    throw new Error('filter_manifest_signer_not_configured');
  }
  const privateKey = createPrivateKey(privateText.replace(/\\n/g, '\n'));
  const bits = privateKey.asymmetricKeyDetails?.modulusLength ?? 0;
  if (privateKey.asymmetricKeyType !== 'rsa' || bits < 2048 || bits > 4096) {
    throw new Error('filter_manifest_signer_invalid');
  }
  const actualPublic = createPublicKey(privateKey)
    .export({ type: 'spki', format: 'der' })
    .toString('base64');
  if (actualPublic !== expectedPublic) throw new Error('filter_manifest_signer_key_mismatch');
  return privateKey;
}

async function readBoundedResponse(response) {
  const contentLength = Number(response.headers.get('content-length') || 0);
  if (contentLength > MAX_FILTER_BYTES) fail(413, 'filter_source_too_large');
  if (!response.body?.getReader) {
    const bytes = Buffer.from(await response.arrayBuffer());
    if (bytes.length < 1 || bytes.length > MAX_FILTER_BYTES) fail(413, 'filter_source_size_invalid');
    return bytes;
  }
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > MAX_FILTER_BYTES) {
      await reader.cancel().catch(() => {});
      fail(413, 'filter_source_too_large');
    }
    chunks.push(Buffer.from(value));
  }
  if (total < 1) fail(502, 'filter_source_empty');
  return Buffer.concat(chunks, total);
}

function countRules(bytes) {
  const text = bytes.toString('utf8');
  if (text.includes('\u0000')) fail(502, 'filter_source_contains_nul');
  const count = text.split(/\r?\n/).reduce((total, raw) => {
    const line = raw.trim();
    if (!line || line.startsWith('#') || line.startsWith('!') ||
        line.startsWith('//') || line.startsWith('[')) return total;
    return total + 1;
  }, 0);
  if (count > MAX_SOURCE_RULES) fail(413, 'filter_source_rule_count_too_large');
  return count;
}

function rateLimit(req, sourceId, now) {
  const address = String(req.socket?.remoteAddress || req.headers?.['x-real-ip'] || 'unknown').slice(0, 128);
  const key = address + ':' + sourceId;
  const bucket = rateBuckets.get(key);
  if (!bucket || now - bucket.startedAt >= RATE_WINDOW_MS) {
    rateBuckets.set(key, { startedAt: now, count: 1 });
  } else {
    bucket.count += 1;
    if (bucket.count > RATE_LIMIT_PER_SOURCE) fail(429, 'filter_manifest_rate_limited');
  }
  if (rateBuckets.size > 10_000) {
    for (const [entry, value] of rateBuckets) {
      if (now - value.startedAt >= RATE_WINDOW_MS) rateBuckets.delete(entry);
    }
  }
}

function manifestBytesFor(source, generatedAt, baseUrl, bytes) {
  const sha256 = createHash('sha256').update(bytes).digest('hex');
  const url = baseUrl + '/v1/filters/' + source.id + '/' + source.sourceVersion + '.txt';
  const text = [
    'manifestVersion=1',
    'generatedAt=' + generatedAt,
    'sourceId=' + source.id,
    'sourceVersion=' + source.sourceVersion,
    'url=' + url,
    'sha256=' + sha256,
    'minimumRules=' + source.minimumRules
  ].join('\n') + '\n';
  const manifestBytes = Buffer.from(text, 'utf8');
  if (manifestBytes.length > 16 * 1024) fail(500, 'filter_manifest_too_large');
  return { manifestBytes, sha256 };
}

export function createFilterManifestRuntime(environment = process.env, options = {}) {
  const fetchImpl = options.fetchImpl || globalThis.fetch;
  const now = options.now || Date.now;
  const pool = options.pool;
  const cache = new Map();
  const inflight = new Map();
  const cacheTtlMs = Math.min(15 * 60_000, Math.max(30_000, Number(environment.GUARDIAN_FILTER_MANIFEST_CACHE_MS) || 5 * 60_000));
  const apiBase = cleanHttpsUrl(environment.GUARDIAN_FILTER_API_BASE_URL || environment.GUARDIAN_LICENSE_API_BASE_URL);
  const baseUrl = apiBase?.toString().replace(/\/$/, '') || '';

  function getSources() {
    return parseApprovedSources(environment.GUARDIAN_FILTER_SOURCES_JSON);
  }

  async function fetchSource(source) {
    const response = await fetchImpl(source.url, {
      method: 'GET',
      redirect: 'error',
      signal: AbortSignal.timeout(15_000),
      headers: { 'User-Agent': 'Guardian-Filter-Manifest-Service/1.0', 'Accept': 'text/plain, application/octet-stream' }
    });
    if (!response.ok) fail(502, 'filter_source_upstream_http_' + response.status);
    const contentType = response.headers.get('content-type') || '';
    if (/text\\/html/i.test(contentType)) fail(502, 'filter_source_html_response');
    const bytes = await readBoundedResponse(response);
    const ruleCount = countRules(bytes);
    if (ruleCount < source.minimumRules) fail(502, 'filter_source_below_minimum_rules');
    return { bytes, ruleCount, sha256: createHash('sha256').update(bytes).digest('hex') };
  }

  async function createSnapshot(sourceId) {
    const sources = getSources();
    const source = sources.get(sourceId);
    if (!source) fail(404, 'filter_source_not_approved');
    if (!baseUrl) fail(503, 'filter_manifest_base_url_not_configured');
    if (!pool) fail(503, 'filter_manifest_database_unavailable');
    const privateKey = signerFromEnvironment(environment);
    const fetched = await fetchSource(source);
    const client = await pool.connect();
    let generatedAt;
    try {
      await client.query('BEGIN');
      await client.query("SELECT pg_advisory_xact_lock(hashtextextended($1, 0))", ['guardian_filter_manifest:' + sourceId]);
      const previous = await client.query(
        'SELECT source_version, generated_at, sha256 FROM guardian_filter_manifests WHERE source_id=$1 FOR UPDATE',
        [sourceId]
      );
      const row = previous.rows[0];
      if (row && row.source_version === source.sourceVersion && row.sha256 !== fetched.sha256) {
        throw Object.assign(new Error('filter_source_version_content_changed'), { status: 409 });
      }
      const currentEpoch = Math.floor(now() / 1000);
      generatedAt = row ? Math.max(currentEpoch, Number(row.generated_at) + 1) : currentEpoch;
      if (generatedAt > currentEpoch + MAX_CLOCK_SKEW_SECONDS) {
        throw Object.assign(new Error('filter_manifest_clock_rollback_detected'), { status: 503 });
      }
      await client.query(
        'INSERT INTO guardian_filter_manifests (source_id, source_version, generated_at, sha256, bytes, rule_count, updated_at) VALUES ($1,$2,$3,$4,$5,$6,now()) ON CONFLICT (source_id) DO UPDATE SET source_version=EXCLUDED.source_version, generated_at=EXCLUDED.generated_at, sha256=EXCLUDED.sha256, bytes=EXCLUDED.bytes, rule_count=EXCLUDED.rule_count, updated_at=now()',
        [sourceId, source.sourceVersion, generatedAt, fetched.sha256, fetched.bytes.length, fetched.ruleCount]
      );
      await client.query('COMMIT');
    } catch (error) {
      await client.query('ROLLBACK').catch(() => {});
      throw error;
    } finally {
      client.release();
    }
    const { manifestBytes, sha256 } = manifestBytesFor(source, generatedAt, baseUrl, fetched.bytes);
    const signature = rsaSign('RSA-SHA256', manifestBytes, privateKey).toString('base64');
    return {
      source,
      sourceVersion: source.sourceVersion,
      generatedAt,
      sha256,
      bytes: fetched.bytes,
      manifestBytes,
      signature,
      ruleCount: fetched.ruleCount
    };
  }

  async function snapshotFor(sourceId, force = false) {
    const current = cache.get(sourceId);
    if (!force && current && now() - current.cachedAt < cacheTtlMs) return current.snapshot;
    const pending = inflight.get(sourceId);
    if (pending) return pending;
    const work = createSnapshot(sourceId).then(snapshot => {
      cache.set(sourceId, { snapshot, cachedAt: now() });
      return snapshot;
    }).finally(() => inflight.delete(sourceId));
    inflight.set(sourceId, work);
    return work;
  }

  async function handle(req, res, url) {
    if (req.method === 'GET' && url.pathname === '/ready/filters') {
      try {
        const sources = getSources();
        signerFromEnvironment(environment);
        if (sources.size < 1 || !pool) throw new Error('filter_manifest_not_ready');
        await pool.query('SELECT 1 FROM guardian_filter_manifests LIMIT 1');
        const body = JSON.stringify({
          ok: true,
          service: 'guardian-filter-manifest',
          database: 'ready',
          signer: 'ready',
          approvedSources: sources.size
        });
        res.writeHead(200, {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store',
          'x-content-type-options': 'nosniff'
        });
        res.end(body);
      } catch {
        res.writeHead(503, {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store',
          'x-content-type-options': 'nosniff'
        });
        res.end(JSON.stringify({ ok: false, error: 'filter_manifest_not_ready' }));
      }
      return true;
    }

    const manifestMatch = /^\/v1\/filters\/([A-Za-z0-9_-]{1,64})\.manifest$/.exec(url.pathname);
    if (req.method === 'GET' && manifestMatch) {
      const sourceId = manifestMatch[1];
      try {
        rateLimit(req, sourceId, now());
        const snapshot = await snapshotFor(sourceId, true);
        res.writeHead(200, {
          'content-type': 'text/plain; charset=utf-8',
          'cache-control': 'no-store',
          'x-guardian-signature': snapshot.signature,
          'x-content-type-options': 'nosniff'
        });
        res.end(snapshot.manifestBytes);
      } catch (error) {
        const status = Number.isInteger(error.status) ? error.status : 503;
        res.writeHead(status, {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store',
          'x-content-type-options': 'nosniff'
        });
        res.end(JSON.stringify({ error: status >= 500 ? 'filter_manifest_unavailable' : error.message }));
      }
      return true;
    }

    const contentMatch = /^\/v1\/filters\/([A-Za-z0-9_-]{1,64})\/([A-Za-z0-9._+-]{1,64})\.txt$/.exec(url.pathname);
    if (req.method === 'GET' && contentMatch) {
      const [, sourceId, sourceVersion] = contentMatch;
      try {
        rateLimit(req, sourceId, now());
        const snapshot = await snapshotFor(sourceId, false);
        if (snapshot.sourceVersion !== sourceVersion) fail(404, 'filter_source_version_not_found');
        res.writeHead(200, {
          'content-type': 'text/plain; charset=utf-8',
          'cache-control': 'public, max-age=300',
          'x-content-type-options': 'nosniff'
        });
        res.end(snapshot.bytes);
      } catch (error) {
        const status = Number.isInteger(error.status) ? error.status : 503;
        res.writeHead(status, {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store',
          'x-content-type-options': 'nosniff'
        });
        res.end(JSON.stringify({ error: status >= 500 ? 'filter_content_unavailable' : error.message }));
      }
      return true;
    }
    return false;
  }

  return { handle, getSources };
}
