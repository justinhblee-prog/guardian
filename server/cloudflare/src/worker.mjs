import { requestAdminOtp, verifyAdminOtp, authenticateAdminSession, logoutAdmin } from './admin-auth.mjs';
import { licenseSigningPublicKeyInfo } from './entitlement-signer.mjs';
import {
  activateD1License, deactivateD1License, issueD1License, listD1Licenses,
  refreshD1License, resendD1LicenseEmail, revokeD1License
} from './d1-license-service.mjs';

const REQUIRED_TABLES = [
  'products',
  'customers',
  'licenses',
  'activations',
  'license_events',
  'support_tickets',
  'guardian_admin_auth_challenges',
  'guardian_admin_sessions',
  'license_applications',
  'guardian_update_manifests',
  'api_rate_limit_buckets',
  'license_key_deliveries'
];

const REQUIRED_SECRETS = [
  'GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64',
  'GUARDIAN_LICENSE_LOOKUP_SECRET',
  'GUARDIAN_LICENSE_DELIVERY_SECRET',
  'GUARDIAN_ADMIN_EMAIL',
  'GUARDIAN_ADMIN_AUTH_SECRET',
  'GUARDIAN_EMAIL_API_URL',
  'GUARDIAN_EMAIL_API_TOKEN',
  'GUARDIAN_EMAIL_FROM'
];

function json(status, value, extraHeaders = {}) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      'cache-control': 'no-store',
      'x-content-type-options': 'nosniff',
      'x-frame-options': 'DENY',
      'referrer-policy': 'no-referrer',
      'permissions-policy': 'camera=(), microphone=(), geolocation=()',
      ...extraHeaders
    }
  });
}

function configuredSecrets(env) {
  return Object.fromEntries(REQUIRED_SECRETS.map((name) => [
    name,
    typeof env[name] === 'string' && env[name].trim().length > 0
  ]));
}

async function inspectDatabase(db) {
  if (!db || typeof db.prepare !== 'function') {
    return { ok: false, missingTables: REQUIRED_TABLES, error: 'D1 binding is unavailable.' };
  }
  try {
    const result = await db.prepare(
      "SELECT name FROM sqlite_master WHERE type='table'"
    ).all();
    const present = new Set((result.results || []).map((row) => row.name));
    const missingTables = REQUIRED_TABLES.filter((name) => !present.has(name));
    return { ok: missingTables.length === 0, missingTables };
  } catch {
    return { ok: false, missingTables: REQUIRED_TABLES, error: 'D1 schema probe failed.' };
  }
}

async function readJson(request) {
  const declaredLength = Number(request.headers.get('content-length') || 0);
  if (declaredLength > 16 * 1024) throw Object.assign(new Error('요청 크기가 너무 큽니다.'), { status: 413 });
  const bytes = new Uint8Array(await request.arrayBuffer());
  if (bytes.byteLength > 16 * 1024) throw Object.assign(new Error('요청 크기가 너무 큽니다.'), { status: 413 });
  let value;
  try { value = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes)); }
  catch { throw Object.assign(new Error('JSON 요청 형식이 올바르지 않습니다.'), { status: 400 }); }
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw Object.assign(new Error('JSON 요청 본문은 객체여야 합니다.'), { status: 400 });
  }
  return value;
}

async function enforceRateLimit(env, request, route, now = Date.now()) {
  if (!env?.DB || typeof env.DB.prepare !== 'function') {
    throw Object.assign(new Error('D1 요청 제한 저장소를 사용할 수 없습니다.'), { status: 503 });
  }
  const ip = request.headers.get('cf-connecting-ip') || 'unknown';
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(`${ip}:${route}`));
  const bucketKey = Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
  const result = await env.DB.prepare(`
    INSERT INTO api_rate_limit_buckets(bucket_key,window_started_at,request_count)
    VALUES(?,?,1)
    ON CONFLICT(bucket_key) DO UPDATE SET
      request_count=CASE WHEN api_rate_limit_buckets.window_started_at<=? THEN 1 ELSE api_rate_limit_buckets.request_count+1 END,
      window_started_at=CASE WHEN api_rate_limit_buckets.window_started_at<=? THEN excluded.window_started_at ELSE api_rate_limit_buckets.window_started_at END
    RETURNING request_count,window_started_at
  `).bind(bucketKey, now, now - 60000, now - 60000).all();
  const bucket = result.results?.[0];
  if (!bucket) throw Object.assign(new Error('요청 제한 저장소를 사용할 수 없습니다.'), { status: 503 });
  if (Number(bucket.request_count) > 30) {
    throw Object.assign(new Error('요청이 너무 많습니다. 잠시 후 다시 시도하세요.'), { status: 429 });
  }
}

