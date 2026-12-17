import { createCipheriv, createDecipheriv, createHash, createHmac, createPrivateKey, createPublicKey, randomBytes, randomInt, randomUUID, timingSafeEqual, verify as rsaVerify } from 'node:crypto';
import { verifyNeonAdminJwt } from './neon-admin-auth.mjs';
import { resolveSmtpFrom } from '../scripts/smtp-sender.mjs';
import nodemailer from 'nodemailer';
import { sendFilterPublishNotification } from './filter-publish-notification.mjs';
import { createPresignedObjectUrl } from './update-storage.mjs';
import { readFile } from 'node:fs/promises';
import pg from 'pg';
import { createPostgresRateLimiter, createRateLimiter } from './rate-limit.mjs';
import {
  adminTokenMatches, hashLicenseKey, issueEntitlementToken, licenseSigningPublicKeyInfo, newLicenseKey,
  validateDeviceBinding, verifyLicenseKey
} from './license-core.mjs';

// pg-connection-string currently aliases require/prefer/verify-ca to verify-full,
// but emits a security warning because pg v9 will adopt weaker libpq semantics.
// Pin the existing strict certificate-verification behavior explicitly now.
export function normalizeNeonDatabaseUrl(connectionString) {
  if (!connectionString) return connectionString;
  const parsed = new URL(connectionString);
  const sslMode = parsed.searchParams.get('sslmode')?.toLowerCase();
  if (['prefer', 'require', 'verify-ca'].includes(sslMode)) {
    parsed.searchParams.set('sslmode', 'verify-full');
  }
  return parsed.toString();
}

function validateUpdateTrack(track) {
  const normalized = String(track || '').toUpperCase();
  if (normalized === 'FREE') return 'FREE';
  // LICENSE and PREMIUM are legacy names for the single PAID entitlement.
  if (['PAID', 'LICENSE', 'PREMIUM'].includes(normalized)) return 'PAID';
  throw Object.assign(new Error('업데이트 제품 구분이 올바르지 않습니다.'), { status: 400 });
}

export function parseRequestedUpdateVersion(requestUrl) {
  const parsed = new URL(requestUrl || '/', 'http://localhost');
  const requestedVersion = parsed.searchParams.get('versionCode');
  if (requestedVersion === null) return null;
  if (!/^[1-9][0-9]{0,9}$/.test(requestedVersion) || !Number.isSafeInteger(Number(requestedVersion))) {
    throw Object.assign(new Error('요청한 업데이트 버전 번호가 올바르지 않습니다.'), { status: 400 });
  }
  return Number(requestedVersion);
}

export function parseRequestedUpdateTrack(requestUrl) {
  const parsed = new URL(requestUrl || '/', 'http://localhost');
  const track = parsed.searchParams.has('track') ? parsed.searchParams.get('track') : 'FREE';
  return validateUpdateTrack(track);
}

export function createLicenseApiRuntime(environment = process.env, options = {}) {
const { Pool } = pg;
const mailer = options.nodemailer ?? nodemailer;
const fetchObject = options.fetch ?? ((...args) => globalThis.fetch(...args));
const DATABASE_URL = normalizeNeonDatabaseUrl(environment.DATABASE_URL);
const ADMIN_TOKEN = environment.GUARDIAN_ADMIN_TOKEN;
const NEON_AUTH_BASE_URL = String(environment.NEON_AUTH_BASE_URL || '').trim().replace(/\/+$/, '');
const NEON_AUTH_JWKS_URL = String(environment.NEON_AUTH_JWKS_URL || '').trim();
const ADMIN_EMAIL = String(environment.GUARDIAN_ADMIN_EMAIL || '').trim().toLowerCase();
const ADMIN_AUTH_SECRET = environment.GUARDIAN_ADMIN_AUTH_SECRET || '';
const PRIVATE_KEY = environment.GUARDIAN_LICENSE_PRIVATE_KEY;
const LOOKUP_SECRET = environment.GUARDIAN_LICENSE_LOOKUP_SECRET;
const TOKEN_TTL_SECONDS = 24 * 60 * 60;
const BODY_LIMIT = 16 * 1024;
const rateLimitOptions = {
  windowMs: Number(environment.GUARDIAN_RATE_LIMIT_WINDOW_MS || 60_000),
  maxRequests: Number(environment.GUARDIAN_RATE_LIMIT_MAX || 30)
};
const RATE_LIMITED_PATHS = new Set([
  '/v1/licenses/activate', '/v1/licenses/refresh', '/v1/licenses/deactivate',
  '/v1/licenses/status', '/v1/licenses/applications', '/v1/licenses/applications/status', '/v1/licenses/applications/acknowledge',
  '/v1/admin/licenses/applications', '/v1/admin/licenses/applications/*/approve', '/v1/admin/licenses/applications/*/reject',
  '/v1/admin/licenses', '/v1/admin/licenses/*/key', '/v1/admin/licenses/*/email', '/v1/admin/licenses/*/reissue', '/v1/admin/licenses/*/extend', '/v1/admin/events', '/v1/admin/customers', '/v1/admin/customers/*/licenses',
  '/v1/support/tickets', '/v1/admin/support/tickets', '/v1/support/tickets/lookup',
  '/v1/updates/stable', '/v1/updates/beta', '/v1/updates/dev',
  '/v1/admin/auth/verify', '/v1/admin/auth/request-code', '/v1/admin/auth/verify-code', '/v1/admin/auth/neon-session', '/v1/admin/auth/logout', '/v1/admin/updates', '/v1/admin/updates/upload-url', '/v1/admin/updates/publish'
]);
const pool = options.pool ?? (DATABASE_URL ? new Pool({
  connectionString: DATABASE_URL,
  max: Number(environment.PG_POOL_MAX || 10),
  connectionTimeoutMillis: 5_000,
  idleTimeoutMillis: 30_000,
  statement_timeout: 10_000,
  query_timeout: 12_000,
  idle_in_transaction_session_timeout: 15_000,
  ssl: environment.PGSSLMODE === 'require' ? { rejectUnauthorized: true } : undefined
}) : null);
const rateLimit = options.rateLimit ?? (pool
  ? createPostgresRateLimiter(pool, rateLimitOptions)
  : createRateLimiter(rateLimitOptions));

function json(res, status, value, extraHeaders = {}) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'cache-control': 'no-store',
    'x-content-type-options': 'nosniff',
    'x-frame-options': 'DENY',
    'referrer-policy': 'no-referrer',
    'permissions-policy': 'camera=(), microphone=(), geolocation=()',
    'content-length': Buffer.byteLength(body),
    ...extraHeaders
  });
  res.end(body);
}
async function readBody(req) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > BODY_LIMIT) throw Object.assign(new Error('요청 크기가 너무 큽니다.'), { status: 413 });
    chunks.push(chunk);
  }
  let requestText;
  try {
    requestText = new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks));
  } catch {
    throw Object.assign(new Error('요청 본문은 올바른 UTF-8이어야 합니다.'), { status: 400 });
  }
  let parsed;
  try {
    parsed = JSON.parse(requestText);
  } catch {
    throw Object.assign(new Error('JSON 요청 형식이 올바르지 않습니다.'), { status: 400 });
  }
  // Every API route consumes named request fields. Reject null, arrays and
  // primitive JSON values here so malformed shapes never become server 500s.
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw Object.assign(new Error('JSON 요청 본문은 객체여야 합니다.'), { status: 400 });
  }
  return parsed;
}
function requireDatabase() {
  if (!pool) throw Object.assign(new Error('서버 데이터베이스가 구성되지 않았습니다.'), { status: 503 });
}
function requireEnv() {
  requireDatabase();
  if (!LOOKUP_SECRET || LOOKUP_SECRET.length < 32) throw Object.assign(new Error('라이선스 조회용 서버 비밀값이 구성되지 않았습니다.'), { status: 503 });
}
function requireAdmin(req) {
  const requestPath = String(req.url || '').split('?')[0];
  if (req.guardianUpdatePublisherAuthenticated === true &&
      ['POST /v1/admin/updates/upload-url', 'POST /v1/admin/updates/publish', 'GET /v1/updates/dev', 'GET /v1/updates/beta', 'GET /v1/updates/stable', 'GET /v1/admin/updates'].includes(`${req.method} ${requestPath}`)) return;
  if (req.guardianAdminAuthenticated === true) return;
  if (!ADMIN_TOKEN || ADMIN_TOKEN.length < 32) {
    throw Object.assign(new Error('관리자 이메일 인증 세션이 필요합니다.'), { status: 401 });
  }
  const authorization = req.headers.authorization || '';
  const match = /^Bearer\s+([^\s]+)$/i.exec(authorization);
  const supplied = match?.[1] || '';
  if (!adminTokenMatches(supplied, ADMIN_TOKEN)) {
    throw Object.assign(new Error('관리자 인증에 실패했습니다.'), { status: 401 });
  }
}
const ADMIN_SESSION_COOKIE = 'guardian_admin_session';
const ADMIN_OTP_TTL_SECONDS = 10 * 60;
const ADMIN_SESSION_TTL_SECONDS = 8 * 60 * 60;

