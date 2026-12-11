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
  'guardian_update_manifests'
];

const REQUIRED_SECRETS = [
  'GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64',
  'GUARDIAN_LICENSE_LOOKUP_SECRET',
  'GUARDIAN_ADMIN_EMAIL',
  'GUARDIAN_ADMIN_AUTH_SECRET',
  'GUARDIAN_EMAIL_API_URL',
  'GUARDIAN_EMAIL_API_TOKEN'
];

function json(status, value) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      'cache-control': 'no-store',
      'x-content-type-options': 'nosniff',
      'x-frame-options': 'DENY',
      'referrer-policy': 'no-referrer',
      'permissions-policy': 'camera=(), microphone=(), geolocation=()'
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

export async function handleRequest(request, env) {
  const url = new URL(request.url);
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

  // No production API route is exposed until its D1/auth/crypto implementation
  // has passed parity tests. Never fall through to the Neon implementation.
  return json(404, { error: 'Not found' });
}

export default {
  fetch(request, env) {
    return handleRequest(request, env);
  }
};