export async function handleRequest(request, env) {
  const url = new URL(request.url);
  try {
    if (request.method === 'GET' && url.pathname === '/health') {
      return json(200, { ok: true, service: 'guardian-cloudflare-license-api', runtime: 'workers' });
    }

    if (request.method === 'GET' && url.pathname === '/ready') {
      const [database] = await Promise.all([inspectDatabase(env?.DB)]);
      const secrets = configuredSecrets(env || {});
      const missingSecrets = Object.entries(secrets)
        .filter(([, configured]) => !configured)
        .map(([name]) => name);
      const ready = database.ok && missingSecrets.length === 0;
      return json(ready ? 200 : 503, {
        ok: ready,
        service: 'guardian-cloudflare-license-api',
        database,
        secrets: Object.fromEntries(Object.entries(secrets).map(([name, configured]) => [name, configured])),
        missingSecrets
      });
    }

    if (request.method === 'GET' && url.pathname === '/v1/diagnostics/license-key') {
      const privateKey = env?.GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64;
      if (typeof privateKey !== 'string' || privateKey.length === 0) {
        return json(503, { error: 'license_signer_not_configured' });
      }
      return json(200, { algorithm: 'RSA-SHA256', ...(await licenseSigningPublicKeyInfo(privateKey)) });
    }

    const publicLicenseRoutes = new Set([
      'POST /v1/licenses/activate', 'POST /v1/licenses/refresh', 'POST /v1/licenses/deactivate'
    ]);
    const adminLicenseRoutes = request.method === 'GET' && url.pathname === '/v1/admin/licenses'
      || request.method === 'POST' && url.pathname === '/v1/admin/licenses'
      || request.method === 'POST' && /^\/v1\/admin\/licenses\/[0-9a-f-]{36}\/(?:revoke|resend-email)$/i.test(url.pathname);
    if (publicLicenseRoutes.has(`${request.method} ${url.pathname}`)) {
      await enforceRateLimit(env, request, url.pathname);
      const body = await readJson(request);
      if (url.pathname === '/v1/licenses/activate') {
        return json(200, await activateD1License(env.DB, body, env));
      }
      if (url.pathname === '/v1/licenses/refresh') {
        return json(200, await refreshD1License(env.DB, body, env));
      }
      return json(200, await deactivateD1License(env.DB, body));
    }
    if (adminLicenseRoutes) {
      const session = await authenticateAdminSession(env, request);
      if (!session) return json(401, { error: 'admin_auth_required' });
      await enforceRateLimit(env, request, url.pathname);
      if (request.method === 'GET') return json(200, await listD1Licenses(env.DB));
      if (url.pathname === '/v1/admin/licenses') {
        const body = await readJson(request);
        const issued = await issueD1License(env.DB, body, env);
        if (issued.customer?.email) {
          try {
            await resendD1LicenseEmail(env.DB, issued.license.id, env);
            issued.emailStatus = 'sent';
          } catch {
            issued.emailStatus = 'failed';
          }
        } else {
          issued.emailStatus = 'not_configured';
        }
        return json(200, issued);
      }
      const resendMatch = /^\/v1\/admin\/licenses\/([0-9a-f-]{36})\/resend-email$/i.exec(url.pathname);
      if (resendMatch) return json(200, await resendD1LicenseEmail(env.DB, resendMatch[1], env));
      const match = /^\/v1\/admin\/licenses\/([0-9a-f-]{36})\/revoke$/i.exec(url.pathname);
      return json(200, await revokeD1License(env.DB, match[1]));
    }

    if (request.method === 'POST' && url.pathname === '/v1/admin/auth/request-code') {
      const result = await requestAdminOtp(env, await readJson(request));
      return json(200, result);
    }

    if (request.method === 'POST' && url.pathname === '/v1/admin/auth/verify-code') {
      const result = await verifyAdminOtp(env, await readJson(request));
      const { setCookie, ...body } = result;
      return json(200, body, { 'set-cookie': setCookie });
    }

    if (request.method === 'GET' && url.pathname === '/v1/admin/auth/verify') {
      const session = await authenticateAdminSession(env, request);
      if (!session) return json(401, { authenticated: false });
      return json(200, { authenticated: true, email: session.email });
    }

    if (request.method === 'POST' && url.pathname === '/v1/admin/auth/logout') {
      const result = await logoutAdmin(env, request);
      return json(200, { loggedOut: result.loggedOut }, { 'set-cookie': result.setCookie });
    }

    // Update distribution, application review, support tickets, and email key
    // delivery remain closed until their D1 parity suites are complete.
    return json(404, { error: 'Not found' });
  } catch (error) {
    const status = Number.isInteger(error?.status) && error.status >= 400 && error.status <= 599
      ? error.status : 500;
    return json(status, { error: status === 500 ? '서버 내부 오류가 발생했습니다.' : error.message });
  }
}

export default {
  fetch(request, env) {
    return handleRequest(request, env);
  }
};
