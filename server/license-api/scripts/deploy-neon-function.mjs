import { createPrivateKey, createPublicKey, verify as rsaVerify } from 'node:crypto';
import { validateGooglePlayConfig } from '../src/google-play-config.mjs';
import { readFile, stat } from 'node:fs/promises';
import pg from 'pg';
import { basename, resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const { Pool } = pg;

const required = [
  'NEON_API_KEY',
  'NEON_PROJECT_ID',
  'NEON_BRANCH_ID'
];

function requiredValue(name) {
  const value = process.env[name];
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(`Required deployment configuration is missing: ${name}.`);
  }
  return value.trim();
}

async function validateSecrets() {
  const values = Object.fromEntries(required.map(name => [name, requiredValue(name)]));
  // Existing Neon Function secrets are preserved when the deployment omits
  // the environment field. This lets CI deploy code without copying long-lived
  // production secrets into GitHub Actions.
  const adminToken = process.env.GUARDIAN_ADMIN_TOKEN?.trim() || '';
  if (adminToken && adminToken.length < 32) {
    throw new Error('GUARDIAN_ADMIN_TOKEN must contain at least 32 characters when supplied.');
  }
  if (adminToken) values.GUARDIAN_ADMIN_TOKEN = adminToken;

  // License secrets are only replaced as a complete, matching set.
  const lookupSecret = process.env.GUARDIAN_LICENSE_LOOKUP_SECRET?.trim() || '';
  const rawPrivateKey = process.env.GUARDIAN_LICENSE_PRIVATE_KEY?.trim() || '';
  if (Boolean(lookupSecret) !== Boolean(rawPrivateKey)) {
    throw new Error('GUARDIAN_LICENSE_LOOKUP_SECRET and GUARDIAN_LICENSE_PRIVATE_KEY must be configured together.');
  }

  const gradlePath = new URL('../../../android/app/build.gradle.kts', import.meta.url);
  const gradleSource = await readFile(gradlePath, 'utf8');
  const apiUrlMatch = /val guardianLicenseApiBaseUrl\s*=\s*[\s\S]*?\.getOrElse\("([^"]+)"\)/.exec(gradleSource);
  if (!apiUrlMatch) throw new Error('Could not read the default license API URL pinned in Android build configuration.');
  values.GUARDIAN_LICENSE_API_BASE_URL = (process.env.GUARDIAN_LICENSE_API_BASE_URL || apiUrlMatch[1]).trim().replace(/\/+$/, '');
  values.NEON_DATABASE_NAME = process.env.NEON_DATABASE_NAME?.trim() || 'guardian';
  values.NEON_DATABASE_ROLE = process.env.NEON_DATABASE_ROLE?.trim() || 'guardian';

  const expectedPublicKey = (process.env.GUARDIAN_LICENSE_PUBLIC_KEY || '').trim();
  if (expectedPublicKey) values.GUARDIAN_LICENSE_PUBLIC_KEY = expectedPublicKey;
  if (lookupSecret && rawPrivateKey) {
    if (lookupSecret.length < 32) {
      throw new Error('GUARDIAN_LICENSE_LOOKUP_SECRET must contain at least 32 characters.');
    }
  const pem = rawPrivateKey.replace(/\\n/g, '\n');
    const key = createPrivateKey(pem);
    const bits = key.asymmetricKeyDetails?.modulusLength ?? 0;
    if (key.asymmetricKeyType !== 'rsa' || bits < 2048 || bits > 4096) {
      throw new Error('GUARDIAN_LICENSE_PRIVATE_KEY must be an RSA key between 2048 and 4096 bits.');
    }

    // Bind the deployed signer to the key actually pinned by the Android source.
    // A syntactically valid but unrelated RSA key would make every license fail
    // verification on already-installed clients.
    // Never fall back to an unrelated key embedded in Gradle. The same explicit
    // repository variable is supplied to the Android build and the Neon deployment.
    if (!expectedPublicKey) {
      throw new Error('GUARDIAN_LICENSE_PUBLIC_KEY is required when license signing is enabled.');
    }
    let expectedKey;
    try {
      expectedKey = createPublicKey({
        key: Buffer.from(expectedPublicKey, 'base64'),
        format: 'der',
        type: 'spki'
      });
    } catch {
      throw new Error('GUARDIAN_LICENSE_PUBLIC_KEY must be a valid Base64 X.509 RSA public key.');
    }
    const expectedBits = expectedKey.asymmetricKeyDetails?.modulusLength ?? 0;
    if (expectedKey.asymmetricKeyType !== 'rsa' || expectedBits < 2048 || expectedBits > 4096) {
      throw new Error('GUARDIAN_LICENSE_PUBLIC_KEY must be an RSA key between 2048 and 4096 bits.');
    }
    const derivedPublicKey = createPublicKey(key).export({ type: 'spki', format: 'der' }).toString('base64');
    if (derivedPublicKey !== expectedPublicKey) {
      throw new Error('License private key does not match GUARDIAN_LICENSE_PUBLIC_KEY. Refusing deployment.');
    }
    values.GUARDIAN_LICENSE_LOOKUP_SECRET = lookupSecret;
    values.GUARDIAN_LICENSE_PRIVATE_KEY = pem;
    values.GUARDIAN_LICENSE_PUBLIC_KEY = expectedPublicKey;
  }
  const googlePlay = validateGooglePlayConfig(process.env);
  if (googlePlay) {
    if (!lookupSecret || !rawPrivateKey) {
      throw new Error('Google Play subscriptions require the Guardian license signer and lookup secret to be configured first.');
    }
    values.GOOGLE_PLAY_PACKAGE_NAME = googlePlay.packageName;
    values.GOOGLE_PLAY_PRODUCT_IDS = googlePlay.productIds;
    values.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON = googlePlay.serviceAccountJson;
    values.GOOGLE_PLAY_RTDN_AUDIENCE = googlePlay.rtdnAudience;
    values.GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT_EMAIL = googlePlay.rtdnServiceAccountEmail;
  }
  return values;
}