function adminAuthConfigured() {
  return Boolean(
    pool &&
    /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(ADMIN_EMAIL) &&
    ADMIN_AUTH_SECRET.length >= 32 &&
    environment.GUARDIAN_ADMIN_SMTP_HOST &&
    environment.GUARDIAN_ADMIN_SMTP_USER &&
    environment.GUARDIAN_ADMIN_SMTP_PASS &&
    (environment.GUARDIAN_ADMIN_SMTP_FROM || environment.GUARDIAN_ADMIN_SMTP_USER)
  );
}
function adminAuthError(message, status = 503) {
  return Object.assign(new Error(message), { status });
}
function adminCodeHash(challengeId, code) {
  return createHmac('sha256', ADMIN_AUTH_SECRET).update(challengeId + ':' + code).digest('hex');
}
function adminSessionHash(token) {
  return createHash('sha256').update(token, 'utf8').digest('hex');
}
function cookieValue(req, name) {
  const cookie = req.headers.cookie || '';
  for (const item of cookie.split(';')) {
    const index = item.indexOf('=');
    if (index < 0) continue;
    if (item.slice(0, index).trim() === name) {
      try { return decodeURIComponent(item.slice(index + 1).trim()); } catch { return ''; }
    }
  }
  return '';
}
function adminSessionCookie(token, maxAge = ADMIN_SESSION_TTL_SECONDS) {
  return `${ADMIN_SESSION_COOKIE}=${token}; HttpOnly; Secure; SameSite=Strict; Path=/; Max-Age=${maxAge}`;
}
async function authenticateAdminSession(req) {
  // The Fetch adapter sets this flag only after validating the GitHub Actions
  // OIDC token against the repository/workflow publishing policy.
  if (req.guardianUpdatePublisherAuthenticated === true) return true;
  if (!pool) return false;
  const authorization = req.headers.authorization || '';
  const bearer = /^Bearer\s+([^\s]+)$/i.exec(authorization)?.[1] || '';
  if (bearer.split('.').length === 3 && NEON_AUTH_BASE_URL && NEON_AUTH_JWKS_URL) {
    const claims = await verifyNeonAdminJwt(bearer, {
      jwksUrl: NEON_AUTH_JWKS_URL,
      // NEON_AUTH_BASE_URL includes the database/auth path; Neon JWT `iss`
      // is the URL origin. Neon Managed Auth's Functions contract does not require an audience.
      issuer: new URL(NEON_AUTH_BASE_URL).origin,
      fetchImpl: fetchObject
    });
    const verified = await pool.query(
      `SELECT email FROM neon_auth."user"
       WHERE id=$1::uuid AND role='admin' AND "emailVerified"=true
         AND coalesce(banned,false)=false AND ("banExpires" IS NULL OR "banExpires">now())
       LIMIT 1`,
      [claims.sub]
    );
    if (!verified.rowCount) throw Object.assign(new Error('관리자 계정 권한이 없거나 이메일 인증이 완료되지 않았습니다.'), { status: 403 });
    req.guardianAdminAuthenticated = true;
    req.guardianAdminEmail = verified.rows[0].email;
    return true;
  }
  const token = cookieValue(req, ADMIN_SESSION_COOKIE);
  if (!token || token.length < 32) return false;
  const hash = adminSessionHash(token);
  const result = await pool.query(
    'SELECT email FROM guardian_admin_sessions WHERE token_hash=$1 AND expires_at>now()',
    [hash]
  );
  if (!result.rowCount) return false;
  await pool.query('UPDATE guardian_admin_sessions SET last_seen_at=now() WHERE token_hash=$1', [hash]);
  req.guardianAdminAuthenticated = true;
  req.guardianAdminEmail = result.rows[0].email;
  return true;
}
async function requestAdminOtp(body) {
  if (!adminAuthConfigured()) throw adminAuthError('관리자 이메일 인증 또는 SMTP 설정이 서버에 구성되지 않았습니다.');
  const email = typeof body.email === 'string' ? body.email.trim().toLowerCase() : '';
  if (email !== ADMIN_EMAIL) throw adminAuthError('관리자 이메일 인증에 실패했습니다.', 401);
  const code = String(randomInt(100000, 1000000));
  const id = randomUUID();
  const recent = await pool.query(
    "SELECT count(*)::int AS count FROM guardian_admin_auth_challenges WHERE email=$1 AND created_at>now()-interval '15 minutes'",
    [ADMIN_EMAIL]
  );
  if (recent.rows[0]?.count >= 3) throw adminAuthError('인증 코드 요청 횟수를 초과했습니다. 15분 후 다시 시도하세요.', 429);
  await pool.query(
    'UPDATE guardian_admin_auth_challenges SET consumed_at=now() WHERE email=$1 AND consumed_at IS NULL',
    [ADMIN_EMAIL]
  );
  await pool.query(
    'INSERT INTO guardian_admin_auth_challenges(id,email,code_hash,expires_at) VALUES($1,$2,$3,now()+($4 * interval \'1 second\'))',
    [id, ADMIN_EMAIL, adminCodeHash(id, code), ADMIN_OTP_TTL_SECONDS]
  );
  let transport;
  try {
    const port = Number(environment.GUARDIAN_ADMIN_SMTP_PORT || 587);
    transport = mailer.createTransport({
      host: environment.GUARDIAN_ADMIN_SMTP_HOST,
      port,
      secure: String(environment.GUARDIAN_ADMIN_SMTP_SECURE || '').toLowerCase() === 'true' || port === 465,
      auth: {
        user: environment.GUARDIAN_ADMIN_SMTP_USER,
        pass: environment.GUARDIAN_ADMIN_SMTP_PASS
      },
      connectionTimeout: 8000,
      greetingTimeout: 8000,
      socketTimeout: 10000
    });
    await transport.sendMail({
      from: resolveSmtpFrom(environment),
      to: ADMIN_EMAIL,
      subject: '[Guardian] 관리자 로그인 인증 코드',
      text: `Guardian 관리자 로그인 인증 코드: ${code}\n유효 시간은 10분이며, 요청하지 않았다면 이 메일을 무시하세요.`
    });
  } catch (error) {
    await pool.query('UPDATE guardian_admin_auth_challenges SET consumed_at=now() WHERE id=$1', [id]);
    throw adminAuthError('관리자 인증 메일을 발송하지 못했습니다. SMTP 설정과 연결 상태를 확인하세요.');
  } finally {
    transport?.close();
  }
  return { sent: true, expiresIn: ADMIN_OTP_TTL_SECONDS };
}
async function verifyAdminOtp(body) {
  if (!adminAuthConfigured()) throw adminAuthError('관리자 이메일 인증 또는 SMTP 설정이 서버에 구성되지 않았습니다.');
  const email = typeof body.email === 'string' ? body.email.trim().toLowerCase() : '';
  const code = typeof body.code === 'string' ? body.code.trim() : '';
  if (email !== ADMIN_EMAIL || !/^\d{6}$/.test(code)) throw adminAuthError('인증 코드가 올바르지 않습니다.', 401);
  const client = await pool.connect();
  let token;
  try {
    await client.query('BEGIN');
    const challenge = await client.query(
      `SELECT id,code_hash,attempts FROM guardian_admin_auth_challenges
       WHERE email=$1 AND consumed_at IS NULL AND expires_at>now()
       ORDER BY created_at DESC LIMIT 1 FOR UPDATE`,
      [ADMIN_EMAIL]
    );
    if (!challenge.rowCount || challenge.rows[0].attempts >= 5) {
      throw adminAuthError('인증 코드가 만료되었거나 시도 횟수를 초과했습니다.', 401);
    }
    const expected = Buffer.from(challenge.rows[0].code_hash, 'hex');
    const actual = Buffer.from(adminCodeHash(challenge.rows[0].id, code), 'hex');
    if (expected.length !== actual.length || !timingSafeEqual(expected, actual)) {
      await client.query('UPDATE guardian_admin_auth_challenges SET attempts=attempts+1 WHERE id=$1', [challenge.rows[0].id]);
      await client.query('COMMIT');
      throw adminAuthError('인증 코드가 올바르지 않습니다.', 401);
    }
    await client.query('UPDATE guardian_admin_auth_challenges SET consumed_at=now() WHERE id=$1', [challenge.rows[0].id]);
    token = randomBytes(32).toString('base64url');
    await client.query(
      'INSERT INTO guardian_admin_sessions(token_hash,email,expires_at) VALUES($1,$2,now()+($3 * interval \'1 second\'))',
      [adminSessionHash(token), ADMIN_EMAIL, ADMIN_SESSION_TTL_SECONDS]
    );
    await client.query('COMMIT');
  } catch (error) {
    try { await client.query('ROLLBACK'); } catch {}
    throw error;
  } finally {
    client.release();
  }
  return { authenticated: true, email: ADMIN_EMAIL, expiresIn: ADMIN_SESSION_TTL_SECONDS, cookie: adminSessionCookie(token) };
}
async function exchangeNeonAdminSession(body) {
  requireDatabase();
  const sessionToken = typeof body.sessionToken === 'string' ? body.sessionToken : '';
  if (sessionToken.length < 32 || sessionToken.length > 512 || !/^[A-Za-z0-9._~-]+$/.test(sessionToken)) throw adminAuthError('Neon Auth 세션 형식이 올바르지 않습니다. 새 인증 코드를 요청하세요.', 401);
  const verified = await pool.query(`SELECT u.email FROM neon_auth.session s JOIN neon_auth."user" u ON u.id=s."userId" WHERE s.token=$1 AND s."expiresAt">now() AND u.role='admin' AND u."emailVerified"=true
     AND COALESCE(u.banned,false)=false AND (u."banExpires" IS NULL OR u."banExpires">now()) LIMIT 1`, [sessionToken]);
  if (!verified.rowCount) throw adminAuthError('Neon Auth 이메일 인증 또는 관리자 권한을 확인할 수 없습니다. 새 인증 코드를 요청하세요.', 401);
  const token = randomBytes(32).toString('base64url');
  await pool.query('INSERT INTO guardian_admin_sessions(token_hash,email,expires_at) VALUES($1,$2,now()+($3 * interval \'1 second\'))', [adminSessionHash(token), verified.rows[0].email, ADMIN_SESSION_TTL_SECONDS]);
  return { authenticated: true, email: verified.rows[0].email, expiresIn: ADMIN_SESSION_TTL_SECONDS, cookie: adminSessionCookie(token) };
}
async function logoutAdmin(req) {
  const token = cookieValue(req, ADMIN_SESSION_COOKIE);
  if (token && pool) await pool.query('DELETE FROM guardian_admin_sessions WHERE token_hash=$1', [adminSessionHash(token)]);
  return { loggedOut: true, cookie: adminSessionCookie('', 0) };
}

