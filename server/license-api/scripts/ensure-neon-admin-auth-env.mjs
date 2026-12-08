import { randomBytes } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { resolveAdminEmail } from './smtp-sender.mjs';

const must = name => {
  const value = process.env[name];
  if (!value?.trim()) throw new Error(`Missing required setting: ${name}`);
  return value.trim();
};

async function api(url, key, init = {}) {
  const response = await fetch(url, {
    ...init,
    headers: { authorization: `Bearer ${key}`, accept: 'application/json', ...init.headers },
    signal: AbortSignal.timeout(30000)
  });
  if (!response.ok) throw new Error(`Neon API returned HTTP ${response.status}`);
  return response.json();
}

function unwrapFunction(payload) {
  const candidates = [payload?.data?.function, payload?.function, payload?.data, payload];
  return candidates.find(value => value && typeof value === 'object' &&
    (value.current_deployment || value.active_deployment || value.invocation_url)) ?? {};
}

function deploymentCandidates(details) {
  return [details.current_deployment, details.active_deployment].filter(Boolean);
}

async function main() {
  const key = must('NEON_API_KEY');
  const project = must('NEON_PROJECT_ID');
  const branch = must('NEON_BRANCH_ID');
  const sender = process.env.GUARDIAN_ADMIN_SMTP_FROM?.trim() || must('GUARDIAN_ADMIN_SMTP_USER');
  const email = sender.toLowerCase();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) throw new Error('Configured SMTP sender is not a valid admin email');
  const endpoint = `https://console.neon.tech/api/v2/projects/${encodeURIComponent(project)}/branches/${encodeURIComponent(branch)}/functions/guardianapi`;
  const current = await api(endpoint, key);
  const info = unwrapFunction(current);
  const previousDeploymentId = info.current_deployment?.id ?? info.active_deployment?.id;
  const origin = process.env.GUARDIAN_LICENSE_API_BASE_URL;
  if (!origin?.startsWith('https://')) throw new Error('Production function URL is unavailable');
  const baseUrl = origin.endsWith('/') ? origin : origin + '/';
  const health = await fetch(new URL('ready', baseUrl), { signal: AbortSignal.timeout(15000) });
  const ready = await health.json().catch(() => ({}));
  if (health.status !== 200 || ready.ok !== true) throw new Error('Production API is not ready; refusing admin auth update');
  const initialDeployments = deploymentCandidates(info);
  const environmentMetadata = initialDeployments
    .filter(deployment => Array.isArray(deployment.environment))
    .flatMap(deployment => deployment.environment);
  if (initialDeployments.length === 0 || !initialDeployments.some(deployment => Array.isArray(deployment.environment))) {
    throw new Error('Neon did not expose existing environment names; refusing to generate or rotate the admin auth secret');
  }
  const existing = new Set(environmentMetadata);
  const requiredNames = ['GUARDIAN_ADMIN_EMAIL', 'GUARDIAN_ADMIN_AUTH_SECRET'];
  if (requiredNames.every(name => existing.has(name))) {
    console.log('Production admin email OTP settings are already present; no secret rotation was performed.');
    return;
  }

  // Keep a stable, server-only OTP HMAC key after the first bootstrap.
  // It is generated only when the required settings are absent and is never logged.
  const settings = {};
  if (!existing.has('GUARDIAN_ADMIN_EMAIL')) {
    settings.GUARDIAN_ADMIN_EMAIL = email;
  }
  if (!existing.has('GUARDIAN_ADMIN_AUTH_SECRET')) {
    settings.GUARDIAN_ADMIN_AUTH_SECRET = randomBytes(32).toString('hex');
  }
  const form = new FormData();
  form.append('environment', JSON.stringify(settings));
  const accepted = await api(endpoint + '/deployments', key, { method: 'POST', body: form });
  const acceptedId = accepted.id ?? accepted.deployment_id ?? accepted.data?.id ??
    accepted.deployment?.id ?? accepted.data?.deployment?.id ?? accepted.data?.function?.deployment?.id;

  let deployment;
  let deploymentId;
  let loggedMetadataShape = false;
  const deadline = Date.now() + 180000;
  while (Date.now() < deadline) {
    const result = await api(endpoint, key);
    const details = unwrapFunction(result);
    const candidates = deploymentCandidates(details);
    if (!loggedMetadataShape) {
      const root = result?.data ?? result;
      console.log(`Neon admin-auth metadata shape: rootKeys=${Object.keys(root ?? {}).join(',')}; functionKeys=${Object.keys(details).join(',')}; currentDeploymentId=${details.current_deployment?.id ?? 'unavailable'}; activeDeploymentId=${details.active_deployment?.id ?? 'unavailable'}`);
      loggedMetadataShape = true;
    }
    deployment = candidates.find(candidate => {
      const candidateId = candidate.id;
      const isNewDeployment = candidateId != null &&
        (previousDeploymentId == null || String(candidateId) !== String(previousDeploymentId));
      const matchesAcceptedId = acceptedId != null && String(candidateId) === String(acceptedId);
      return isNewDeployment || matchesAcceptedId;
    });
    const currentId = deployment?.id;
    const isNewDeployment = currentId != null &&
      (previousDeploymentId == null || String(currentId) !== String(previousDeploymentId));
    const matchesAcceptedId = acceptedId != null && String(currentId) === String(acceptedId);
    if (isNewDeployment || matchesAcceptedId) {
      deploymentId = currentId;
      if (deployment?.status === 'completed') break;
      if (deployment?.status === 'failed') throw new Error('Neon admin auth settings deployment failed');
    }
    await delay(5000);
  }
  if (deploymentId == null) throw new Error('Neon accepted admin auth settings but no new deployment was observed');
  if (String(deployment?.id) !== String(deploymentId) || deployment.status !== 'completed') {
    throw new Error('Neon admin auth settings deployment timed out');
  }

  const verified = await api(endpoint, key);
  const verifiedInfo = unwrapFunction(verified);
  const verifiedDeployment = deploymentCandidates(verifiedInfo)
    .find(candidate => String(candidate.id) === String(deploymentId));
  if (!verifiedDeployment) throw new Error('Neon did not expose the completed admin auth deployment in function metadata');
  if (Array.isArray(verifiedDeployment.environment)) {
    const names = new Set(verifiedDeployment.environment);
    for (const name of requiredNames) {
      if (!names.has(name)) throw new Error(`Missing deployed admin auth setting: ${name}`);
    }
  } else {
    console.log('Neon admin-auth deployment metadata omits environment names; OTP runtime verification remains authoritative.');
  }
  const after = await fetch(new URL('ready', baseUrl), { signal: AbortSignal.timeout(15000) });
  const afterBody = await after.json().catch(() => ({}));
  if (after.status !== 200 || afterBody.ok !== true) throw new Error('Post-deploy readiness check failed');
  console.log(`Production admin email OTP settings deployed and verified in Neon deployment #${deploymentId}; secret value was not logged.`);
}

main().catch(error => {
  console.error(`Production admin auth bootstrap failed: ${error.message}`);
  process.exitCode = 1;
});