async function neonRequest(url, apiKey, init = {}) {
  const response = await fetch(url, {
    ...init,
    headers: {
      authorization: `Bearer ${apiKey}`,
      ...(init.body instanceof FormData ? {} : { accept: 'application/json' }),
      ...init.headers
    },
    signal: AbortSignal.timeout(30_000)
  });
  if (!response.ok) {
    // Never print request bodies or secret-bearing environment values.
    throw new Error(`Neon API request failed with HTTP ${response.status}.`);
  }
  return response.json();
}

async function applyProductionMigrations(values) {
  const query = new URLSearchParams({
    branch_id: values.NEON_BRANCH_ID,
    database_name: values.NEON_DATABASE_NAME,
    role_name: values.NEON_DATABASE_ROLE,
    pooled: 'false'
  });
  const connectionInfo = await neonRequest(
    `https://console.neon.tech/api/v2/projects/${encodeURIComponent(values.NEON_PROJECT_ID)}/connection_uri?${query}`,
    values.NEON_API_KEY
  );
  const connectionString = connectionInfo?.uri;
  if (typeof connectionString !== 'string' || !/^postgres(?:ql)?:\/\//.test(connectionString) || /-pooler\./i.test(new URL(connectionString).hostname)) {
    throw new Error('Neon did not return a valid direct PostgreSQL connection URI.');
  }

  const pool = new Pool({
    connectionString,
    max: 1,
    connectionTimeoutMillis: 10_000,
    idleTimeoutMillis: 10_000,
    statement_timeout: 30_000,
    query_timeout: 35_000
  });
  try {
    const baseSchema = await pool.query(`
      SELECT
        to_regclass('public.licenses') AS licenses,
        to_regclass('public.products') AS products,
        (SELECT is_nullable FROM information_schema.columns
         WHERE table_schema='public' AND table_name='licenses' AND column_name='expires_at') AS expiry_nullable
    `);
    const before = baseSchema.rows[0];
    if (!before?.licenses || !before?.products || !before?.expiry_nullable) {
      throw new Error('Existing Guardian license base schema is incomplete; refusing automatic migration.');
    }

    const migrations = [
      '002_shared_rate_limit_buckets.sql',
      '003_support_tickets.sql',
      '004_customers.sql',
      '005_shared_guardian_product.sql',
      '006_private_update_channels.sql',
      '007_google_play_billing.sql',
      '008_perpetual_licenses.sql'
    ];
    for (const filename of migrations) {
      const sql = await readFile(new URL(`../migrations/${filename}`, import.meta.url), 'utf8');
      await pool.query(sql);
      console.log(`Applied idempotent Neon migration ${filename}.`);
    }

    const verification = await pool.query(`
      SELECT
        (SELECT is_nullable FROM information_schema.columns
         WHERE table_schema='public' AND table_name='licenses' AND column_name='expires_at') AS expiry_nullable,
        to_regclass('public.api_rate_limit_buckets') AS rate_limits,
        to_regclass('public.support_tickets') AS support_tickets,
        to_regclass('public.customers') AS customers,
        to_regclass('public.guardian_update_manifests') AS update_manifests,
        to_regclass('public.google_play_purchases') AS play_purchases,
        to_regclass('public.google_play_rtdn_events') AS play_rtdn,
        (SELECT code FROM products WHERE code='guardian-pro' AND active=true LIMIT 1) AS shared_product
    `);
    const row = verification.rows[0];
    if (row.expiry_nullable !== 'YES' ||
        row.rate_limits !== 'api_rate_limit_buckets' ||
        row.support_tickets !== 'support_tickets' ||
        row.customers !== 'customers' ||
        row.update_manifests !== 'guardian_update_manifests' ||
        row.play_purchases !== 'google_play_purchases' ||
        row.play_rtdn !== 'google_play_rtdn_events' ||
        row.shared_product !== 'guardian-pro') {
      throw new Error('Neon production schema verification failed after migrations.');
    }
    console.log('Neon production schema verified, including perpetual-license expiry support.');
  } finally {
    await pool.end();
  }
}