function validateUuid(value, label) {
  if (typeof value !== 'string' ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value)) {
    throw Object.assign(new Error(`${label} 값이 올바르지 않습니다.`), { status: 400 });
  }
  return value.toLowerCase();
}
function validateLicenseRef(value) {
  // license_ref values are generated with crypto.randomUUID(); reject malformed
  // or oversized references before they reach PostgreSQL queries.
  if (typeof value !== 'string' ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value)) {
    throw Object.assign(new Error('라이선스 참조 값이 올바르지 않습니다.'), { status: 400 });
  }
  return value.toLowerCase();
}
async function listActivations(licenseId, req) {
  requireEnv();
  requireAdmin(req);
  const id = validateUuid(licenseId, '라이선스 ID');
  const license = await pool.query('SELECT id FROM licenses WHERE id=$1', [id]);
  if (!license.rowCount) throw Object.assign(new Error('라이선스를 찾을 수 없습니다.'), { status: 404 });
  const result = await pool.query(
    `SELECT id,
       right(device_binding, 8) AS device_hint,
       app_version, activated_at, last_seen_at, deactivated_at
     FROM activations
     WHERE license_id=$1
     ORDER BY activated_at DESC
     LIMIT 50`,
    [id]
  );
  return { activations: result.rows };
}
async function deactivateActivation(licenseId, activationId, req) {
  requireEnv();
  requireAdmin(req);
  const id = validateUuid(licenseId, '라이선스 ID');
  const activation = validateUuid(activationId, '기기 등록 ID');
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    // Match the lock order used by refresh so admin deactivation cannot race
    // with a renewal and issue a token after this device slot is released.
    const found = await client.query(
      `SELECT a.id, a.license_id, right(a.device_binding, 8) AS device_hint
       FROM activations a JOIN licenses l ON l.id=a.license_id
       WHERE l.id=$1 AND a.id=$2
       FOR UPDATE OF l, a`,
      [id, activation]
    );
    if (!found.rowCount) throw Object.assign(new Error('기기 등록을 찾을 수 없습니다.'), { status: 404 });
    const updated = await client.query(
      'UPDATE activations SET deactivated_at=now() WHERE id=$1 AND license_id=$2 AND deactivated_at IS NULL RETURNING id',
      [activation, id]
    );
    if (!updated.rowCount) throw Object.assign(new Error('이미 해제된 기기 등록입니다.'), { status: 409 });
    await recordEvent(client, id, 'admin_device_deactivated', 'admin', {
      activationId: activation,
      deviceHint: found.rows[0].device_hint
    });
    await client.query('COMMIT');
    return { deactivated: true };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally {
    client.release();
  }
}
function requireSigner() {
  if (!PRIVATE_KEY) throw Object.assign(new Error('라이선스 서명 키가 서버에 구성되지 않았습니다.'), { status: 503 });
  try {
    const key = createPrivateKey(PRIVATE_KEY.replace(/\\n/g, '\n'));
    if (key.asymmetricKeyType !== 'rsa' || (key.asymmetricKeyDetails?.modulusLength || 0) < 2048) {
      throw new Error('weak_or_non_rsa_key');
    }
    return key;
  } catch {
    throw Object.assign(new Error('RSA 2048비트 이상의 라이선스 서명 키 구성이 올바르지 않습니다.'), { status: 503 });
  }
}
function tokenFor(row, deviceBinding) {
  const token = issueEntitlementToken({
    licenseRef: row.license_ref,
    deviceBinding,
    expiresAt: row.expires_at,
    privateKey: requireSigner(),
    maxTtlSeconds: TOKEN_TTL_SECONDS
  });
  const issuedAt = Number(/^issuedAt=(\d+)$/m.exec(token.payload)?.[1]);
  const expiresAt = Number(/^expiresAt=(\d+)$/m.exec(token.payload)?.[1]);
  if (!Number.isFinite(issuedAt) || !Number.isFinite(expiresAt) || expiresAt <= issuedAt) {
    throw new Error('entitlement_token_expiry_invalid');
  }
  return { ...token, expiresIn: expiresAt - issuedAt };
}
async function recordEvent(client, licenseId, type, actor, metadata = {}) {
  await client.query(
    'INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,$2,$3,$4::jsonb)',
    [licenseId, type, actor, JSON.stringify(metadata)]
  );
}
async function activate(body) {
  requireEnv();
  const device = validateDeviceBinding(body.deviceBinding);
  const appVersion = typeof body.appVersion === 'string' ? body.appVersion.slice(0, 40) : '';
  if (typeof body.licenseKey !== 'string') throw Object.assign(new Error('라이선스 키가 필요합니다.'), { status: 400 });
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const candidate = await hashLicenseKey(body.licenseKey, LOOKUP_SECRET, '00000000000000000000000000000000');
    const found = await client.query(
      `SELECT l.*
       FROM licenses l
       WHERE l.key_lookup=$1 AND l.status='active' AND (l.expires_at IS NULL OR l.expires_at>now())
       FOR UPDATE OF l`, [candidate.keyLookup]
    );
    let license = null;
    if (found.rowCount && await verifyLicenseKey(body.licenseKey, found.rows[0].key_salt, found.rows[0].key_hash, LOOKUP_SECRET)) license = found.rows[0];
    if (!license) throw Object.assign(new Error('라이선스 키를 찾을 수 없거나 만료·정지되었습니다.'), { status: 403 });
    const existing = await client.query(
      'SELECT id FROM activations WHERE license_id=$1 AND device_binding=$2 AND deactivated_at IS NULL FOR UPDATE',
      [license.id, device]
    );
    if (existing.rowCount === 0) {
      const count = await client.query(
        'SELECT count(*)::int AS n FROM activations WHERE license_id=$1 AND deactivated_at IS NULL',
        [license.id]
      );
      if (count.rows[0].n >= license.max_devices) throw Object.assign(new Error('허용된 활성화 기기 수를 초과했습니다.'), { status: 409 });
      await client.query(
        'INSERT INTO activations(license_id,device_binding,app_version) VALUES($1,$2,$3) ON CONFLICT (license_id,device_binding) DO UPDATE SET app_version=EXCLUDED.app_version,activated_at=now(),last_seen_at=now(),deactivated_at=NULL',
        [license.id, device, appVersion]
      );
      await recordEvent(client, license.id, 'activated', 'device', { appVersion });
    } else {
      await client.query('UPDATE activations SET last_seen_at=now(),app_version=$3 WHERE license_id=$1 AND device_binding=$2 AND deactivated_at IS NULL', [license.id, device, appVersion]);
    }
    const token = tokenFor(license, device);
    await client.query('COMMIT');
    return { ...token, licenseStatus: 'pro', licenseRef: license.license_ref };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally { client.release(); }
}
async function refresh(body) {
  requireEnv();
  const device = validateDeviceBinding(body.deviceBinding);
  const licenseRef = validateLicenseRef(body.licenseRef);
  const client = await pool.connect();
  try {
    // Serialize refresh against deactivation/revocation. Without the row lock,
    // a refresh could read an active slot, race with deactivation, then issue
    // a fresh signed token after the slot had already been released.
    await client.query('BEGIN');
    const result = await client.query(
      `/* guardian_license_refresh_lock */
       SELECT l.* FROM licenses l JOIN activations a ON a.license_id=l.id
       WHERE a.device_binding=$1 AND l.license_ref=$2 AND a.deactivated_at IS NULL
       AND l.status='active' AND (l.expires_at IS NULL OR l.expires_at>now())
       LIMIT 1 FOR UPDATE OF l, a`,
      [device, licenseRef]
    );
    if (!result.rowCount) throw Object.assign(new Error('활성 라이선스를 찾을 수 없습니다.'), { status: 403 });
    const touched = await client.query(
      'UPDATE activations SET last_seen_at=now() WHERE license_id=$1 AND device_binding=$2 AND deactivated_at IS NULL',
      [result.rows[0].id, device]
    );
    if (touched.rowCount !== 1) throw Object.assign(new Error('활성 라이선스를 찾을 수 없습니다.'), { status: 403 });
    const token = tokenFor(result.rows[0], device);
    await client.query('COMMIT');
    return { ...token, licenseStatus: 'pro', licenseRef: result.rows[0].license_ref };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally { client.release(); }
}
async function deactivate(body) {
  requireEnv();
  const device = validateDeviceBinding(body.deviceBinding);
  const licenseRef = validateLicenseRef(body.licenseRef);
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const result = await client.query(
      'UPDATE activations a SET deactivated_at=now() FROM licenses l WHERE a.license_id=l.id AND a.device_binding=$1 AND l.license_ref=$2 AND a.deactivated_at IS NULL RETURNING a.license_id',
      [device, licenseRef]
    );
    for (const row of result.rows) {
      await recordEvent(client, row.license_id, 'deactivated', 'device');
    }
    await client.query('COMMIT');
    return { deactivated: result.rowCount };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally {
    client.release();
  }
}
function supportTokenHash(token) {
  return createHash('sha256').update(token, 'utf8').digest('hex');
}
function validateSupportText(value, label, min, max) {
  if (typeof value !== 'string') throw Object.assign(new Error(`${label}을(를) 입력하세요.`), { status: 400 });
  const normalized = value.trim();
  if (normalized.length < min || normalized.length > max) {
    throw Object.assign(new Error(`${label}은(는) ${min}~${max}자여야 합니다.`), { status: 400 });
  }
  return normalized;
}
async function createSupportTicket(body) {
  requireEnv();
  const category = ['question','bug','suggestion','billing','license'].includes(body.category) ? body.category : 'question';
  const subject = validateSupportText(body.subject, '제목', 3, 120);
  const message = validateSupportText(body.message, '문의 내용', 10, 5000);
  const email = typeof body.email === 'string' ? body.email.trim().slice(0, 254) : '';
  if (email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    throw Object.assign(new Error('이메일 주소 형식을 확인하세요.'), { status: 400 });
  }
  const ticketRef = `GDN-${randomBytes(6).toString('hex').toUpperCase()}`;
  const accessToken = randomBytes(32).toString('base64url');
  await pool.query(
    `INSERT INTO support_tickets(ticket_ref,access_token_hash,email,category,subject,message)
     VALUES($1,$2,$3,$4,$5,$6)`,
    [ticketRef, supportTokenHash(accessToken), email, category, subject, message]
  );
  return { ticketRef, accessToken, status: 'open', message: '문의가 접수되었습니다. 접수 번호와 조회용 비밀 코드를 안전하게 보관하세요.' };
}
async function getSupportTicket(ticketRef, token) {
  requireEnv();
  if (typeof ticketRef !== 'string' || !/^GDN-[A-F0-9]{12}$/.test(ticketRef) ||
      typeof token !== 'string' || token.length < 32 || token.length > 100) {
    throw Object.assign(new Error('문의 조회 정보가 올바르지 않습니다.'), { status: 400 });
  }
  const result = await pool.query(
    `SELECT ticket_ref,category,subject,message,status,admin_reply,created_at,updated_at,replied_at
     FROM support_tickets WHERE ticket_ref=$1 AND access_token_hash=$2`,
    [ticketRef, supportTokenHash(token)]
  );
  if (!result.rowCount) throw Object.assign(new Error('문의를 찾을 수 없거나 조회 코드가 올바르지 않습니다.'), { status: 404 });
  return { ticket: result.rows[0] };
}
async function listSupportTickets(req) {
  requireEnv();
  requireAdmin(req);
  const result = await pool.query(
    `SELECT id,ticket_ref,email,category,subject,message,status,admin_reply,created_at,updated_at,replied_at
     FROM support_tickets ORDER BY CASE status WHEN 'open' THEN 0 WHEN 'in_progress' THEN 1 WHEN 'answered' THEN 2 ELSE 3 END,
     created_at DESC LIMIT 300`
  );
  return { tickets: result.rows };
}
async function replySupportTicket(id, body, req) {
  requireEnv();
  requireAdmin(req);
  if (typeof id !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(id)) {
    throw Object.assign(new Error('문의 ID 형식이 올바르지 않습니다.'), { status: 400 });
  }
  const reply = validateSupportText(body.reply, '답변', 2, 5000);
  const status = ['answered','in_progress','closed'].includes(body.status) ? body.status : 'answered';
  const result = await pool.query(
    `UPDATE support_tickets SET admin_reply=$2,status=$3,updated_at=now(),replied_at=now()
     WHERE id=$1 RETURNING ticket_ref,status,updated_at,replied_at`,
    [id, reply, status]
  );
  if (!result.rowCount) throw Object.assign(new Error('문의를 찾을 수 없습니다.'), { status: 404 });
  return { ticket: result.rows[0] };
}

function encryptApplicationLicenseKey(licenseKey) {
  const key = createHash('sha256')
    .update('guardian-license-application-key-v1\\0', 'utf8')
    .update(LOOKUP_SECRET, 'utf8')
    .digest();
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  const ciphertext = Buffer.concat([cipher.update(licenseKey, 'utf8'), cipher.final()]);
  return {
    ciphertext: ciphertext.toString('base64url'),
    iv: iv.toString('base64url'),
    tag: cipher.getAuthTag().toString('base64url')
  };
}
function decryptApplicationLicenseKey(row) {
  const key = createHash('sha256')
    .update('guardian-license-application-key-v1\\0', 'utf8')
    .update(LOOKUP_SECRET, 'utf8')
    .digest();
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(row.license_key_iv, 'base64url'));
  decipher.setAuthTag(Buffer.from(row.license_key_tag, 'base64url'));
  return Buffer.concat([
    decipher.update(Buffer.from(row.license_key_ciphertext, 'base64url')),
    decipher.final()
  ]).toString('utf8');
}
function encryptIssuedLicenseKey(licenseKey) {
  const key = createHash('sha256').update('guardian-issued-license-key-v1\\0', 'utf8').update(LOOKUP_SECRET, 'utf8').digest();
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  const ciphertext = Buffer.concat([cipher.update(licenseKey, 'utf8'), cipher.final()]);
  return { ciphertext: ciphertext.toString('base64url'), iv: iv.toString('base64url'), tag: cipher.getAuthTag().toString('base64url') };
}
function decryptIssuedLicenseKey(row) {
  const key = createHash('sha256').update('guardian-issued-license-key-v1\\0', 'utf8').update(LOOKUP_SECRET, 'utf8').digest();
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(row.key_iv, 'base64url'));
  decipher.setAuthTag(Buffer.from(row.key_tag, 'base64url'));
  return Buffer.concat([decipher.update(Buffer.from(row.key_ciphertext, 'base64url')), decipher.final()]).toString('utf8');
}
function decryptStoredIssuedLicenseKey(row) {
  if (row.key_ciphertext && row.key_iv && row.key_tag) return decryptIssuedLicenseKey(row);
  if (row.app_key_ciphertext && row.app_key_iv && row.app_key_tag) {
    return decryptApplicationLicenseKey({
      license_key_ciphertext: row.app_key_ciphertext,
      license_key_iv: row.app_key_iv,
      license_key_tag: row.app_key_tag
    });
  }
  return null;
}
async function sendLicenseKeyEmail(customer, licenseKey, licenseRef, expiresAt) {
  const email = String(customer?.email || '').trim().toLowerCase();
  if (!email || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) throw Object.assign(new Error('라이선스 수신 고객 이메일이 등록되어 있지 않습니다.'), { status: 409 });
  const required = [environment.GUARDIAN_ADMIN_SMTP_HOST, environment.GUARDIAN_ADMIN_SMTP_USER, environment.GUARDIAN_ADMIN_SMTP_PASS];
  if (required.some(value => !value)) throw Object.assign(new Error('라이선스 이메일 발송을 위한 SMTP 설정이 서버에 구성되지 않았습니다.'), { status: 503 });
  const port = Number(environment.GUARDIAN_ADMIN_SMTP_PORT || 587);
  const transport = mailer.createTransport({
    host: environment.GUARDIAN_ADMIN_SMTP_HOST, port,
    secure: String(environment.GUARDIAN_ADMIN_SMTP_SECURE || '').toLowerCase() === 'true' || port === 465,
    auth: { user: environment.GUARDIAN_ADMIN_SMTP_USER, pass: environment.GUARDIAN_ADMIN_SMTP_PASS },
    connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 10000
  });
  try {
    let lastError;
    for (let attempt = 1; attempt <= 3; attempt += 1) {
      try {
        const result = await transport.sendMail({
          from: resolveSmtpFrom(environment), to: email,
          subject: '[Guardian] PRO 라이선스 키 발급 안내',
          text: [
            customer.name ? customer.name + '님, 안녕하세요.' : '안녕하세요.',
            '', 'Guardian PRO 라이선스 키 안내입니다.', '라이선스 키: ' + licenseKey,
            '라이선스 참조: ' + licenseRef,
            '만료 일시: ' + (expiresAt === null || new Date(expiresAt).getUTCFullYear() >= 9999 ? '영구 (만료 없음)' : new Date(expiresAt).toISOString()),
            '', '앱의 설정 > 라이선스 및 프리미엄에서 키를 입력해 활성화해 주세요.'
          ].join('\n')
        });
        if (!Array.isArray(result?.accepted) || result.accepted.length === 0) throw new Error('SMTP recipient was not accepted.');
        return result;
      } catch (error) {
        lastError = error;
        if (attempt < 3) await new Promise(resolve => setTimeout(resolve, attempt * 1000));
      }
    }
    throw lastError || new Error('License email delivery failed.');
  } finally { if (typeof transport.close === 'function') transport.close(); }
}
async function getIssuedLicenseKey(id, req) {
  requireEnv(); requireAdmin(req);
  const licenseId = validateUuid(id, '라이선스 ID');
  const found = await pool.query(
    `SELECT l.id,l.key_ciphertext,l.key_iv,l.key_tag,
       la.license_key_ciphertext AS app_key_ciphertext,
       la.license_key_iv AS app_key_iv,
       la.license_key_tag AS app_key_tag
     FROM licenses l
     LEFT JOIN license_applications la ON la.license_id=l.id AND la.delivery_status='available'
     WHERE l.id=$1 LIMIT 1`,
    [licenseId]
  );
  if (!found.rowCount) throw Object.assign(new Error('라이선스를 찾을 수 없습니다.'), { status: 404 });
  const row = found.rows[0];
  let licenseKey;
  try { licenseKey = decryptStoredIssuedLicenseKey(row); }
  catch { throw Object.assign(new Error('발급 키를 안전하게 복호화하지 못했습니다.'), { status: 503 }); }
  if (!licenseKey) throw Object.assign(new Error('이전 발급 키는 보안상 저장되지 않아 조회할 수 없습니다. 해당 라이선스는 별도 재발급 절차가 필요합니다.'), { status: 409 });
  await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'key_viewed','admin',$2::jsonb)", [licenseId, JSON.stringify({ source: 'admin_license_manager', actor: req.guardianAdminEmail || 'admin' })]);
  return { licenseId, licenseKey };
}
async function deliverIssuedLicenseEmail(id, req) {
  requireEnv(); requireAdmin(req);
  const licenseId = validateUuid(id, '라이선스 ID');
  const found = await pool.query(
    `SELECT l.id,l.license_ref,l.expires_at,l.key_ciphertext,l.key_iv,l.key_tag,
       la.license_key_ciphertext AS app_key_ciphertext,
       la.license_key_iv AS app_key_iv,
       la.license_key_tag AS app_key_tag,
       c.name AS customer_name,c.email AS customer_email
     FROM licenses l LEFT JOIN customers c ON c.id=l.customer_id
     LEFT JOIN license_applications la ON la.license_id=l.id AND la.delivery_status='available'
     WHERE l.id=$1 LIMIT 1`,
    [licenseId]
  );
  if (!found.rowCount) throw Object.assign(new Error('라이선스를 찾을 수 없습니다.'), { status: 404 });
  const row = found.rows[0];
  let licenseKey;
  try { licenseKey = decryptStoredIssuedLicenseKey(row); }
  catch { throw Object.assign(new Error('발급 키를 안전하게 복호화하지 못했습니다.'), { status: 503 }); }
  if (!licenseKey) throw Object.assign(new Error('이전 발급 키는 보안상 저장되지 않아 재발송할 수 없습니다. 해당 라이선스는 별도 재발급 절차가 필요합니다.'), { status: 409 });
  const customer = { name: row.customer_name || '', email: row.customer_email || '' };
  try {
    await sendLicenseKeyEmail(customer, licenseKey, row.license_ref, row.expires_at);
    await pool.query("UPDATE licenses SET email_delivery_status='sent',email_last_sent_at=now(),email_last_error=NULL WHERE id=$1", [licenseId]);
    await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_sent','admin',$2::jsonb)", [licenseId, JSON.stringify({ recipient: customer.email, actor: req.guardianAdminEmail || 'admin' })]);
    return { emailSent: true, recipient: customer.email, deliveryStatus: 'sent' };
  } catch (error) {
    const failure = error?.status === 503 ? 'smtp_not_configured' : error?.status === 409 ? 'recipient_missing' : 'delivery_failed';
    await pool.query("UPDATE licenses SET email_delivery_status='failed',email_last_error=$2 WHERE id=$1", [licenseId, failure]);
    await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_failed','admin',$2::jsonb)", [licenseId, JSON.stringify({ recipient: customer.email || null, reason: failure, actor: req.guardianAdminEmail || 'admin' })]);
    return { emailSent: false, recipient: customer.email || null, deliveryStatus: 'failed', emailDeliveryError: failure };
  }
}

