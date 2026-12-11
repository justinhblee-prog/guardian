const OTP_TTL_MS = 10 * 60 * 1000;
const SESSION_TTL_MS = 8 * 60 * 60 * 1000;
const encoder = new TextEncoder();

function fail(message, status = 400) {
  return Object.assign(new Error(message), { status });
}
function hex(bytes) {
  return [...new Uint8Array(bytes)].map((value) => value.toString(16).padStart(2, '0')).join('');
}
function fromHex(value) {
  if (typeof value !== 'string' || !/^[a-f0-9]{64}$/i.test(value)) return new Uint8Array();
  return Uint8Array.from(value.match(/.{2}/g), (part) => Number.parseInt(part, 16));
}
function safeEqual(left, right) {
  const a = typeof left === 'string' ? encoder.encode(left) : left;
  const b = typeof right === 'string' ? encoder.encode(right) : right;
  let difference = a.length ^ b.length;
  const size = Math.max(a.length, b.length);
  for (let i = 0; i < size; i += 1) difference |= (a[i] || 0) ^ (b[i] || 0);
  return difference === 0;
}
function randomBytes(size) {
  return crypto.getRandomValues(new Uint8Array(size));
}
function randomCode() {
  const value = new DataView(randomBytes(4).buffer).getUint32(0);
  return String(100000 + (value % 900000));
}
function randomToken() {
  return btoa(String.fromCharCode(...randomBytes(32)))
    .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}
async function sha256(value) {
  return hex(await crypto.subtle.digest('SHA-256', encoder.encode(value)));
}
async function hmac(secret, value) {
  const key = await crypto.subtle.importKey(
    'raw', encoder.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']
  );
  return hex(await crypto.subtle.sign('HMAC', key, encoder.encode(value)));
}
function cookie(token, maxAgeSeconds = SESSION_TTL_MS / 1000) {
  return `guardian_admin_session=${token}; HttpOnly; Secure; SameSite=Strict; Path=/; Max-Age=${maxAgeSeconds}`;
}
function readCookie(request) {
  for (const part of (request.headers.get('cookie') || '').split(';')) {
    const index = part.indexOf('=');
    if (index >= 0 && part.slice(0, index).trim() === 'guardian_admin_session') {
      try { return decodeURIComponent(part.slice(index + 1).trim()); } catch { return ''; }
    }
  }
  return '';
}
function isEmailAddress(value) {
  const text = String(value || '').trim();
  const match = /<([^<>]+)>$/.exec(text);
  const address = match ? match[1].trim() : text;
  return /^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(address);
}
function authConfigured(env) {
  return Boolean(
    env.DB && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(String(env.GUARDIAN_ADMIN_EMAIL || '')) &&
    String(env.GUARDIAN_ADMIN_AUTH_SECRET || '').length >= 32 &&
    String(env.GUARDIAN_EMAIL_API_URL || '').startsWith('https://') &&
    String(env.GUARDIAN_EMAIL_API_TOKEN || '').length >= 16 &&
    /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(String(env.GUARDIAN_EMAIL_FROM || ''))
  );
}

async function sendOtpEmail(env, code) {
  const response = await fetch(env.GUARDIAN_EMAIL_API_URL, {
    method: 'POST',
    headers: {
      authorization: `Bearer ${env.GUARDIAN_EMAIL_API_TOKEN}`,
      'content-type': 'application/json'
    },
    body: JSON.stringify({
      from: env.GUARDIAN_EMAIL_FROM,
      to: [String(env.GUARDIAN_ADMIN_EMAIL).trim().toLowerCase()],
      subject: '[Guardian] 관리자 로그인 인증 코드',
      text: `Guardian 관리자 로그인 인증 코드: ${code}\n유효 시간은 10분입니다. 요청하지 않았다면 이 메일을 무시하세요.`
    })
  });
  if (!response.ok) throw fail('관리자 인증 메일 발송에 실패했습니다.', 503);
}