async function main() {
  const values = await validateSecrets();
  const zipPath = resolve(process.argv[2] || '');
  if (!process.argv[2]) throw new Error('Usage: node scripts/deploy-neon-function.mjs <function-bundle.zip>');
  const zipInfo = await stat(zipPath);
  if (!zipInfo.isFile() || zipInfo.size < 100) throw new Error('Function bundle ZIP is missing or unexpectedly small.');
  const zipBytes = await readFile(zipPath);

  // Only migrate after deployment secrets and the release bundle pass preflight.
  // Migrations are idempotent and additive; a schema mismatch stops Function deployment.
  await applyProductionMigrations(values);

  const base = `https://console.neon.tech/api/v2/projects/${encodeURIComponent(values.NEON_PROJECT_ID)}/branches/${encodeURIComponent(values.NEON_BRANCH_ID)}/functions/guardianapi`;
  const environment = {};
  const hasCompleteManagedSecrets = Boolean(
    values.GUARDIAN_ADMIN_TOKEN &&
    values.GUARDIAN_LICENSE_LOOKUP_SECRET &&
    values.GUARDIAN_LICENSE_PRIVATE_KEY &&
    values.GUARDIAN_LICENSE_PUBLIC_KEY
  );
  if (hasCompleteManagedSecrets) {
    Object.assign(environment, {
      GUARDIAN_ADMIN_TOKEN: values.GUARDIAN_ADMIN_TOKEN,
      GUARDIAN_LICENSE_LOOKUP_SECRET: values.GUARDIAN_LICENSE_LOOKUP_SECRET,
      GUARDIAN_LICENSE_PRIVATE_KEY: values.GUARDIAN_LICENSE_PRIVATE_KEY,
      GUARDIAN_LICENSE_PUBLIC_KEY: values.GUARDIAN_LICENSE_PUBLIC_KEY,
      PG_POOL_MAX: '5',
      GUARDIAN_RATE_LIMIT_WINDOW_MS: '60000',
      GUARDIAN_RATE_LIMIT_MAX: '30',
      GOOGLE_PLAY_PACKAGE_NAME: values.GOOGLE_PLAY_PACKAGE_NAME || 'com.guardian.adblock'
    });
    for (const name of [
      'GOOGLE_PLAY_PRODUCT_IDS',
      'GOOGLE_PLAY_SERVICE_ACCOUNT_JSON',
      'GOOGLE_PLAY_RTDN_AUDIENCE',
      'GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT_EMAIL'
    ]) {
      if (values[name]) environment[name] = values[name];
    }
  }

  const form = new FormData();
  form.append('zip', new Blob([zipBytes], { type: 'application/zip' }), basename(zipPath));
  form.append('runtime', 'nodejs24');
  // Omit environment entirely unless a complete secret set was supplied.
  // Neon then preserves the current production function environment verbatim.
  if (Object.keys(environment).length) form.append('environment', JSON.stringify(environment));
  const requested = await neonRequest(`${base}/deployments`, values.NEON_API_KEY, {
    method: 'POST',
    body: form
  });
  const deploymentId = requested.id ?? requested.deployment_id ?? requested.deploymentId ?? requested.deployment?.id ?? requested.deployment?.deployment_id ?? requested.data?.id;
  if (deploymentId === undefined || deploymentId === null) {
    throw new Error('Neon did not return a deployment ID; refusing to infer success from a possibly older active deployment.');
  }
  console.log(`Neon accepted Guardian API deployment #${deploymentId}.`);

  let functionInfo;
  let current;
  let matchingDeployment = false;
  const deadline = Date.now() + 180_000;
  while (Date.now() < deadline) {
    functionInfo = await neonRequest(base, values.NEON_API_KEY);
    const functionData = functionInfo.data ?? functionInfo.function ?? functionInfo;
    current = functionData.current_deployment;
    matchingDeployment = String(current?.id) === String(deploymentId);
    if (matchingDeployment && current?.status === 'completed') break;
    if (matchingDeployment && current?.status === 'failed') {
      throw new Error(`Neon reports deployment failed (deployment ${current.id ?? 'unknown'}).`);
    }
    await delay(5_000);
  }

  if (!matchingDeployment || current?.status !== 'completed') {
    throw new Error(`Requested Neon deployment did not reach completed status within 180 seconds (last status: ${current?.status ?? 'unknown'}).`);
  }
  const functionData = functionInfo.data ?? functionInfo.function ?? functionInfo;
  const invocationUrl = functionData.invocation_url;
  if (typeof invocationUrl !== 'string' || !invocationUrl.startsWith('https://')) {
    throw new Error('Neon reports a completed deployment but did not return an HTTPS invocation URL.');
  }
  if (values.GUARDIAN_LICENSE_API_BASE_URL !== invocationUrl.replace(/\/+$/, '')) {
    throw new Error('Android GUARDIAN_LICENSE_API_BASE_URL does not match the deployed Neon Function URL. Refusing to report a usable production API.');
  }

  const functionOrigin = invocationUrl.endsWith('/') ? invocationUrl : `${invocationUrl}/`;
  const readinessPaths = values.GUARDIAN_LICENSE_PUBLIC_KEY
    ? ['health', 'ready/updates', 'ready']
    : ['health', 'ready/updates'];
  if (values.GOOGLE_PLAY_PRODUCT_IDS) readinessPaths.push('ready/google-play-billing');
  for (const path of readinessPaths) {
    let verified = false;
    for (let attempt = 1; attempt <= 6; attempt += 1) {
      try {
        const response = await fetch(new URL(path, functionOrigin), {
          headers: { accept: 'application/json' },
          signal: AbortSignal.timeout(15_000)
        });
        if (response.ok) {
          if (path === 'health') {
            verified = true;
          } else {
            const payload = await response.json();
            verified = payload?.ok === true;
            if (verified && path === 'ready' && values.GUARDIAN_LICENSE_PUBLIC_KEY) {
              const proof = payload.signerProof;
              const lines = typeof proof?.payload === 'string' ? proof.payload.split('\n') : [];
              const issuedAt = Number(lines[1]?.startsWith('issuedAt=') ? lines[1].slice(9) : NaN);
              const nonce = lines[2]?.startsWith('nonce=') ? lines[2].slice(6) : '';
              const nowSeconds = Math.floor(Date.now() / 1000);
              const proofShapeValid = lines.length === 3 &&
                lines[0] === 'guardian-license-signer-proof-v1' &&
                Number.isSafeInteger(issuedAt) && issuedAt > 0 &&
                Math.abs(nowSeconds - issuedAt) <= 300 &&
                /^[A-Za-z0-9_-]{43}$/.test(nonce) &&
                typeof proof.signature === 'string';
              if (!proofShapeValid) {
                verified = false;
              } else {
                const verifierKey = createPublicKey({
                  key: Buffer.from(values.GUARDIAN_LICENSE_PUBLIC_KEY, 'base64'),
                  format: 'der',
                  type: 'spki'
                });
                verified = rsaVerify(
                  'RSA-SHA256',
                  Buffer.from(proof.payload, 'utf8'),
                  verifierKey,
                  Buffer.from(proof.signature, 'base64')
                );
              }
            }
          }
          if (verified) break;
        }
      } catch {
        // Allow bounded retries for route propagation and cold-start delays.
      }
      if (attempt < 6) await delay(5_000);
    }
    if (!verified) {
      throw new Error(`Neon deployment completed, but /${path} did not pass its live check. Production API remains unverified.`);
    }
  }

  console.log(values.GUARDIAN_LICENSE_PUBLIC_KEY
    ? 'Guardian License API deployment passed /health, /ready/updates and live RSA-SHA256 signer proof verification.'
    : 'Guardian API deployment passed /health and /ready/updates; live license signer proof was not checked because the public key is unavailable.');
  if (values.GOOGLE_PLAY_PRODUCT_IDS) console.log('Google Play Publisher API and RTDN configuration passed /ready/google-play-billing.');
  console.log(`Invocation URL: ${invocationUrl}`);
}

main().catch(error => {
  console.error(`Guardian Neon deployment stopped safely: ${error.message}`);
  process.exitCode = 1;
});