async function reissueLicense(id, req) {
  requireEnv(); requireAdmin(req);
  const licenseId = validateUuid(id, '라이선스 ID');
  const client = await pool.connect();
  let committed = false;
  try {
    await client.query('BEGIN');
    const found = await client.query(`SELECT l.*,c.name AS customer_name,c.email AS customer_email
      FROM licenses l LEFT JOIN customers c ON c.id=l.customer_id WHERE l.id=$1 FOR UPDATE OF l`, [licenseId]);
    if (!found.rowCount) throw Object.assign(new Error('라이선스를 찾을 수 없습니다.'), { status: 404 });
    const previous = found.rows[0];
    if (previous.status !== 'active' || (previous.expires_at != null && new Date(previous.expires_at).getTime() <= Date.now())) {
      throw Object.assign(new Error('활성 상태이며 만료되지 않은 라이선스만 재발급할 수 있습니다.'), { status: 409 });
    }
    const customer = { name: previous.customer_name || '', email: previous.customer_email || '' };
    if (!customer.email) throw Object.assign(new Error('기존 라이선스에 고객 이메일이 등록되어 있지 않습니다.'), { status: 409 });
    const key = newLicenseKey(), hashed = await hashLicenseKey(key, LOOKUP_SECRET);
    const encrypted = encryptIssuedLicenseKey(key), ref = randomUUID();
    const replacement = await client.query(`INSERT INTO licenses
      (license_ref,product_id,customer_id,order_ref,key_salt,key_hash,key_lookup,expires_at,max_devices,key_ciphertext,key_iv,key_tag,email_delivery_status)
      VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,'not_sent')
      RETURNING id,license_ref,status,expires_at,max_devices,created_at`,
      [ref, previous.product_id, previous.customer_id, previous.order_ref, hashed.saltHex, hashed.hashHex,
       hashed.keyLookup, previous.expires_at, previous.max_devices, encrypted.ciphertext, encrypted.iv, encrypted.tag]);
    await client.query("UPDATE licenses SET status='revoked',revoked_at=now() WHERE id=$1 AND status='active'", [licenseId]);
    await client.query('UPDATE activations SET deactivated_at=now() WHERE license_id=$1 AND deactivated_at IS NULL', [licenseId]);
    await recordEvent(client, licenseId, 'reissued', 'admin', { replacementLicenseRef: ref, recipient: customer.email });
    await recordEvent(client, replacement.rows[0].id, 'issued', 'admin', { source: 'admin_reissue', previousLicenseRef: previous.license_ref, recipient: customer.email });
    await client.query('COMMIT');
    committed = true;
    let emailSent = false, emailDeliveryError = null;
    try {
      await sendLicenseKeyEmail(customer, key, ref, replacement.rows[0].expires_at);
      emailSent = true;
      await pool.query("UPDATE licenses SET email_delivery_status='sent',email_last_sent_at=now(),email_last_error=NULL WHERE id=$1", [replacement.rows[0].id]);
      await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_sent','admin',$2::jsonb)", [replacement.rows[0].id, JSON.stringify({ recipient: customer.email, source: 'admin_reissue' })]);
    } catch (error) {
      emailDeliveryError = error?.status === 503 ? 'smtp_not_configured' : 'email_delivery_failed';
      await pool.query("UPDATE licenses SET email_delivery_status='failed',email_last_error=$2 WHERE id=$1", [replacement.rows[0].id, emailDeliveryError]);
      await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_failed','admin',$2::jsonb)", [replacement.rows[0].id, JSON.stringify({ recipient: customer.email, reason: emailDeliveryError, source: 'admin_reissue' })]);
    }
    return { license: replacement.rows[0], licenseKey: key, emailSent, recipient: customer.email,
      ...(emailDeliveryError ? { emailDeliveryError } : {}) };
  } catch (error) {
    if (!committed) await client.query('ROLLBACK');
    throw error;
  } finally { client.release(); }
}

