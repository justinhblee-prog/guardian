import test from 'node:test';
import assert from 'node:assert/strict';
import {
  requestAdminOtp, verifyAdminOtp, authenticateAdminSession, logoutAdmin
} from '../src/admin-auth.mjs';

class MemoryD1 {
  constructor() { this.challenges = []; this.sessions = new Map(); }
  prepare(sql) {
    const db = this;
    let values = [];
    const statement = {
      bind(...args) { values = args; return statement; },
      async first() {
        if (sql.includes('count(*) AS count')) {
          return { count: db.challenges.filter((x) => x.email === values[0] && x.created_at > values[1]).length };
        }
        if (sql.startsWith('SELECT id,code_hash,attempts')) {
          return [...db.challenges].reverse().find((x) => x.email === values[0] && x.consumed_at === null && x.expires_at > values[1]) || null;
        }
        if (sql.startsWith('SELECT email FROM guardian_admin_sessions')) {
          const row = db.sessions.get(values[0]);
          return row && row.expires_at > values[1] ? { email: row.email } : null;
        }
        return null;
      },
      async all() {
        if (sql.startsWith('UPDATE guardian_admin_auth_challenges SET consumed_at')) {
          const row = db.challenges.find((x) => x.id === values[1] && x.email === values[2] && x.code_hash === values[3] && x.consumed_at === null && x.expires_at > values[4] && x.attempts < 5);
          if (!row) return { results: [] };
          row.consumed_at = values[0];
          return { results: [{ id: row.id }] };
        }
        return { results: [] };
      },
      async run() {
        if (sql.startsWith('UPDATE guardian_admin_auth_challenges SET consumed_at=? WHERE email')) {
          for (const row of db.challenges) if (row.email === values[1] && row.consumed_at === null) row.consumed_at = values[0];
        } else if (sql.startsWith('INSERT INTO guardian_admin_auth_challenges')) {
          db.challenges.push({ id: values[0], email: values[1], code_hash: values[2], expires_at: values[3], created_at: values[4], consumed_at: null, attempts: 0 });
        } else if (sql.startsWith('UPDATE guardian_admin_auth_challenges SET attempts')) {
          const row = db.challenges.find((x) => x.id === values[0] && x.consumed_at === null && x.attempts < 5);
          if (row) row.attempts += 1;
        } else if (sql.startsWith('INSERT INTO guardian_admin_sessions')) {
          db.sessions.set(values[0], { email: values[1], expires_at: values[2] });
        } else if (sql.startsWith('UPDATE guardian_admin_sessions')) {
          // Session last-seen update does not affect the auth assertion.
        } else if (sql.startsWith('DELETE FROM guardian_admin_sessions')) {
          db.sessions.delete(values[0]);
        }
        return { meta: { changes: 1 } };
      }
    };
    return statement;
  }
  async batch(statements) {
    for (const statement of statements) await statement.run();
    return [];
  }
}

function makeEnv() {
  const sent = [];
  const env = {
    DB: new MemoryD1(),
    GUARDIAN_ADMIN_EMAIL: 'owner@example.invalid',
    GUARDIAN_ADMIN_AUTH_SECRET: 'x'.repeat(64),
    GUARDIAN_EMAIL_API_URL: 'https://email.example.invalid/send',
    GUARDIAN_EMAIL_API_TOKEN: 't'.repeat(32),
    GUARDIAN_EMAIL_FROM: 'Guardian <no-reply@example.invalid>'
  };
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    sent.push(JSON.parse(options.body));
    return new Response(null, { status: 202 });
  };
  return { env, sent, restore: () => { globalThis.fetch = originalFetch; } };
}

test('OTP request only sends to the configured admin and stores a hash', async () => {
  const { env, sent, restore } = makeEnv();
  try {
    const result = await requestAdminOtp(env, { email: 'OWNER@example.invalid' }, 1_000);
    assert.equal(result.sent, true);
    assert.equal(sent.length, 1);
    assert.deepEqual(sent[0].to, ['owner@example.invalid']);
    assert.equal(env.DB.challenges[0].code_hash.length, 64);
    assert.notEqual(env.DB.challenges[0].code_hash, sent[0].text.match(/\d{6}/)?.[0]);
  } finally { restore(); }
});

test('OTP cannot be requested for a non-admin email', async () => {
  const { env, restore } = makeEnv();
  try {
    await assert.rejects(requestAdminOtp(env, { email: 'attacker@example.invalid' }, 1_000), { status: 401 });
  } finally { restore(); }
});

test('OTP verification creates a hashed session and logout revokes it', async () => {
  const { env, sent, restore } = makeEnv();
  try {
    await requestAdminOtp(env, { email: 'owner@example.invalid' }, 1_000);
    const code = sent[0].text.match(/\d{6}/)[0];
    const verified = await verifyAdminOtp(env, { email: 'owner@example.invalid', code }, 2_000);
    assert.equal(verified.authenticated, true);
    assert.match(verified.setCookie, /HttpOnly; Secure; SameSite=Strict/);
    const request = new Request('https://guardian.example/admin', { headers: { cookie: verified.setCookie.split(';')[0] } });
    const session = await authenticateAdminSession(env, request, 3_000);
    assert.equal(session.email, 'owner@example.invalid');
    const loggedOut = await logoutAdmin(env, request);
    assert.equal(loggedOut.loggedOut, true);
    assert.equal(await authenticateAdminSession(env, request, 4_000), null);
  } finally { restore(); }
});

test('OTP is one-time and expired sessions are rejected', async () => {
  const { env, sent, restore } = makeEnv();
  try {
    await requestAdminOtp(env, { email: 'owner@example.invalid' }, 1_000);
    const code = sent[0].text.match(/\d{6}/)[0];
    const verified = await verifyAdminOtp(env, { email: 'owner@example.invalid', code }, 2_000);
    await assert.rejects(verifyAdminOtp(env, { email: 'owner@example.invalid', code }, 3_000), { status: 401 });
    const request = new Request('https://guardian.example/admin', { headers: { cookie: verified.setCookie.split(';')[0] } });
    assert.equal(await authenticateAdminSession(env, request, 2_000 + 8 * 60 * 60 * 1000 + 1), null);
  } finally { restore(); }
});

test('OTP attempts are counted and five failures block verification', async () => {
  const { env, restore } = makeEnv();
  try {
    await requestAdminOtp(env, { email: 'owner@example.invalid' }, 1_000);
    for (let i = 0; i < 5; i += 1) {
      await assert.rejects(verifyAdminOtp(env, { email: 'owner@example.invalid', code: '000000' }, 2_000 + i));
    }
    assert.equal(env.DB.challenges[0].attempts, 5);
  } finally { restore(); }
});