export async function requestAdminOtp(env, { email }, now = Date.now()) {
  if (!authConfigured(env)) throw fail('관리자 인증 또는 HTTPS 메일 API 설정이 구성되지 않았습니다.', 503);
  const expectedEmail = String(env.GUARDIAN_ADMIN_EMAIL).trim().toLowerCase();
  if (typeof email !== 'string' || email.trim().toLowerCase() !== expectedEmail) {
    throw fail('관리자 이메일 인증에 실패했습니다.', 401);
  }
  const recent = await env.DB.prepare(
    'SELECT count(*) AS count FROM guardian_admin_auth_challenges WHERE email=? AND created_at>?'
  ).bind(expectedEmail, now - 15 * 60 * 1000).first();
  if (Number(recent?.count || 0) >= 3) throw fail('인증 코드 요청 횟수를 초과했습니다. 15분 후 다시 시도하세요.', 429);

  const code = randomCode();
  const id = crypto.randomUUID();
  const codeHash = await hmac(env.GUARDIAN_ADMIN_AUTH_SECRET, `${id}:${code}`);
  await env.DB.batch([
    env.DB.prepare('UPDATE guardian_admin_auth_challenges SET consumed_at=? WHERE email=? AND consumed_at IS NULL')
      .bind(now, expectedEmail),
    env.DB.prepare('INSERT INTO guardian_admin_auth_challenges(id,email,code_hash,expires_at,created_at) VALUES(?,?,?,?,?)')
      .bind(id, expectedEmail, codeHash, now + OTP_TTL_MS, now)
  ]);
  try {
    await sendOtpEmail(env, code);
  } catch (error) {
    await env.DB.prepare('UPDATE guardian_admin_auth_challenges SET consumed_at=? WHERE id=? AND consumed_at IS NULL')
      .bind(now, id).run();
    throw error;
  }
  return { sent: true, expiresIn: OTP_TTL_MS / 1000 };
}

export async function verifyAdminOtp(env, { email, code }, now = Date.now()) {
  if (!authConfigured(env)) throw fail('관리자 인증 설정이 구성되지 않았습니다.', 503);
  const expectedEmail = String(env.GUARDIAN_ADMIN_EMAIL).trim().toLowerCase();
  if (typeof email !== 'string' || email.trim().toLowerCase() !== expectedEmail ||
      typeof code !== 'string' || !/^\d{6}$/.test(code)) {
    throw fail('인증 코드가 올바르지 않습니다.', 401);
  }
  const challenge = await env.DB.prepare(
    'SELECT id,code_hash,attempts FROM guardian_admin_auth_challenges WHERE email=? AND consumed_at IS NULL AND expires_at>? ORDER BY created_at DESC LIMIT 1'
  ).bind(expectedEmail, now).first();
  if (!challenge || Number(challenge.attempts) >= 5) {
    throw fail('인증 코드가 만료되었거나 시도 횟수를 초과했습니다.', 401);
  }
  const suppliedHash = await hmac(env.GUARDIAN_ADMIN_AUTH_SECRET, `${challenge.id}:${code}`);
  if (!safeEqual(fromHex(challenge.code_hash), fromHex(suppliedHash))) {
    await env.DB.prepare(
      'UPDATE guardian_admin_auth_challenges SET attempts=attempts+1 WHERE id=? AND consumed_at IS NULL AND attempts<5'
    ).bind(challenge.id).run();
    throw fail('인증 코드가 올바르지 않습니다.', 401);
  }

  const token = randomToken();
  const consumed = await env.DB.prepare(
    'UPDATE guardian_admin_auth_challenges SET consumed_at=? WHERE id=? AND email=? AND code_hash=? AND consumed_at IS NULL AND expires_at>? AND attempts<5 RETURNING id'
  ).bind(now, challenge.id, expectedEmail, suppliedHash, now).all();
  if (!consumed.results?.length) throw fail('인증 코드가 이미 사용되었거나 만료되었습니다.', 401);

  const tokenHash = await sha256(token);
  await env.DB.prepare(
    'INSERT INTO guardian_admin_sessions(token_hash,email,expires_at,created_at,last_seen_at) VALUES(?,?,?,?,?)'
  ).bind(tokenHash, expectedEmail, now + SESSION_TTL_MS, now, now).run();
  return {
    authenticated: true,
    email: expectedEmail,
    expiresIn: SESSION_TTL_MS / 1000,
    setCookie: cookie(token)
  };
}

export async function authenticateAdminSession(env, request, now = Date.now()) {
  const token = readCookie(request);
  if (!token || token.length < 32) return null;
  const tokenHash = await sha256(token);
  const session = await env.DB.prepare(
    'SELECT email FROM guardian_admin_sessions WHERE token_hash=? AND expires_at>?'
  ).bind(tokenHash, now).first();
  if (!session) return null;
  await env.DB.prepare('UPDATE guardian_admin_sessions SET last_seen_at=? WHERE token_hash=?')
    .bind(now, tokenHash).run();
  return { email: session.email };
}

export async function logoutAdmin(env, request) {
  const token = readCookie(request);
  if (token) {
    const tokenHash = await sha256(token);
    await env.DB.prepare('DELETE FROM guardian_admin_sessions WHERE token_hash=?').bind(tokenHash).run();
  }
  return { loggedOut: true, setCookie: cookie('', 0) };
}
