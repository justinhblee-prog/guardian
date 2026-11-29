import { createPrivateKey, createPublicKey } from 'node:crypto';
import { readFile, stat } from 'node:fs/promises';
import { basename, resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const required = [
  'NEON_API_KEY',
  'NEON_PROJECT_ID',
  'NEON_BRANCH_ID',
  'GUARDIAN_ADMIN_TOKEN',
  'AWS_ACCESS_KEY_ID',
  'AWS_SECRET_ACCESS_KEY',
  'AWS_ENDPOINT_URL_S3',
  'AWS_REGION'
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
  if (values.GUARDIAN_ADMIN_TOKEN.length < 32) {
    throw new Error('GUARDIAN_ADMIN_TOKEN must contain at least 32 characters.');
  }

  // APK update publication only needs the admin token, Postgres and Neon
  // Object Storage. License issuance is enabled only when both license
  // secrets are provisioned together and the private key matches Android.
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

  const rawFilterPrivateKey = process.env.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY?.trim() || '';
  const rawManifestPublicKey = process.env.GUARDIAN_MANIFEST_PUBLIC_KEY?.trim() || '';
  if (Boolean(rawFilterPrivateKey) !== Boolean(rawManifestPublicKey)) {
    throw new Error('GUARDIAN_FILTER_SIGNING_PRIVATE_KEY and GUARDIAN_MANIFEST_PUBLIC_KEY must be configured together.');
  }
  if (rawFilterPrivateKey && rawManifestPublicKey) {
    const pem = rawFilterPrivateKey.replace(/\\n/g, '\n');
    const key = createPrivateKey(pem);
    const bits = key.asymmetricKeyDetails?.modulusLength ?? 0;
    if (key.asymmetricKeyType !== 'rsa' || bits < 2048 || bits > 4096) {
      throw new Error('GUARDIAN_FILTER_SIGNING_PRIVATE_KEY must be an RSA key between 2048 and 4096 bits.');
    }
    let expectedKey;
    try {
      expectedKey = createPublicKey({
        key: Buffer.from(rawManifestPublicKey, 'base64'),
        format: 'der',
        type: 'spki'
      });
    } catch {
      throw new Error('GUARDIAN_MANIFEST_PUBLIC_KEY must be a valid Base64 X.509 RSA public key.');
    }
    const expectedBits = expectedKey.asymmetricKeyDetails?.modulusLength ?? 0;
    if (expectedKey.asymmetricKeyType !== 'rsa' || expectedBits < 2048 || expectedBits > 4096) {
      throw new Error('GUARDIAN_MANIFEST_PUBLIC_KEY must be an RSA key between 2048 and 4096 bits.');
    }
    const derived = createPublicKey(key).export({ type: 'spki', format: 'der' }).toString('base64');
    if (derived !== rawManifestPublicKey) {
      throw new Error('Filter manifest private key does not match GUARDIAN_MANIFEST_PUBLIC_KEY. Refusing deployment.');
    }
    values.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY = pem;
    values.GUARDIAN_MANIFEST_PUBLIC_KEY = rawManifestPublicKey;
    values.GUARDIAN_FILTER_API_BASE_URL = (
      process.env.GUARDIAN_FILTER_API_BASE_URL || values.GUARDIAN_LICENSE_API_BASE_URL
    ).trim().replace(/\\/+$/, '');
    const sourcesJson = process.env.GUARDIAN_FILTER_SOURCES_JSON?.trim() || '';
    if (sourcesJson) {
      let parsed;
      try { parsed = JSON.parse(sourcesJson); } catch {
        throw new Error('GUARDIAN_FILTER_SOURCES_JSON must be valid JSON.');
      }
      if (!parsed || !Array.isArray(parsed.sources)) {
        throw new Error('GUARDIAN_FILTER_SOURCES_JSON must contain a sources array.');
      }
      values.GUARDIAN_FILTER_SOURCES_JSON = JSON.stringify(parsed);
    }
    const cacheMs = process.env.GUARDIAN_FILTER_MANIFEST_CACHE_MS?.trim() || '';
    if (cacheMs) values.GUARDIAN_FILTER_MANIFEST_CACHE_MS = cacheMs;
  }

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
  const pinnedMatch = /val guardianLicensePublicKey\s*=\s*[\s\S]*?\.getOrElse\("([A-Za-z0-9+/=]+)"\)/.exec(gradleSource);
    if (!pinnedMatch) throw new Error('Could not read the default license public key pinned in Android build configuration.');
    const defaultPinnedPublicKey = pinnedMatch[1];
    const expectedPublicKey = (process.env.GUARDIAN_LICENSE_PUBLIC_KEY || defaultPinnedPublicKey).trim();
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
      throw new Error('License private key does not match GUARDIAN_LICENSE_PUBLIC_KEY (or the Android default when no override is configured). Refusing deployment.');
    }
    values.GUARDIAN_LICENSE_LOOKUP_SECRET = lookupSecret;
    values.GUARDIAN_LICENSE_PRIVATE_KEY = pem;
    values.GUARDIAN_LICENSE_PUBLIC_KEY = expectedPublicKey;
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

async function main() {
  const values = await validateSecrets();
  const zipPath = resolve(process.argv[2] || '');
  if (!process.argv[2]) throw new Error('Usage: node scripts/deploy-neon-function.mjs <function-bundle.zip>');
  const zipInfo = await stat(zipPath);
  if (!zipInfo.isFile() || zipInfo.size < 100) throw new Error('Function bundle ZIP is missing or unexpectedly small.');
  const zipBytes = await readFile(zipPath);

  const base = `https://console.neon.tech/api/v2/projects/${encodeURIComponent(values.NEON_PROJECT_ID)}/branches/${encodeURIComponent(values.NEON_BRANCH_ID)}/functions/guardianapi`;
  const environment = {
    GUARDIAN_ADMIN_TOKEN: values.GUARDIAN_ADMIN_TOKEN,
    PG_POOL_MAX: '5',
    GUARDIAN_RATE_LIMIT_WINDOW_MS: '60000',
    GUARDIAN_RATE_LIMIT_MAX: '30',
    AWS_ACCESS_KEY_ID: values.AWS_ACCESS_KEY_ID,
    AWS_SECRET_ACCESS_KEY: values.AWS_SECRET_ACCESS_KEY,
    AWS_ENDPOINT_URL_S3: values.AWS_ENDPOINT_URL_S3,
    AWS_REGION: values.AWS_REGION
  };
  if (values.GUARDIAN_LICENSE_LOOKUP_SECRET && values.GUARDIAN_LICENSE_PRIVATE_KEY) {
    environment.GUARDIAN_LICENSE_LOOKUP_SECRET = values.GUARDIAN_LICENSE_LOOKUP_SECRET;
    environment.GUARDIAN_LICENSE_PRIVATE_KEY = values.GUARDIAN_LICENSE_PRIVATE_KEY;
  }
  if (values.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY && values.GUARDIAN_MANIFEST_PUBLIC_KEY) {
    environment.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY = values.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY;
    environment.GUARDIAN_MANIFEST_PUBLIC_KEY = values.GUARDIAN_MANIFEST_PUBLIC_KEY;
    environment.GUARDIAN_FILTER_API_BASE_URL = values.GUARDIAN_FILTER_API_BASE_URL;
    if (values.GUARDIAN_FILTER_SOURCES_JSON) {
      environment.GUARDIAN_FILTER_SOURCES_JSON = values.GUARDIAN_FILTER_SOURCES_JSON;
    }
    if (values.GUARDIAN_FILTER_MANIFEST_CACHE_MS) {
      environment.GUARDIAN_FILTER_MANIFEST_CACHE_MS = values.GUARDIAN_FILTER_MANIFEST_CACHE_MS;
    }
  }

  const form = new FormData();
  form.append('zip', new Blob([zipBytes], { type: 'application/zip' }), basename(zipPath));
  form.append('runtime', 'nodejs24');
  form.append('environment', JSON.stringify(environment));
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
  const readinessPaths = values.GUARDIAN_LICENSE_PRIVATE_KEY
    ? ['health', 'ready/updates', 'ready']
    : ['health', 'ready/updates'];
  if (values.GUARDIAN_FILTER_SIGNING_PRIVATE_KEY && values.GUARDIAN_FILTER_SOURCES_JSON) {
    const configuredSources = JSON.parse(values.GUARDIAN_FILTER_SOURCES_JSON).sources;
    if (configuredSources.some(source =>
      source.redistributionApproved === true && source.thirdPartyProvenanceReviewed === true
    )) readinessPaths.push('ready/filters');
  }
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

  console.log(values.GUARDIAN_LICENSE_PRIVATE_KEY
    ? 'Guardian License API and private updater deployment passed /health, /ready/updates and /ready.'
    : 'Guardian private updater deployment passed /health and /ready/updates. License issuance remains disabled until signer secrets are provisioned.');
  console.log(`Invocation URL: ${invocationUrl}`);
}

main().catch(error => {
  console.error(`Guardian Neon deployment stopped safely: ${error.message}`);
  process.exitCode = 1;
});