function applicationTokenHash(token) {
  return createHash('sha256').update(token, 'utf8').digest('hex');
}
function validateApplicationRef(value) {
  if (typeof value !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value)) {
    throw Object.assign(new Error('라이선스 신청 번호 형식이 올바르지 않습니다.'), { status: 400 });
  }
  return value;
}
function validateApplicationCustomer(body) {
  const name = typeof body.name === 'string' ? body.name.trim() : '';
  const email = typeof body.email === 'string' ? body.email.trim().toLowerCase() : '';
  const orderRef = typeof body.orderRef === 'string' ? body.orderRef.trim() : '';
  const note = typeof body.note === 'string' ? body.note.trim() : '';
  if (!name || name.length > 120 ||
      !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254 ||
      orderRef.length > 120 || note.length > 1000 || /\0/.test(note) ||
      /[\r\n\0]/.test(name + email + orderRef)) {
    throw Object.assign(new Error('이름, 이메일, 주문번호를 확인해 주세요.'), { status: 400 });
  }
  return { name, email, orderRef: orderRef || null, note };
}
async function createLicenseApplication(body) {
  requireEnv();
  const customer = validateApplicationCustomer(body);
  const requestRef = randomUUID();
  const accessToken = randomBytes(32).toString('base64url');
  const result = await pool.query(
    `INSERT INTO license_applications(request_ref,access_token_hash,customer_name,customer_email,order_ref,request_note)
     VALUES($1,$2,$3,$4,$5,$6)
     RETURNING request_ref,status,created_at`,
    [requestRef, applicationTokenHash(accessToken), customer.name, customer.email, customer.orderRef, customer.note]
  );
  return { application: result.rows[0], accessToken };
}
async function getLicenseApplication(body) {
  requireEnv();
  const requestRef = validateApplicationRef(body.requestRef);
  const accessToken = typeof body.accessToken === 'string' ? body.accessToken : '';
  if (accessToken.length < 32 || accessToken.length > 128) {
    throw Object.assign(new Error('신청 내역을 찾을 수 없습니다.'), { status: 404 });
  }
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const result = await client.query(
      "SELECT request_ref,status,delivery_status,license_key_ciphertext,license_key_iv,license_key_tag,created_at,updated_at,reviewed_at FROM license_applications WHERE request_ref=$1 AND access_token_hash=$2 LIMIT 1 FOR UPDATE",
      [requestRef, applicationTokenHash(accessToken)]
    );
    if (!result.rowCount) throw Object.assign(new Error('신청 내역을 찾을 수 없습니다.'), { status: 404 });
    const row = result.rows[0];
    let licenseKey = null;
    if (row.status === 'approved' && row.delivery_status === 'available' &&
        row.license_key_ciphertext && row.license_key_iv && row.license_key_tag) {
      try { licenseKey = decryptApplicationLicenseKey(row); }
      catch { throw Object.assign(new Error('발급 키를 안전하게 복호화하지 못했습니다.'), { status: 503 }); }
    }
    await client.query('COMMIT');
    const application = {
      request_ref: row.request_ref,
      status: row.status,
      delivery_status: row.delivery_status,
      created_at: row.created_at,
      updated_at: row.updated_at,
      reviewed_at: row.reviewed_at
    };
    return { application, ...(licenseKey ? { licenseKey } : {}) };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally {
    client.release();
  }
}
async function acknowledgeLicenseApplicationDelivery(body) {
  requireEnv();
  const requestRef = validateApplicationRef(body.requestRef);
  const accessToken = typeof body.accessToken === 'string' ? body.accessToken : '';
  if (accessToken.length < 32 || accessToken.length > 128) {
    throw Object.assign(new Error('신청 내역을 찾을 수 없습니다.'), { status: 404 });
  }
  const licenseRef = validateLicenseRef(body.licenseRef);
  const device = validateDeviceBinding(body.deviceBinding);
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const found = await client.query(
      `SELECT a.id,a.delivery_status
       FROM license_applications a
       JOIN licenses l ON l.id=a.license_id
       JOIN activations d ON d.license_id=l.id
       WHERE a.request_ref=$1 AND a.access_token_hash=$2
         AND a.status='approved' AND a.license_id IS NOT NULL
         AND l.license_ref=$3 AND d.device_binding=$4 AND d.deactivated_at IS NULL
       LIMIT 1 FOR UPDATE OF a,l,d`,
      [requestRef, applicationTokenHash(accessToken), licenseRef, device]
    );
    if (!found.rowCount) {
      throw Object.assign(new Error('활성화된 기기와 라이선스 신청 정보를 확인할 수 없습니다.'), { status: 404 });
    }
    if (found.rows[0].delivery_status === 'available') {
      await client.query(
        `UPDATE license_applications
         SET delivery_status='delivered',license_key_ciphertext=NULL,license_key_iv=NULL,
             license_key_tag=NULL,updated_at=now()
         WHERE id=$1 AND delivery_status='available'`,
        [found.rows[0].id]
      );
    }
    await client.query('COMMIT');
    return { acknowledged: true, deliveryStatus: 'delivered' };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally {
    client.release();
  }
}
async function listLicenseApplications(req) {
  requireEnv();
  requireAdmin(req);
  const result = await pool.query(
    `SELECT id,request_ref,customer_name,customer_email,order_ref,request_note,status,
       admin_note,license_id,created_at,updated_at,reviewed_at
     FROM license_applications
     ORDER BY CASE status WHEN 'pending' THEN 0 ELSE 1 END,created_at DESC
     LIMIT 200`
  );
  return { applications: result.rows };
}
async function reviewLicenseApplication(id, body, req, decision) {
  requireEnv();
  requireAdmin(req);
  if (typeof id !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(id)) {
    throw Object.assign(new Error('신청 ID 형식이 올바르지 않습니다.'), { status: 400 });
  }
  const adminNote = typeof body.adminNote === 'string' ? body.adminNote.trim() : '';
  if (adminNote.length > 1000 || /[\0]/.test(adminNote)) {
    throw Object.assign(new Error('관리자 메모는 1,000자 이내로 입력해 주세요.'), { status: 400 });
  }
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const found = await client.query(
      `SELECT id,request_ref,customer_name,customer_email,order_ref,status
       FROM license_applications WHERE id=$1 FOR UPDATE`,
      [id]
    );
    if (!found.rowCount) throw Object.assign(new Error('라이선스 신청을 찾을 수 없습니다.'), { status: 404 });
    const application = found.rows[0];
    if (application.status !== 'pending') {
      throw Object.assign(new Error('이미 처리된 신청입니다.'), { status: 409 });
    }
    if (decision === 'reject') {
      const updated = await client.query(
        `UPDATE license_applications
         SET status='rejected',delivery_status='not_applicable',admin_note=$2,reviewed_by=$3,reviewed_at=now(),updated_at=now()
         WHERE id=$1 RETURNING request_ref,status,reviewed_at`,
        [id, adminNote, req.guardianAdminEmail || 'admin']
      );
      await client.query('COMMIT');
      return { application: updated.rows[0] };
    }
    const planDurations = { monthly_30d: 30, quarterly_90d: 90, annual_365d: 365, short_7d: 7, lifetime: 0 };
    const planCode = typeof body.planCode === 'string' ? body.planCode : 'annual_365d';
    const days = Number.isInteger(body.validDays) ? body.validDays : planDurations[planCode];
    const maxDevices = Number.isInteger(body.maxDevices) ? body.maxDevices : 1;
    if (!Object.hasOwn(planDurations, planCode) ||
        (planCode === 'lifetime' ? days !== 0 : days !== planDurations[planCode]) ||
        maxDevices < 1 || maxDevices > 20) {
      throw Object.assign(new Error('승인할 요금제 또는 기기 수가 올바르지 않습니다.'), { status: 400 });
    }
    const product = await client.query("SELECT id FROM products WHERE code='guardian-pro'");
    if (!product.rowCount) throw Object.assign(new Error('Guardian Pro 라이선스 기준 정보를 찾을 수 없습니다.'), { status: 503 });
    const saved = await client.query(
      `INSERT INTO customers(name,email) VALUES($1,$2)
       ON CONFLICT (lower(email)) DO UPDATE SET name=EXCLUDED.name,updated_at=now()
       RETURNING id`,
      [application.customer_name, application.customer_email]
    );
    const key = newLicenseKey();
    const encryptedKey = encryptApplicationLicenseKey(key);
    const encryptedIssuedKey = encryptIssuedLicenseKey(key);
    const hashed = await hashLicenseKey(key, LOOKUP_SECRET);
    const licenseRef = randomUUID();
    const issued = await client.query(
      `INSERT INTO licenses(license_ref,product_id,customer_id,order_ref,key_salt,key_hash,key_lookup,expires_at,max_devices,key_ciphertext,key_iv,key_tag,email_delivery_status)
       VALUES($1,$2,$3,$4,$5,$6,$7,
         CASE WHEN $8::text='lifetime' THEN NULL
              ELSE now()+($9::int * interval '1 day') END,$10,$11,$12,$13,'not_sent')
       RETURNING id,license_ref,status,expires_at,max_devices,created_at`,
      [licenseRef, product.rows[0].id, saved.rows[0].id, application.order_ref,
       hashed.saltHex, hashed.hashHex, hashed.keyLookup, planCode, days, maxDevices,
       encryptedIssuedKey.ciphertext, encryptedIssuedKey.iv, encryptedIssuedKey.tag]
    );
    await client.query(
      `UPDATE license_applications
       SET status='approved',delivery_status='available',license_id=$2,
           license_key_ciphertext=$3,license_key_iv=$4,license_key_tag=$5,
           admin_note=$6,reviewed_by=$7,reviewed_at=now(),updated_at=now()
       WHERE id=$1`,
      [id, issued.rows[0].id, encryptedKey.ciphertext, encryptedKey.iv, encryptedKey.tag,
       adminNote, req.guardianAdminEmail || 'admin']
    );
    await recordEvent(client, issued.rows[0].id, 'issued', 'admin', {
      source: 'license_application', applicationRef: application.request_ref, planCode, maxDevices, days
    });
    await client.query('COMMIT');
    let emailSent = false;
    let emailDeliveryError = null;
    try {
      await sendLicenseKeyEmail(
        { name: application.customer_name, email: application.customer_email },
        key, licenseRef, issued.rows[0].expires_at
      );
      emailSent = true;
      await pool.query("UPDATE licenses SET email_delivery_status='sent',email_last_sent_at=now(),email_last_error=NULL WHERE id=$1", [issued.rows[0].id]);
      await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_sent','admin',$2::jsonb)", [issued.rows[0].id, JSON.stringify({ recipient: application.customer_email, source: 'license_application' })]);
    } catch (error) {
      emailDeliveryError = error?.status === 503 ? 'smtp_not_configured' : 'email_delivery_failed';
      await pool.query("UPDATE licenses SET email_delivery_status='failed',email_last_error=$2 WHERE id=$1", [issued.rows[0].id, emailDeliveryError]);
      await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_failed','admin',$2::jsonb)", [issued.rows[0].id, JSON.stringify({ recipient: application.customer_email, reason: emailDeliveryError, source: 'license_application' })]);
    }
    return {
      application: { requestRef: application.request_ref, status: 'approved', deliveryStatus: 'available' },
      license: issued.rows[0], emailSent, ...(emailDeliveryError ? { emailDeliveryError } : {})
    };
  } catch (error) {
    await client.query('ROLLBACK');
    throw error;
  } finally {
    client.release();
  }
}

