import { readFile, stat } from 'node:fs/promises';
import { basename, resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const required = [
  'NEON_API_KEY',
  'NEON_PROJECT_ID',
  'NEON_BRANCH_ID',
  'GUARDIAN_ADMIN_SMTP_HOST',
  'GUARDIAN_ADMIN_SMTP_USER',
  'GUARDIAN_ADMIN_SMTP_PASS',
  'GUARDIAN_ADMIN_SMTP_FROM'
];

function requiredValue(name) {
  const value = process.env[name];
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(`Required deployment configuration is missing: ${name}.`);
  }
  return value.trim();
}

async function validateSecrets() {
  const missing = required.filter(name => typeof process.env[name] !== 'string' || !process.env[name].trim());
  if (missing.length) {
    throw new Error(`Required deployment configuration is missing: ${missing.join(', ')}.`);
  }
  const values = Object.fromEntries(required.map(name => [name, requiredValue(name)]));
  const gradlePath = new URL('../../../android/app/build.gradle.kts', import.meta.url);
  const gradleSource = await readFile(gradlePath, 'utf8');
  const apiUrlMatch = /val guardianLicenseApiBaseUrl\s*=\s*[\s\S]*?\.getOrElse\("([^"]+)"\)/.exec(gradleSource);
  values.GUARDIAN_LICENSE_API_BASE_URL = (process.env.GUARDIAN_LICENSE_API_BASE_URL || apiUrlMatch?.[1] || '').trim().replace(/\/+$/, '');
  if (!values.GUARDIAN_LICENSE_API_BASE_URL) {
    throw new Error('GUARDIAN_LICENSE_API_BASE_URL must be supplied for the production Neon Function.');
  }
  let apiUrl;
  try { apiUrl = new URL(values.GUARDIAN_LICENSE_API_BASE_URL); }
  catch { throw new Error('GUARDIAN_LICENSE_API_BASE_URL must be a valid HTTPS URL.'); }
  if (apiUrl.protocol !== 'https:' || apiUrl.username || apiUrl.password || apiUrl.search || apiUrl.hash) {
    throw new Error('GUARDIAN_LICENSE_API_BASE_URL must be an HTTPS URL without credentials, query or fragment.');
  }
  values.GUARDIAN_ADMIN_SMTP_PORT = (process.env.GUARDIAN_ADMIN_SMTP_PORT || '587').trim();
  values.GUARDIAN_ADMIN_SMTP_SECURE = (process.env.GUARDIAN_ADMIN_SMTP_SECURE || 'false').trim().toLowerCase();
  const smtpPort = Number(values.GUARDIAN_ADMIN_SMTP_PORT);
  if (!Number.isInteger(smtpPort) || smtpPort < 1 || smtpPort > 65535) {
    throw new Error('GUARDIAN_ADMIN_SMTP_PORT must be an integer from 1 to 65535.');
  }
  if (!['true', 'false'].includes(values.GUARDIAN_ADMIN_SMTP_SECURE)) {
    throw new Error('GUARDIAN_ADMIN_SMTP_SECURE must be true or false.');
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

  // Capture readiness before code-only deployment. The API environment field
  // is intentionally omitted below, so all existing secret values stay intact.
  const beforeInfo = await neonRequest(base, values.NEON_API_KEY);
  const beforeData = beforeInfo.data ?? beforeInfo.function ?? beforeInfo;
  const beforeUrl = beforeData.invocation_url;
  if (typeof beforeUrl !== 'string' || !beforeUrl.startsWith('https://')) {
    throw new Error('Cannot determine the active Neon Function URL before deployment.');
  }
  const beforeOrigin = beforeUrl.endsWith('/') ? beforeUrl : `${beforeUrl}/`;
  const beforeReady = await fetch(new URL('ready', beforeOrigin), {
    headers: { accept: 'application/json' },
    signal: AbortSignal.timeout(15_000)
  });
  const beforeReadyPayload = await beforeReady.json().catch(() => ({}));
  if (![200, 503].includes(beforeReady.status) ||
      (beforeReady.status === 200 && beforeReadyPayload?.ok !== true) ||
      (beforeReady.status === 503 && beforeReadyPayload?.ok !== false)) {
    throw new Error('Cannot establish the active Function readiness state; refusing a replacement deployment.');
  }
  const expectedReadyStatus = beforeReady.status;

  // Omit the environment field entirely. Neon then keeps the active Function's
  // complete existing secret set (DB, storage, admin, and license signing keys).

  const form = new FormData();
  form.append('zip', new Blob([zipBytes], { type: 'application/zip' }), basename(zipPath));
  form.append('runtime', 'nodejs24');
  // Neon merges the supplied environment map into the existing Function
  // secrets. Only the six SMTP settings are patched; DB, storage, signing,
  // admin and Neon Auth secrets remain untouched.
  const functionEnvironment = Object.fromEntries([
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ].map(name => [name, values[name]]));
  form.append('environment', JSON.stringify(functionEnvironment));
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
  const deployedEnvironment = new Set(current?.environment ?? []);
  const missingSmtp = [
    'GUARDIAN_ADMIN_SMTP_HOST',
    'GUARDIAN_ADMIN_SMTP_PORT',
    'GUARDIAN_ADMIN_SMTP_SECURE',
    'GUARDIAN_ADMIN_SMTP_USER',
    'GUARDIAN_ADMIN_SMTP_PASS',
    'GUARDIAN_ADMIN_SMTP_FROM'
  ].filter(name => !deployedEnvironment.has(name));
  if (missingSmtp.length) {
    throw new Error(`Neon deployment completed without required SMTP environment keys: ${missingSmtp.join(', ')}.`);
  }
  const invocationUrl = functionData.invocation_url;
  if (typeof invocationUrl !== 'string' || !invocationUrl.startsWith('https://')) {
    throw new Error('Neon reports a completed deployment but did not return an HTTPS invocation URL.');
  }
  if (values.GUARDIAN_LICENSE_API_BASE_URL && values.GUARDIAN_LICENSE_API_BASE_URL !== invocationUrl.replace(/\/+$/, '')) {
    throw new Error('Android GUARDIAN_LICENSE_API_BASE_URL does not match the deployed Neon Function URL. Refusing to report a usable production API.');
  }

  const functionOrigin = invocationUrl.endsWith('/') ? invocationUrl : `${invocationUrl}/`;
  async function verifyEndpoint(path, expectedStatus, predicate = () => true, headers = {}) {
    let verified = false;
    for (let attempt = 1; attempt <= 6; attempt += 1) {
      try {
        const response = await fetch(new URL(path, functionOrigin), {
          headers: { accept: 'application/json', ...headers },
          signal: AbortSignal.timeout(15_000)
        });
        const payload = await response.json().catch(() => ({}));
        if (response.status === expectedStatus && predicate(payload)) {
          verified = true;
          break;
        }
      } catch {
        // Allow bounded retries for route propagation and cold-start delays.
      }
      if (attempt < 6) await delay(5_000);
    }
    if (!verified) throw new Error(`Neon deployment completed, but /${path} did not pass its expected live check (HTTP ${expectedStatus}).`);
  }
  await verifyEndpoint('health', 200, payload => payload?.ok === true);
  // The private version-list and selected-manifest routes must exist after deployment and reject unauthenticated callers.
  await verifyEndpoint('v1/admin/updates?channel=dev', 401);
  await verifyEndpoint('v1/updates/dev?versionCode=3985', 401);
  if (expectedReadyStatus === 200) {
    await verifyEndpoint('ready', 200, payload => payload?.ok === true);
    console.log('Guardian API code deployment completed; database and license readiness were preserved.');
  } else {
    await verifyEndpoint('ready', 503, payload => payload?.ok === false);
    console.log('Guardian API code deployment completed; pre-existing non-ready license state was preserved.');
  }
  console.log(`Invocation URL: ${invocationUrl}`);
}

main().catch(error => {
  console.error(`Guardian Neon deployment stopped safely: ${error.message}`);
  process.exitCode = 1;
});
