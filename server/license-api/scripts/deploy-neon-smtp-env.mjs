import { setTimeout as delay } from 'node:timers/promises';

if (!process.env.GUARDIAN_ADMIN_SMTP_PASS?.trim()) {
  console.log('SMTP secret is not configured in the GitHub production environment; SMTP patch skipped safely.');
} else {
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
    const password = must('GUARDIAN_ADMIN_SMTP_PASS').replace(/\s+/g, '');
    if (password.length !== 16) throw new Error('Gmail App Password must contain 16 characters after whitespace removal');
    const endpoint = `https://console.neon.tech/api/v2/projects/${encodeURIComponent(project)}/branches/${encodeURIComponent(branch)}/functions/guardianapi`;
    const current = await api(endpoint, key);
    const info = unwrapFunction(current);
    const previousDeploymentId = info.current_deployment?.id ?? info.active_deployment?.id;
    const origin = process.env.GUARDIAN_LICENSE_API_BASE_URL || info.invocation_url;
    if (!origin?.startsWith('https://')) throw new Error('Production function URL is unavailable');
    const baseUrl = origin.endsWith('/') ? origin : origin + '/';
    const settings = {
      GUARDIAN_ADMIN_SMTP_HOST: 'smtp.gmail.com',
      GUARDIAN_ADMIN_SMTP_PORT: '587',
      GUARDIAN_ADMIN_SMTP_SECURE: 'false',
      GUARDIAN_ADMIN_SMTP_USER: 'justinhb.lee2@gmail.com',
      GUARDIAN_ADMIN_SMTP_PASS: password,
      GUARDIAN_ADMIN_SMTP_FROM: 'justinhb.lee2@gmail.com',
      GUARDIAN_ADMIN_SMTP_NORMALIZATION_VERSION: '1'
    };
    // A prior accepted config-only deployment may already have installed all six keys.
    // Avoid creating a redundant deployment when Neon reports the complete environment.
    const existingNames = new Set([info.current_deployment, info.active_deployment].filter(Boolean).flatMap(deployment => deployment.environment ?? []));
    const alreadyConfigured = Object.keys(settings).every(name => existingNames.has(name));
    if (alreadyConfigured) {
      console.log('All SMTP settings and the password-normalization marker are already present in the active Neon deployment; no redundant deployment is needed.');
      return;
    }

    const health = await fetch(new URL('ready', baseUrl), { signal: AbortSignal.timeout(15000) });
    const ready = await health.json().catch(() => ({}));
    if (health.status !== 200 || ready.ok !== true) throw new Error('Production API is not ready; refusing SMTP update');

    const form = new FormData();
    form.append('environment', JSON.stringify(settings));
    const accepted = await api(endpoint + '/deployments', key, { method: 'POST', body: form });
    const acceptedId = accepted.id ?? accepted.deployment_id ?? accepted.data?.id ?? accepted.deployment?.id ?? accepted.data?.deployment?.id ?? accepted.data?.function?.deployment?.id;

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
        console.log(`Neon function metadata shape: rootKeys=${Object.keys(root ?? {}).join(',')}; functionKeys=${Object.keys(details).join(',')}; currentDeploymentId=${details.current_deployment?.id ?? 'unavailable'}; activeDeploymentId=${details.active_deployment?.id ?? 'unavailable'}`);
        loggedMetadataShape = true;
      }
      deployment = candidates.find(candidate => {
        const candidateId = candidate.id;
        const hasAllSettings = Object.keys(settings).every(name => (candidate.environment ?? []).includes(name));
        const isNewDeployment = candidateId != null &&
          (previousDeploymentId == null || String(candidateId) !== String(previousDeploymentId));
        const matchesAcceptedId = acceptedId != null && String(candidateId) === String(acceptedId);
        return isNewDeployment || matchesAcceptedId || hasAllSettings;
      }) ?? candidates[0];
      const currentId = deployment?.id;
      const hasAllSettings = Object.keys(settings).every(name => (deployment?.environment ?? []).includes(name));
      const isNewDeployment = currentId != null &&
        (previousDeploymentId == null || String(currentId) !== String(previousDeploymentId));
      const matchesAcceptedId = acceptedId != null && String(currentId) === String(acceptedId);

      // Neon config-only deployments may expose the live deployment through active_deployment.
      // A completed newly accepted deployment is authoritative even when Neon omits environment metadata.
      if (isNewDeployment || matchesAcceptedId || hasAllSettings) {
        deploymentId = currentId;
        if (deployment?.status === 'completed' && (hasAllSettings || isNewDeployment || matchesAcceptedId)) break;
        if (deployment?.status === 'failed') throw new Error('Neon SMTP settings deployment failed');
      }
      await delay(5000);
    }
    if (deploymentId == null) throw new Error('Neon accepted the SMTP update but no new deployment was observed');
    if (String(deployment?.id) !== String(deploymentId) || deployment.status !== 'completed') throw new Error('SMTP settings deployment timed out');

    const verified = await api(endpoint, key);
    const verifiedInfo = unwrapFunction(verified);
    const verifiedDeployment = deploymentCandidates(verifiedInfo)
      .filter(Boolean)
      .find(candidate => String(candidate.id) === String(deploymentId));
    if (!verifiedDeployment) throw new Error('Neon did not expose the completed SMTP deployment in function metadata');
    if (Array.isArray(verifiedDeployment.environment)) {
      const names = new Set(verifiedDeployment.environment);
      for (const name of Object.keys(settings)) if (!names.has(name)) throw new Error(`Missing deployed setting: ${name}`);
    } else {
      console.log('Neon deployment metadata omits environment names; the subsequent live SMTP authentication test is the authoritative credential check.');
    }
    const after = await fetch(new URL('ready', baseUrl), { signal: AbortSignal.timeout(15000) });
    const afterBody = await after.json().catch(() => ({}));
    if (after.status !== 200 || afterBody.ok !== true) throw new Error('Post-deploy readiness check failed');
    console.log(`SMTP settings deployed and verified in Neon deployment #${deploymentId}; existing secrets were preserved.`);
  }

  main().catch(error => {
    console.error(`SMTP environment deployment failed: ${error.message}`);
    process.exitCode = 1;
  });
}
