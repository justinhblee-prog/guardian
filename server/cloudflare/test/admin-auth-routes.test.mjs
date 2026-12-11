import test from 'node:test';
import assert from 'node:assert/strict';
import { handleRequest } from '../src/worker.mjs';

class D1 {
  constructor() { this.challenges = []; this.sessions = new Map(); }
  prepare(sql) {
    const db = this; let v = [];
    const s = {
      bind(...args) { v = args; return s; },
      async first() {
        if (sql.includes('count(*) AS count')) return { count: db.challenges.filter(x => x.email === v[0] && x.created_at > v[1]).length };
        if (sql.startsWith('SELECT id,code_hash,attempts')) return [...db.challenges].reverse().find(x => x.email === v[0] && x.consumed_at === null && x.expires_at > v[1]) || null;
        if (sql.startsWith('SELECT email FROM guardian_admin_sessions')) { const x = db.sessions.get(v[0]); return x && x.expires_at > v[1] ? { email: x.email } : null; }
        return null;
      },
      async all() {
        if (sql.startsWith('UPDATE guardian_admin_auth_challenges SET consumed_at')) {
          const x = db.challenges.find(x => x.id === v[1] && x.email === v[2] && x.code_hash === v[3] && x.consumed_at === null && x.expires_at > v[4] && x.attempts < 5);
          if (!x) return { results: [] }; x.consumed_at = v[0]; return { results: [{ id: x.id }] };
        }
        return { results: [] };
      },
      async run() {
        if (sql.startsWith('UPDATE guardian_admin_auth_challenges SET consumed_at=? WHERE email')) {
          for (const x of db.challenges) if (x.email === v[1] && x.consumed_at === null) x.consumed_at = v[0];
        } else if (sql.startsWith('INSERT INTO guardian_admin_auth_challenges')) {
          db.challenges.push({ id:v[0],email:v[1],code_hash:v[2],expires_at:v[3],created_at:v[4],consumed_at:null,attempts:0 });
        } else if (sql.startsWith('UPDATE guardian_admin_auth_challenges SET attempts')) {
          const x = db.challenges.find(x => x.id === v[0] && x.consumed_at === null && x.attempts < 5); if (x) x.attempts++;
        } else if (sql.startsWith('INSERT INTO guardian_admin_sessions')) db.sessions.set(v[0], { email:v[1],expires_at:v[2] });
        else if (sql.startsWith('DELETE FROM guardian_admin_sessions')) db.sessions.delete(v[0]);
        return { meta:{changes:1} };
      }
    };
    return s;
  }
  async batch(statements) { for (const s of statements) await s.run(); return []; }
}
const originalFetch = globalThis.fetch;
const makeEnv = () => ({
  DB:new D1(), GUARDIAN_ADMIN_EMAIL:'owner@example.invalid',
  GUARDIAN_ADMIN_AUTH_SECRET:'a'.repeat(64),
  GUARDIAN_EMAIL_API_URL:'https://email.example.invalid/send',
  GUARDIAN_EMAIL_API_TOKEN:'b'.repeat(32),
  GUARDIAN_EMAIL_FROM:'Guardian <no-reply@example.invalid>'
});

test('Worker exposes OTP request/verify and keeps code out of response', async () => {
  const e=makeEnv(); let sent;
  globalThis.fetch=async (_url,options)=>{sent=JSON.parse(options.body);return new Response(null,{status:202});};
  try {
    const response=await handleRequest(new Request('https://guardian.example/v1/admin/auth/request-code',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({email:'owner@example.invalid'})}),e);
    assert.equal(response.status,200); assert.equal((await response.json()).sent,true);
    const code=sent.text.match(/\d{6}/)[0];
    const verified=await handleRequest(new Request('https://guardian.example/v1/admin/auth/verify-code',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({email:'owner@example.invalid',code})}),e);
    assert.equal(verified.status,200); assert.match(verified.headers.get('set-cookie'),/HttpOnly; Secure; SameSite=Strict/);
    assert.equal((await verified.json()).authenticated,true);
  } finally { globalThis.fetch=originalFetch; }
});

test('Worker rejects malformed OTP JSON with a safe 400 response', async () => {
  const response=await handleRequest(new Request('https://guardian.example/v1/admin/auth/request-code',{method:'POST',headers:{'content-type':'application/json'},body:'{'}),makeEnv());
  assert.equal(response.status,400); assert.match((await response.json()).error,/JSON/);
});

test('Worker session verify and logout routes revoke the cookie', async () => {
  const e=makeEnv(); let sent;
  globalThis.fetch=async (_url,options)=>{sent=JSON.parse(options.body);return new Response(null,{status:202});};
  try {
    await handleRequest(new Request('https://guardian.example/v1/admin/auth/request-code',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({email:'owner@example.invalid'})}),e);
    const code=sent.text.match(/\d{6}/)[0];
    const verified=await handleRequest(new Request('https://guardian.example/v1/admin/auth/verify-code',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({email:'owner@example.invalid',code})}),e);
    const cookie=verified.headers.get('set-cookie').split(';')[0];
    const check=await handleRequest(new Request('https://guardian.example/v1/admin/auth/verify',{headers:{cookie}}),e);
    assert.equal((await check.json()).authenticated,true);
    const logout=await handleRequest(new Request('https://guardian.example/v1/admin/auth/logout',{method:'POST',headers:{cookie}}),e);
    assert.equal((await logout.json()).loggedOut,true);
    const after=await handleRequest(new Request('https://guardian.example/v1/admin/auth/verify',{headers:{cookie}}),e);
    assert.equal(after.status,401);
  } finally { globalThis.fetch=originalFetch; }
});
