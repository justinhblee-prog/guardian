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

  async function main() {
    const key = must('NEON_API_KEY');
    const project = must('NEON_PROJECT_ID');
    const branch = must('NEON_BRANCH_ID');
    const password = must('GUARDIAN_ADMIN_SMTP_PASS');
    const endpoint = `https://console.neon.tech/api/v2/projects/${encodeURIComponent(project)}/branches/${encodeURIComponent(branch)}/functions/guardianapi`;
    const current = await api(endpoint, key);
    const info = current.data ?? current;
    const previousDeploymentId = info.current_deployment?.id;
    const origin = process.env.GUARDIAN_LICENSE_API_BASE_URL || info.invocation_url;
    if (!origin?.startsWith('https://')) throw new Error('Production function URL is unavailable');
    const baseUrl = origin.endsWith('/') ? origin : origin + '/';
    const settings = {
      GUARDIAN_ADMIN_SMTP_HOST: 'smtp.gmail.com',
      GUARDIAN_ADMIN_SMTP_PORT: '587',
      GUARDIAN_ADMIN_SMTP_SECURE: 'false',
      GUARDIAN_ADMIN_SMTP_USER: 'justinhb.lee2@gmail.com',
      GUARDIAN_ADMIN_SMTP_PASS: password,
      GUARDIAN_ADMIN_SMTP_FROM: 'justinhb.lee2@gmail.com'
    };
    // A prior accepted config-only deployment may already have installed all six keys.
    // Avoid creating a redundant deployment when Neon reports the complete environment.
    const existingNames = new Set(info.current_deployment?.environment ?? []);
    const alreadyConfigured = Object.keys(settings).every(name => existingNames.has(name));
    if (alreadyConfigured) {
      console.log('All six SMTP settings are already present in the active Neon deployment; no redundant deployment is needed.');
      return;
    }

    const health = await fetch(new URL('ready', baseUrl), { signal: AbortSignal.timeout(15000) });
    const ready = await health.json().catch(() => ({}));
    if (health.status !== 200 || ready.ok !== true) throw new Error('Production API is not ready; refusing SMTP update');

    const form = new FormData();
    form.append('environment', JSON.stringify(settings));
    const accepted = await api(endpoint + '/deployments', key, { method: 'POST', body: form });
    const acceptedId = accepted.id ?? accepted.deployment_id ?? accepted.data?.id ?? accepted.deployment?.id ?? accepted.data?.deployment?.id;

    let deployment;
    let deploymentId;
    const deadline = Date.now() + 180000;
    while (Date.now() < deadline) {
      const result = await api(endpoint, key);
      deployment = (result.data ?? result).current_deployment;
      const currentId = deployment?.id;
      const isNewDeployment = currentId != null &&
        (previousDeploymentId == null || String(currentId) !== String(previousDeploymentId));
      const matchesAcceptedId = acceptedId != null && String(currentId) === String(acceptedId);

      // Neon may return an acceptance/request ID that differs from the actual deployment ID.
      // Trust the current deployment metadata when it changes from the pre-request snapshot.
      if (isNewDeployment || matchesAcceptedId) {
        deploymentId = currentId;
        if (deployment.status === 'completed') break;
        if (deployment.status === 'failed') throw new Error('Neon SMTP settings deployment failed');
      }
      await delay(5000);
    }
    if (deploymentId == null) throw new Error('Neon accepted the SMTP update but no new deployment was observed');
    if (String(deployment?.id) !== String(deploymentId) || deployment.status !== 'completed') throw new Error('SMTP settings deployment timed out');

    const verified = await api(endpoint, key);
    const names = new Set((verified.data ?? verified).current_deployment?.environment ?? []);
    for (const name of Object.keys(settings)) if (!names.has(name)) throw new Error(`Missing deployed setting: ${name}`);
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
