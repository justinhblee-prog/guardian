import test from 'node:test';
import assert from 'node:assert/strict';
import { createNeonLicenseHandler } from '../functions/guardianapi/index.mjs';

function createSessionPool({ authorized = true } = {}) {
  let adminSession = null;
  return {
    async query(sql, values = []) {
      const statement = String(sql);
      if (statement.includes('FROM neon_auth.session s JOIN neon_auth."user" u')) {
        return authorized && values[0] === 'verified-neon-session-token-'.padEnd(48, 'x')
          ? { rowCount: 1, rows: [{ email: 'admin@example.test' }] }
          : { rowCount: 0, rows: [] };
      }
      if (statement.includes('INSERT INTO guardian_admin_sessions')) {
        adminSession = { tokenHash: values[0], email: values[1] };
        return { rowCount: 1, rows: [] };
      }
      if (statement.includes('SELECT email FROM guardian_admin_sessions')) {
        return adminSession && adminSession.tokenHash === values[0]
          ? { rowCount: 1, rows: [{ email: adminSession.email }] }
          : { rowCount: 0, rows: [] };
      }
      if (statement.includes('UPDATE guardian_admin_sessions SET last_seen_at')) {
        return { rowCount: 1, rows: [] };
      }
      if (statement.includes('DELETE FROM guardian_admin_sessions')) {
        if (adminSession?.tokenHash === values[0]) adminSession = null;
        return { rowCount: 1, rows: [] };
      }
      throw new Error('Unexpected SQL in admin session test: ' + statement);
    }
  };
}

function createHandler(pool) {
  return createNeonLicenseHandler({
    NODE_ENV: 'test',
    DATABASE_URL: 'postgres://guardian-test/guardian',
    GUARDIAN_ADMIN_TOKEN: '',
    GUARDIAN_LICENSE_LOOKUP_SECRET: '',
    GUARDIAN_LICENSE_PRIVATE_KEY: ''
  }, {
    pool,
    rateLimit: async () => ({ allowed: true, limit: 30, remaining: 29, retryAfterSeconds: 0 })
  });
}

const sessionToken = 'verified-neon-session-token-'.padEnd(48, 'x');

test('Neon Auth session exchanges into an HttpOnly admin cookie and logout revokes it', async () => {
  const handler = createHandler(createSessionPool());
  const exchange = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/neon-session', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ sessionToken })
  }));
  assert.equal(exchange.status, 200);
  assert.deepEqual(await exchange.json(), {
    authenticated: true,
    email: 'admin@example.test',
    expiresIn: 8 * 60 * 60
  });
  const cookieHeader = exchange.headers.get('set-cookie');
  assert.match(cookieHeader, /^guardian_admin_session=[A-Za-z0-9_-]{40,};/);
  assert.match(cookieHeader, /HttpOnly/);
  assert.match(cookieHeader, /Secure/);
  assert.match(cookieHeader, /SameSite=Strict/);
  const cookie = cookieHeader.split(';', 1)[0];

  const verified = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/verify', {
    headers: { cookie }
  }));
  assert.equal(verified.status, 200);
  assert.deepEqual(await verified.json(), { authenticated: true, channels: ['admin'] });

  const logout = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/logout', {
    method: 'POST',
    headers: { cookie, 'content-type': 'application/json' },
    body: '{}'
  }));
  assert.equal(logout.status, 200);
  assert.deepEqual(await logout.json(), { loggedOut: true });

  const afterLogout = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/verify', {
    headers: { cookie }
  }));
  assert.equal(afterLogout.status, 401);
});

test('Neon Auth exchange rejects sessions without a verified admin role', async () => {
  const handler = createHandler(createSessionPool({ authorized: false }));
  const response = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/neon-session', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ sessionToken })
  }));
  assert.equal(response.status, 401);
  assert.deepEqual(await response.json(), {
    error: 'Neon Auth 이메일 인증 또는 관리자 권한을 확인할 수 없습니다. 새 인증 코드를 요청하세요.'
  });
});

test('Neon Auth exchange rejects malformed session tokens before database lookup', async () => {
  const handler = createHandler(createSessionPool());
  const response = await handler.fetch(new Request('https://guardian.example/v1/admin/auth/neon-session', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ sessionToken: 'short' })
  }));
  assert.equal(response.status, 401);
});