async function createLicense(body) {
  requireEnv();
  requireAdmin(body.req);
  let customer = null;
  if (body.customer !== undefined && body.customer !== null) {
    const name = typeof body.customer.name === 'string' ? body.customer.name.trim() : '';
    const email = typeof body.customer.email === 'string' ? body.customer.email.trim().toLowerCase() : '';
    const orderRef = typeof body.customer.orderRef === 'string' ? body.customer.orderRef.trim() : '';
    if (!name || name.length > 120 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254 ||
        orderRef.length > 120 || /[\r\n\0]/.test(name + email + orderRef)) {
      throw Object.assign(new Error('고객명, 올바른 이메일, 주문번호를 확인하세요.'), { status: 400 });
    }
    customer = { name, email, orderRef: orderRef || null };
  }
  const maxDevices = Number.isInteger(body.maxDevices) ? body.maxDevices : 3;
  const days = Number.isInteger(body.validDays) ? body.validDays : 365;
  const planDurations = { monthly_30d: 30, quarterly_90d: 90, annual_365d: 365, short_7d: 7, lifetime: 0 };
  const planCode = typeof body.planCode === 'string' ? body.planCode : 'custom';
  const expectedDays = planDurations[planCode];
  const lifetime = planCode === 'lifetime';
  if (!['custom', ...Object.keys(planDurations)].includes(planCode) ||
      (lifetime ? days !== 0 : ((expectedDays !== undefined && days !== expectedDays) || days < 1 || days > 36500)) ||
      maxDevices < 1 || maxDevices > 20) {
    throw Object.assign(new Error('기기 수 또는 유효 기간 설정이 범위를 벗어났습니다.'), { status: 400 });
  }
  const key = newLicenseKey();
  const hashed = await hashLicenseKey(key, LOOKUP_SECRET);
  const encryptedKey = encryptIssuedLicenseKey(key);
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const product = await client.query("SELECT id FROM products WHERE code='guardian-pro'");
    if (!product.rowCount) throw new Error('Guardian Pro 라이선스 기준 정보를 찾을 수 없습니다.');
    let customerId = null;
    if (customer) {
      const saved = await client.query(
        `INSERT INTO customers(name,email)
         VALUES($1,$2)
         ON CONFLICT (lower(email)) DO UPDATE SET name=EXCLUDED.name,updated_at=now()
         RETURNING id`,
        [customer.name, customer.email]
      );
      customerId = saved.rows[0].id;
    }
    const ref = randomUUID();
    const inserted = await client.query(
      `INSERT INTO licenses(license_ref,product_id,customer_id,order_ref,key_salt,key_hash,key_lookup,expires_at,max_devices,key_ciphertext,key_iv,key_tag,email_delivery_status)
       VALUES($1,$2,$3,$4,$5,$6,$7,
         CASE WHEN $8::text='lifetime' THEN NULL
              ELSE now()+($9::int * interval '1 day') END,$10,$11,$12,$13,'not_sent')
       RETURNING id,license_ref,status,expires_at,max_devices,created_at`,
      [ref, product.rows[0].id, customerId, customer?.orderRef || null, hashed.saltHex, hashed.hashHex, hashed.keyLookup, planCode, days, maxDevices, encryptedKey.ciphertext, encryptedKey.iv, encryptedKey.tag]
    );
    await recordEvent(client, inserted.rows[0].id, 'issued', 'admin', { planCode, maxDevices, days, customerLinked: Boolean(customerId) });
    await client.query('COMMIT');
    let emailSent = false;
    let emailDeliveryError = null;
    if (customer) {
      try {
        await sendLicenseKeyEmail(customer, key, ref, inserted.rows[0].expires_at);
        emailSent = true;
        await pool.query("UPDATE licenses SET email_delivery_status='sent',email_last_sent_at=now(),email_last_error=NULL WHERE id=$1", [inserted.rows[0].id]);
        await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_sent','admin',$2::jsonb)", [inserted.rows[0].id, JSON.stringify({ recipient: customer.email, source: 'admin_issue' })]);
      } catch (error) {
        emailDeliveryError = error?.status === 503 ? 'smtp_not_configured' : 'email_delivery_failed';
        await pool.query("UPDATE licenses SET email_delivery_status='failed',email_last_error=$2 WHERE id=$1", [inserted.rows[0].id, emailDeliveryError]);
        await pool.query("INSERT INTO license_events(license_id,event_type,actor,metadata) VALUES($1,'email_failed','admin',$2::jsonb)", [inserted.rows[0].id, JSON.stringify({ recipient: customer.email, reason: emailDeliveryError, source: 'admin_issue' })]);
      }
    }
    return { license: inserted.rows[0], licenseKey: key, emailSent, ...(emailDeliveryError ? { emailDeliveryError } : {}) };
  } catch (error) { await client.query('ROLLBACK'); throw error; }
  finally { client.release(); }
}
async function listLicenses(req) {
  requireEnv();
  requireAdmin(req);
  const result = await pool.query(
    `SELECT l.id,l.license_ref,l.status,l.expires_at,l.max_devices,l.created_at,
      l.email_delivery_status,l.email_last_sent_at,
      p.code AS product_code,p.entitlement AS entitlement,
      ((l.key_ciphertext IS NOT NULL AND l.key_iv IS NOT NULL AND l.key_tag IS NOT NULL) OR EXISTS (SELECT 1 FROM license_applications la WHERE la.license_id=l.id AND la.delivery_status='available' AND la.license_key_ciphertext IS NOT NULL)) AS key_available,
      c.name AS customer_name,c.email AS customer_email,
      count(a.id) FILTER (WHERE a.deactivated_at IS NULL)::int AS active_devices
     FROM licenses l JOIN products p ON p.id=l.product_id
     LEFT JOIN activations a ON a.license_id=l.id
     LEFT JOIN customers c ON c.id=l.customer_id
     GROUP BY l.id,c.id,p.code,p.entitlement ORDER BY l.created_at DESC LIMIT 200`
  );
  return { licenses: result.rows };
}
async function listCustomers(req, search = '') {
  requireEnv();
  requireAdmin(req);
  const q = String(search).trim().slice(0, 100);
  const result = await pool.query(
    `SELECT c.id,c.name,c.email,c.created_at,c.updated_at,
       count(DISTINCT l.id)::int AS license_count,
       count(DISTINCT l.id) FILTER (WHERE l.status='active' AND (l.expires_at IS NULL OR l.expires_at>now()))::int AS active_licenses,
       max(l.created_at) AS last_license_issued
     FROM customers c LEFT JOIN licenses l ON l.customer_id=c.id
     WHERE ($1='' OR c.name ILIKE '%' || $1 || '%' OR c.email ILIKE '%' || $1 || '%')
     GROUP BY c.id ORDER BY c.created_at DESC LIMIT 200`,
    [q]
  );
  return { customers: result.rows };
}
async function listCustomerLicenses(customerId, req) {
  requireEnv(); requireAdmin(req);
  const id = validateUuid(customerId, '고객 ID');
  const result = await pool.query(`SELECT l.id,l.license_ref,l.status,l.expires_at,l.max_devices,l.created_at, count(a.id) FILTER (WHERE a.deactivated_at IS NULL)::int AS active_devices FROM licenses l JOIN customers c ON c.id=l.customer_id LEFT JOIN activations a ON a.license_id=l.id WHERE c.id=$1 GROUP BY l.id ORDER BY l.created_at DESC LIMIT 100`, [id]);
  return { licenses: result.rows };
}
async function listAuditEvents(req) {
  requireEnv();
  requireAdmin(req);
  const result = await pool.query(
    `SELECT e.id,e.event_type,e.actor,e.metadata,e.created_at,l.license_ref
     FROM license_events e LEFT JOIN licenses l ON l.id=e.license_id
     ORDER BY e.created_at DESC,e.id DESC LIMIT 100`
  );
  return { events: result.rows };
}
async function extendLicense(id, body, req) {
  requireEnv(); requireAdmin(req);
  if (typeof id !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(id)) throw Object.assign(new Error('라이선스 ID 형식이 올바르지 않습니다.'), { status: 400 });
  const days = body.validDays;
  if (!Number.isInteger(days) || days < 1 || days > 36500) throw Object.assign(new Error('연장 기간은 1~36500일의 정수여야 합니다.'), { status: 400 });
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const found = await client.query('SELECT status,expires_at FROM licenses WHERE id=$1 FOR UPDATE', [id]);
    if (!found.rowCount) throw Object.assign(new Error('라이선스를 찾을 수 없습니다.'), { status: 404 });
    if (found.rows[0].status !== 'active') throw Object.assign(new Error('정지된 라이선스는 연장할 수 없습니다.'), { status: 409 });
    if (found.rows[0].expires_at == null) throw Object.assign(new Error('영구 라이선스는 기간 연장 대상이 아닙니다.'), { status: 409 });
    const updated = await client.query("UPDATE licenses SET expires_at=GREATEST(expires_at,now())+($2::int * interval '1 day') WHERE id=$1 RETURNING expires_at", [id, days]);
    const previousExpiresAt = found.rows[0].expires_at == null ? null : new Date(found.rows[0].expires_at).toISOString();
    const expiresAt = updated.rows[0].expires_at == null ? null : new Date(updated.rows[0].expires_at).toISOString();
    await recordEvent(client, id, 'extended', 'admin', { days, previousExpiresAt, expiresAt });
    await client.query('COMMIT');
    return { extended: true, validDays: days, expiresAt };
  } catch (error) { try { await client.query('ROLLBACK'); } catch {} throw error; }
  finally { client.release(); }
}
async function revokeLicense(id, req) {
  requireEnv();
  requireAdmin(req);
  if (typeof id !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(id)) {
    throw Object.assign(new Error('라이선스 ID 형식이 올바르지 않습니다.'), { status: 400 });
  }
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const result = await client.query(
      "UPDATE licenses SET status='revoked',revoked_at=now() WHERE id=$1 AND status<>'revoked' RETURNING id",
      [id]
    );
    if (!result.rowCount) throw Object.assign(new Error('라이선스를 찾을 수 없습니다.'), { status: 404 });
    await client.query('UPDATE activations SET deactivated_at=now() WHERE license_id=$1 AND deactivated_at IS NULL', [id]);
    await recordEvent(client, id, 'revoked', 'admin');
    await client.query('COMMIT');
    return { revoked: true };
  } catch (error) { await client.query('ROLLBACK'); throw error; }
  finally { client.release(); }
}



  function validateUpdateChannel(channel) {
  if (!['stable', 'beta', 'dev'].includes(channel)) {
    throw Object.assign(new Error('업데이트 채널이 올바르지 않습니다.'), { status: 400 });
  }
  return channel;
}
function validateUpdateMetadata(body) {
  const channel = validateUpdateChannel(body.channel);
  const track = validateUpdateTrack(String(body.track || 'FREE').toUpperCase());
  const versionCode = Number(body.versionCode);
  const versionName = String(body.versionName || '');
  const sha256 = String(body.sha256 || '').toLowerCase();
  const signerSha256 = String(body.signerSha256 || '').toLowerCase();
  const sizeBytes = Number(body.sizeBytes);
  const minSupportedVersionCode = Number(body.minSupportedVersionCode || 1);
  if (!Number.isSafeInteger(versionCode) || versionCode < 1 ||
      !Number.isSafeInteger(sizeBytes) || sizeBytes < 1 || sizeBytes > 100 * 1024 * 1024 ||
      !Number.isSafeInteger(minSupportedVersionCode) || minSupportedVersionCode < 1 ||
      !/^[a-f0-9]{64}$/.test(sha256) || !/^[a-f0-9]{64}$/.test(signerSha256)) {
    throw Object.assign(new Error('업데이트 버전 또는 무결성 정보가 올바르지 않습니다.'), { status: 400 });
  }
  const versionPattern = channel === 'stable'
    ? /^\d+\.\d+\.\d+$/
    : channel === 'beta' ? /^\d+\.\d+\.\d+-beta(?:\.\d+)?$/ : /^\d+\.\d+\.\d+-dev$/;
  if (!versionPattern.test(versionName)) {
    throw Object.assign(new Error('채널과 버전 이름이 일치하지 않습니다.'), { status: 400 });
  }
  return {
    channel, track, versionCode, versionName, sha256, signerSha256, sizeBytes,
    minSupportedVersionCode,
    releaseNotes: typeof body.releaseNotes === 'string' ? body.releaseNotes.slice(0, 4000) : '',
    publicToUsers: channel === 'beta' && body.publicToUsers === true
  };
}
async function createUpdateUploadUrl(body, req) {
  requireDatabase();
  requireAdmin(req);
  const metadata = validateUpdateMetadata(body);
  const objectKey = 'android/' + metadata.channel + '/' + metadata.track.toLowerCase() + '/' + metadata.versionCode + '-' + metadata.sha256 + '.apk';
  const signed = createPresignedObjectUrl({
    method: 'PUT', bucket: 'guardian-private-updates', objectKey,
    expiresInSeconds: 600, contentType: 'application/vnd.android.package-archive'
  });
  return { objectKey, uploadUrl: signed.url, method: signed.method, headers: signed.headers, expiresAt: signed.expiresAt };
}
async function publishUpdate(body, req) {
  requireDatabase();
  requireAdmin(req);
  const metadata = validateUpdateMetadata(body);
  const expectedKey = 'android/' + metadata.channel + '/' + metadata.track.toLowerCase() + '/' + metadata.versionCode + '-' + metadata.sha256 + '.apk';
  if (body.objectKey !== expectedKey) {
    throw Object.assign(new Error('업데이트 저장소 객체 키가 메타데이터와 일치하지 않습니다.'), { status: 400 });
  }
  const download = createPresignedObjectUrl({
    method: 'GET', bucket: 'guardian-private-updates', objectKey: expectedKey,
    expiresInSeconds: 120
  });
  const check = await fetchObject(download.url, { signal: AbortSignal.timeout(120000) });
  if (!check.ok || !check.body) {
    throw Object.assign(new Error('업로드된 APK 객체를 확인할 수 없습니다.'), { status: 409 });
  }
  const uploadedLength = Number(check.headers.get('content-length') || 0);
  if (uploadedLength !== metadata.sizeBytes) {
    await check.body.cancel();
    throw Object.assign(new Error('업로드된 APK 크기가 선언된 크기와 다릅니다.'), { status: 409 });
  }
  const digest = createHash('sha256');
  const reader = check.body.getReader();
  let verifiedBytes = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      verifiedBytes += value.byteLength;
      if (verifiedBytes > metadata.sizeBytes) {
        await reader.cancel();
        throw Object.assign(new Error('업로드된 APK 크기가 선언된 크기를 초과했습니다.'), { status: 409 });
      }
      digest.update(value);
    }
  } finally {
    reader.releaseLock();
  }
  if (verifiedBytes !== metadata.sizeBytes || digest.digest('hex') !== metadata.sha256) {
    throw Object.assign(new Error('업로드된 APK의 SHA-256 또는 파일 크기 검증에 실패했습니다.'), { status: 409 });
  }
  const result = await pool.query(
    `INSERT INTO guardian_update_manifests
      (channel,track,version_code,version_name,object_key,sha256,signer_sha256,size_bytes,min_supported_version_code,release_notes,published,published_at,public_to_users)
     VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,true,now(),$11)
     ON CONFLICT(channel,track,version_code) DO UPDATE SET
       version_name=EXCLUDED.version_name,object_key=EXCLUDED.object_key,sha256=EXCLUDED.sha256,
       signer_sha256=EXCLUDED.signer_sha256,size_bytes=EXCLUDED.size_bytes,
       min_supported_version_code=EXCLUDED.min_supported_version_code,
       release_notes=EXCLUDED.release_notes,published=true,published_at=now(),
       public_to_users=EXCLUDED.public_to_users
     RETURNING channel,track,version_code,version_name,sha256,signer_sha256,size_bytes,min_supported_version_code,release_notes,published_at`,
    [metadata.channel, metadata.track, metadata.versionCode, metadata.versionName, expectedKey, metadata.sha256,
      metadata.signerSha256, metadata.sizeBytes, metadata.minSupportedVersionCode, metadata.releaseNotes, metadata.publicToUsers]
  );
  const row = result.rows[0];
  return { update: {
    channel: row.channel, track: row.track, versionCode: row.version_code, versionName: row.version_name,
    sha256: row.sha256, signerSha256: row.signer_sha256, sizeBytes: Number(row.size_bytes),
    minSupportedVersionCode: row.min_supported_version_code,
    releaseNotes: row.release_notes, publishedAt: row.published_at
  } };
}
function parseSignedEntitlementHeader(req) {
  const payloadHeader = req.headers['x-guardian-entitlement-payload'];
  const signatureHeader = req.headers['x-guardian-entitlement-signature'];
  if (typeof payloadHeader !== 'string' || typeof signatureHeader !== 'string') {
    throw Object.assign(new Error('유료 업데이트에는 활성 라이선스 인증이 필요합니다.'), { status: 401 });
  }
  let payload;
  try {
    payload = Buffer.from(payloadHeader, 'base64');
    if (!payload.length || payload.length > 4096 || payload.toString('base64') !== payloadHeader) throw new Error('invalid_payload_encoding');
  } catch {
    throw Object.assign(new Error('라이선스 권한 정보 형식이 올바르지 않습니다.'), { status: 401 });
  }
  const values = new Map();
  const text = payload.toString('utf8');
  if (text.includes('\u0000')) throw Object.assign(new Error('라이선스 권한 정보가 올바르지 않습니다.'), { status: 401 });
  for (const line of text.split('\n')) {
    const index = line.indexOf('=');
    if (index < 1 || index === line.length - 1) throw Object.assign(new Error('라이선스 권한 정보가 올바르지 않습니다.'), { status: 401 });
    const key = line.slice(0, index);
    if (values.has(key)) throw Object.assign(new Error('라이선스 권한 정보가 중복되었습니다.'), { status: 401 });
    values.set(key, line.slice(index + 1));
  }
  const required = ['tokenVersion','product','entitlement','issuedAt','expiresAt','licenseRef','deviceBinding'];
  if (required.some(key => !values.has(key)) ||
      [...values.keys()].some(key => !required.includes(key) && key !== 'licenseExpiresAt')) {
    throw Object.assign(new Error('라이선스 권한 정보 항목이 누락되었습니다.'), { status: 401 });
  }
  const signature = Buffer.from(signatureHeader, 'base64');
  if (!signature.length || signature.length > 1024 || signature.toString('base64') !== signatureHeader) {
    throw Object.assign(new Error('라이선스 서명 형식이 올바르지 않습니다.'), { status: 401 });
  }
  return { payload, signature, values };
}
async function requirePaidUpdateEntitlement(req) {
  requireEnv();
  const { payload, signature, values } = parseSignedEntitlementHeader(req);
  const now = Math.floor(Date.now() / 1000);
  const issuedAt = Number(values.get('issuedAt'));
  const expiresAt = Number(values.get('expiresAt'));
  const licenseExpiresAt = values.has('licenseExpiresAt') ? Number(values.get('licenseExpiresAt')) : null;
  const licenseRef = values.get('licenseRef');
  const deviceBinding = values.get('deviceBinding');
  if (values.get('tokenVersion') !== '1' ||
      !['guardian','guardian-android'].includes(values.get('product')) ||
      values.get('entitlement') !== 'pro' ||
      !Number.isSafeInteger(issuedAt) || issuedAt <= 0 || issuedAt > now + 300 ||
      !Number.isSafeInteger(expiresAt) || expiresAt <= now ||
      expiresAt <= issuedAt || expiresAt - issuedAt > TOKEN_TTL_SECONDS ||
      (licenseExpiresAt !== null && (!Number.isSafeInteger(licenseExpiresAt) || licenseExpiresAt < expiresAt)) ||
      !/^[a-zA-Z0-9._-]{8,128}$/.test(licenseRef) ||
      !/^[a-fA-F0-9]{64}$/.test(deviceBinding)) {
    throw Object.assign(new Error('라이선스 권한이 만료되었거나 유효하지 않습니다.'), { status: 403 });
  }
  let publicKey;
  try { publicKey = createPrivateKey(PRIVATE_KEY.replace(/\\n/g, '\n')); }
  catch { throw Object.assign(new Error('라이선스 서명 검증 설정이 올바르지 않습니다.'), { status: 503 }); }
  if (!rsaVerify('RSA-SHA256', payload, createPublicKey(publicKey), signature)) {
    throw Object.assign(new Error('라이선스 서명 검증에 실패했습니다.'), { status: 403 });
  }
  const active = await pool.query(
    `SELECT l.expires_at FROM licenses l
     JOIN activations a ON a.license_id=l.id
     WHERE l.license_ref=$1 AND l.status='active' AND (l.expires_at IS NULL OR l.expires_at>now())
       AND a.device_binding=$2 AND a.deactivated_at IS NULL
     LIMIT 1`,
    [licenseRef, deviceBinding.toLowerCase()]
  );
  if (!active.rowCount) throw Object.assign(new Error('이 기기에 활성화된 유료 라이선스가 없습니다.'), { status: 403 });
  const databaseLicenseExpiry = active.rows[0].expires_at == null
    ? null
    : Math.floor(new Date(active.rows[0].expires_at).getTime() / 1000);
  const lifetimeExpirySentinel = 253402300799;
  const expiryMismatch = databaseLicenseExpiry === null
    ? (licenseExpiresAt !== null && licenseExpiresAt !== lifetimeExpirySentinel)
    : (databaseLicenseExpiry <= now || !Number.isFinite(databaseLicenseExpiry) ||
       (licenseExpiresAt !== null && databaseLicenseExpiry !== licenseExpiresAt));
  if (expiryMismatch) {
    throw Object.assign(new Error('서버의 라이선스 만료 정보와 권한 토큰이 일치하지 않습니다.'), { status: 403 });
  }
}
async function getUpdateManifest(channel, req) {
  validateUpdateChannel(channel);
  if (!pool) throw Object.assign(new Error('서버 데이터베이스가 구성되지 않았습니다.'), { status: 503 });
  let adminRequest = false;
  if (channel === 'dev') {
    requireDatabase();
    await authenticateAdminSession(req);
    requireAdmin(req);
    adminRequest = true;
  } else {
    // Public BETA/STABLE requests remain anonymous. An authenticated admin
    // may inspect private manifests and preview PAID releases without using a
    // customer license; this never grants access to non-admin callers.
    requireDatabase();
    adminRequest = await authenticateAdminSession(req);
    if (adminRequest) requireAdmin(req);
  }
  const requestedVersion = parseRequestedUpdateVersion(req.url);
  const track = parseRequestedUpdateTrack(req.url);
  if (track === 'PAID' && !adminRequest) await requirePaidUpdateEntitlement(req);
  const compatibleTracks = track === 'PAID' ? ['PAID', 'LICENSE', 'PREMIUM'] : ['FREE'];
  let result;
  if (requestedVersion !== null) {
    result = await pool.query(
      `SELECT channel,track,version_code,version_name,object_key,sha256,signer_sha256,size_bytes,
         min_supported_version_code,release_notes,published_at
       FROM guardian_update_manifests
       WHERE channel=$1 AND track=ANY($2::text[]) AND version_code=$3 AND published=true
         AND ($4::boolean OR channel <> 'beta' OR public_to_users=true)
       LIMIT 1`,
      [channel, compatibleTracks, requestedVersion, adminRequest]
    );
  } else {
    result = await pool.query(
      `SELECT channel,track,version_code,version_name,object_key,sha256,signer_sha256,size_bytes,
         min_supported_version_code,release_notes,published_at
       FROM guardian_update_manifests
       WHERE channel=$1 AND track=ANY($2::text[]) AND published=true
         AND ($3::boolean OR channel <> 'beta' OR public_to_users=true)
       ORDER BY version_code DESC LIMIT 1`,
      [channel, compatibleTracks, adminRequest]
    );
  }
  if (!result.rowCount) return { update: null };
  const row = result.rows[0];
  const signed = createPresignedObjectUrl({
    method: 'GET', bucket: 'guardian-private-updates', objectKey: row.object_key,
    expiresInSeconds: 300
  });
  return {
    update: {
      channel: row.channel, track: validateUpdateTrack(row.track), versionCode: row.version_code, versionName: row.version_name,
      sha256: row.sha256, signerSha256: row.signer_sha256, sizeBytes: Number(row.size_bytes),
      minSupportedVersionCode: row.min_supported_version_code,
      releaseNotes: row.release_notes, apkUrl: signed.url, urlExpiresAt: signed.expiresAt
    }
  };
}
async function listAdminUpdates(req, channel = null, track = null) {
  requireDatabase();
  requireAdmin(req);
  if (channel !== null) validateUpdateChannel(channel);
  if (track !== null) validateUpdateTrack(track);
  const compatibleTracks = track === 'PAID' ? ['PAID', 'LICENSE', 'PREMIUM'] : track === 'FREE' ? ['FREE'] : null;
  const result = channel && track
    ? await pool.query(
        `SELECT channel,track,version_code,version_name,sha256,size_bytes,min_supported_version_code,published,published_at,public_to_users
         FROM guardian_update_manifests WHERE channel=$1 AND track=ANY($2::text[]) ORDER BY version_code DESC LIMIT 100`,
        [channel, compatibleTracks]
      )
    : channel
      ? await pool.query(
          `SELECT channel,track,version_code,version_name,sha256,size_bytes,min_supported_version_code,published,published_at,public_to_users
           FROM guardian_update_manifests WHERE channel=$1 ORDER BY track,version_code DESC LIMIT 100`,
          [channel]
        )
      : await pool.query(
          `SELECT channel,track,version_code,version_name,sha256,size_bytes,min_supported_version_code,published,published_at,public_to_users
           FROM guardian_update_manifests ORDER BY channel,track,version_code DESC LIMIT 100`
        );
  return { updates: result.rows };
}

  async function handleNodeRequest(req, res) {
  try {
    const url = new URL(req.url, 'http://localhost');
    if (RATE_LIMITED_PATHS.has(url.pathname) || /^\/v1\/admin\/(?:licenses|support\/tickets)(?:\/|$)/.test(url.pathname)) {
      // Use the socket peer address; do not trust caller-supplied X-Forwarded-For.
      const peer = req.socket.remoteAddress || 'unknown';
      const rateLimitPath = url.pathname.startsWith('/v1/admin/licenses/')
        ? '/v1/admin/licenses/*'
        : /^\/v1\/admin\/support\/tickets\/[^/]+\/reply$/.test(url.pathname)
          ? '/v1/admin/support/tickets/*/reply'
          : url.pathname;
      // Shared PostgreSQL buckets keep limits consistent across API replicas.
      // The process-local limiter remains available only for isolated DB-less tests.
      let decision;
      try {
        decision = await rateLimit(`${peer}:${rateLimitPath}`);
      } catch (cause) {
        // Do not bypass limits when the shared store is unavailable; fail closed
        // and report service unavailability instead of an internal server error.
        throw Object.assign(new Error('요청 제한 저장소를 사용할 수 없습니다.'), {
          status: 503,
          cause
        });
      }
      res.setHeader('RateLimit-Limit', String(decision.limit));
      res.setHeader('RateLimit-Remaining', String(decision.remaining));
      if (!decision.allowed) {
        res.setHeader('Retry-After', String(decision.retryAfterSeconds));
        return json(res, 429, { error: '요청이 너무 많습니다. 잠시 후 다시 시도하세요.' });
      }
    }
    if (url.pathname.startsWith('/v1/admin/') && !['/v1/admin/auth/config','/v1/admin/auth/request-code','/v1/admin/auth/verify-code','/v1/admin/auth/neon-session'].includes(url.pathname)) {
      await authenticateAdminSession(req);
    }
    if (req.method === 'POST' && url.pathname === '/v1/internal/filter-notification') {
      if (req.guardianFilterPublisherAuthenticated !== true) {
        return json(res, 401, { error: 'filter_publisher_auth_required' });
      }
      const body = await readBody(req);
      const result = await sendFilterPublishNotification({
        environment, mailer, adminEmail: ADMIN_EMAIL, payload: body
      });
      return json(res, 200, result);
    }
    if (req.method === 'GET' && url.pathname === '/v1/admin/auth/config') {
      const enabled = NEON_AUTH_BASE_URL.startsWith('https://') && NEON_AUTH_JWKS_URL.startsWith('https://');
      return json(res, 200, {
        enabled,
        authBaseUrl: enabled ? NEON_AUTH_BASE_URL : null,
        adminEmail: /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(ADMIN_EMAIL) ? ADMIN_EMAIL : null
      });
    }
    if (req.method === 'POST' && url.pathname === '/v1/admin/auth/neon-session') {
      const body = await readBody(req);
      const result = await exchangeNeonAdminSession(body);
      return json(res, 200, { authenticated: result.authenticated, email: result.email, expiresIn: result.expiresIn }, { 'set-cookie': result.cookie });
    }
    if (req.method === 'POST' && url.pathname === '/v1/admin/auth/request-code') {
      const body = await readBody(req);
      return json(res, 200, await requestAdminOtp(body));
    }
    if (req.method === 'POST' && url.pathname === '/v1/admin/auth/verify-code') {
      const body = await readBody(req);
      const result = await verifyAdminOtp(body);
      return json(res, 200, { authenticated: result.authenticated, email: result.email, expiresIn: result.expiresIn }, { 'set-cookie': result.cookie });
    }
    if (req.method === 'POST' && url.pathname === '/v1/admin/auth/logout') {
      const result = await logoutAdmin(req);
      return json(res, 200, { loggedOut: result.loggedOut }, { 'set-cookie': result.cookie });
    }
    if (req.method === 'GET' && url.pathname === '/v1/admin/auth/verify') {
      // Credential verification is independent from database/signing readiness.
      if (req.guardianAdminAuthenticated !== true) requireAdmin(req);
      return json(res, 200, { authenticated: true, channels: ['admin'] });
    }
    if (req.method === 'GET' && url.pathname === '/v1/diagnostics/license-key') {
      // The RSA public key is intentionally public; never return the private signing key.
      return json(res, 200, {
        algorithm: 'RSA-SHA256',
        ...licenseSigningPublicKeyInfo(requireSigner())
      });
    }
    if (req.method === 'GET' && url.pathname === '/health') return json(res, 200, { ok: true, service: 'guardian-license-api' });
    if (req.method === 'GET' && url.pathname === '/ready') {
      try {
        requireEnv();
        requireSigner();
        const schema = await pool.query(
          `SELECT
             to_regclass('public.products') AS products,
             to_regclass('public.licenses') AS licenses,
             to_regclass('public.activations') AS activations,
             to_regclass('public.license_events') AS license_events,
             to_regclass('public.api_rate_limit_buckets') AS api_rate_limit_buckets,
             to_regclass('public.support_tickets') AS support_tickets,
             to_regclass('public.customers') AS customers,
             to_regclass('public.guardian_update_manifests') AS guardian_update_manifests,
             to_regclass('public.guardian_admin_auth_challenges') AS guardian_admin_auth_challenges,
             to_regclass('public.guardian_admin_sessions') AS guardian_admin_sessions,
             to_regclass('public.license_applications') AS license_applications`
        );
        const requiredTables = ['products', 'licenses', 'activations', 'license_events', 'api_rate_limit_buckets', 'support_tickets', 'customers', 'guardian_update_manifests', 'guardian_admin_auth_challenges', 'guardian_admin_sessions', 'license_applications'];
        if (requiredTables.some(table => !schema.rows[0]?.[table])) {
          throw new Error('license_database_schema_not_initialized');
        }
        await pool.query('SELECT 1');
        return json(res, 200, { ok: true, service: 'guardian-license-api', database: 'ready', signer: 'ready' });
      } catch {
        return json(res, 503, { ok: false, error: 'not_ready' });
      }
    }
    if (req.method === 'GET' && url.pathname === '/admin.js') {
      const script = options.adminAssets?.js ?? await readFile(new URL('../admin/admin.js', import.meta.url));
      res.writeHead(200, { 'content-type': 'text/javascript; charset=utf-8', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', 'x-frame-options': 'DENY', 'referrer-policy': 'no-referrer', 'permissions-policy': 'camera=(), microphone=(), geolocation=()' });
      return res.end(script);
    }
    if (req.method === 'GET' && url.pathname === '/admin-model.mjs') {
      const model = options.adminAssets?.model ?? await readFile(new URL('../admin/admin-model.mjs', import.meta.url));
      res.writeHead(200, { 'content-type': 'text/javascript; charset=utf-8', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', 'x-frame-options': 'DENY', 'referrer-policy': 'no-referrer' });
      return res.end(model);
    }
    if (req.method === 'GET' && url.pathname === '/admin') {
      const html = options.adminAssets?.html ?? await readFile(new URL('../admin/index.html', import.meta.url));
      res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', 'content-security-policy': `default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; connect-src 'self' ${environment.NEON_AUTH_BASE_URL ? new URL(environment.NEON_AUTH_BASE_URL).origin : "'none'"}; object-src 'none'; base-uri 'none'; frame-ancestors 'none'` });
      return res.end(html);
    }
    const updateChannelMatch = /^\/v1\/updates\/(stable|beta|dev)$/.exec(url.pathname);
    if (req.method === 'GET' && updateChannelMatch) {
      return json(res, 200, await getUpdateManifest(updateChannelMatch[1], req));
    }
    if (req.method === 'GET' && url.pathname === '/v1/admin/updates') {
      const track = url.searchParams.has('track') ? validateUpdateTrack(url.searchParams.get('track')) : null;
      return json(res, 200, await listAdminUpdates(req, url.searchParams.get('channel'), track));
    }
    if (req.method === 'GET' && url.pathname === '/v1/admin/licenses/applications') return json(res, 200, await listLicenseApplications(req));
    if (req.method === 'GET' && url.pathname === '/v1/admin/licenses') return json(res, 200, await listLicenses(req));
    const licenseKeyMatch = /^\/v1\/admin\/licenses\/([^/]+)\/key$/.exec(url.pathname);
    if (req.method === 'GET' && licenseKeyMatch) return json(res, 200, await getIssuedLicenseKey(licenseKeyMatch[1], req));
    if (req.method === 'GET' && url.pathname === '/v1/admin/support/tickets') return json(res, 200, await listSupportTickets(req));
    if (req.method === 'GET' && url.pathname === '/v1/admin/events') return json(res, 200, await listAuditEvents(req));
    if (req.method === 'GET' && url.pathname === '/v1/admin/customers') return json(res, 200, await listCustomers(req, url.searchParams.get('q') || ''));
    const customerLicensesMatch = /^\/v1\/admin\/customers\/([^/]+)\/licenses$/.exec(url.pathname);
    if (req.method === 'GET' && customerLicensesMatch) return json(res, 200, await listCustomerLicenses(customerLicensesMatch[1], req));
    const activationListMatch = /^\/v1\/admin\/licenses\/([^/]+)\/activations$/.exec(url.pathname);
    if (req.method === 'GET' && activationListMatch) {
      return json(res, 200, await listActivations(activationListMatch[1], req));
    }
    if (req.method !== 'POST') return json(res, 405, { error: 'method_not_allowed' });
    const body = await readBody(req);
    let result;
    if (url.pathname === '/v1/licenses/applications') result = await createLicenseApplication(body);
    else if (url.pathname === '/v1/licenses/applications/status') result = await getLicenseApplication(body);
    else if (url.pathname === '/v1/licenses/applications/acknowledge') result = await acknowledgeLicenseApplicationDelivery(body);
    else if (/^\/v1\/admin\/licenses\/applications\/[^/]+\/approve$/.test(url.pathname)) {
      result = await reviewLicenseApplication(url.pathname.split('/')[5], body, req, 'approve');
    } else if (/^\/v1\/admin\/licenses\/applications\/[^/]+\/reject$/.test(url.pathname)) {
      result = await reviewLicenseApplication(url.pathname.split('/')[5], body, req, 'reject');
    } else if (url.pathname === '/v1/admin/updates/upload-url') result = await createUpdateUploadUrl(body, req);
    else if (url.pathname === '/v1/admin/updates/publish') result = await publishUpdate(body, req);
    else if (url.pathname === '/v1/support/tickets') result = await createSupportTicket(body);
    else if (url.pathname === '/v1/support/tickets/lookup') result = await getSupportTicket(body.ticketRef, body.accessToken);
    else if (/^\/v1\/admin\/support\/tickets\/[^/]+\/reply$/.test(url.pathname)) {
      const id = url.pathname.split('/')[5];
      result = await replySupportTicket(id, body, req);
    }
    else if (url.pathname === '/v1/licenses/activate') result = await activate(body);
    else if (url.pathname === '/v1/licenses/refresh') result = await refresh(body);
    else if (url.pathname === '/v1/licenses/deactivate') result = await deactivate(body);
    else if (url.pathname === '/v1/licenses/status') {
      const device = validateDeviceBinding(body.deviceBinding);
      const licenseRef = validateLicenseRef(body.licenseRef);
      requireEnv();
      const r = await pool.query(
        `SELECT l.status,l.expires_at,l.license_ref FROM licenses l
         JOIN activations a ON a.license_id=l.id
         WHERE a.device_binding=$1 AND l.license_ref=$2 AND a.deactivated_at IS NULL
           AND l.status='active' AND (l.expires_at IS NULL OR l.expires_at>now())
         LIMIT 1`, [device, licenseRef]);
      result = r.rowCount ? { status: r.rows[0].status, expiresAt: r.rows[0].expires_at, licenseRef: r.rows[0].license_ref } : { status: 'free' };
    } else if (/^\/v1\/admin\/licenses\/[^/]+\/reissue$/.test(url.pathname)) {
      result = await reissueLicense(url.pathname.split('/')[4], req);
    } else if (/^\/v1\/admin\/licenses\/[^/]+\/email$/.test(url.pathname)) {
      result = await deliverIssuedLicenseEmail(url.pathname.split('/')[4], req);
    } else if (url.pathname === '/v1/admin/licenses' ) result = await createLicense({ ...body, req });
    else if (/^\/v1\/admin\/licenses\/[^/]+\/extend$/.test(url.pathname)) {
      result = await extendLicense(url.pathname.split('/')[4], body, req);
    } else if (url.pathname.startsWith('/v1/admin/licenses/') && url.pathname.endsWith('/revoke')) {
      const id = url.pathname.split('/')[4];
      result = await revokeLicense(id, req);
    } else {
      const activationMatch = /^\/v1\/admin\/licenses\/([^/]+)\/activations\/([^/]+)\/deactivate$/.exec(url.pathname);
      if (activationMatch) {
        result = await deactivateActivation(activationMatch[1], activationMatch[2], req);
      } else return json(res, 404, { error: 'not_found' });
    }
    return json(res, 200, result);
  } catch (error) {
    const status = Number.isInteger(error.status) ? error.status : 500;
    if (status >= 500) console.error('license_api_error', { name: error.name, message: error.message });
    return json(res, status, { error: status >= 500 ? 'internal_error' : error.message });
  }
  }

  return { handleNodeRequest, pool };
}
