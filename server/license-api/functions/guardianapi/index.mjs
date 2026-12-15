import { attachDatabasePool } from '@neon/functions';
import { createLicenseApiRuntime } from '../../src/license-api-runtime.mjs';
import { handleFetchRequest } from '../../src/fetch-adapter.mjs';
import { createGitHubActionsOidcVerifier } from '../../src/github-actions-oidc.mjs';
import { adminAssets } from '../../src/admin-assets.mjs';

export function createNeonLicenseHandler(environment = process.env, options = {}) {
  const databaseUrl = environment.DATABASE_URL_UNPOOLED || environment.DATABASE_URL;
  const runtime = createLicenseApiRuntime({ ...environment, DATABASE_URL: databaseUrl }, { ...options, adminAssets: options.adminAssets || adminAssets });
  const oidcFetch = options.fetch || globalThis.fetch;
  const verifyUpdatePublisher = options.verifyUpdatePublisher || createGitHubActionsOidcVerifier({ fetchImpl: oidcFetch });
  const verifyFilterPublisher = options.verifyFilterPublisher || createGitHubActionsOidcVerifier({
    fetchImpl: oidcFetch,
    expected: {
      audience: 'guardian-filter-publish',
      repository: 'justinhblee-prog/guardian',
      repositoryId: '1456390200',
      ref: 'refs/heads/main',
      workflowRef: 'justinhblee-prog/guardian/.github/workflows/guardian-daily-filter-publish-v2.yml@refs/heads/main',
      eventNames: ['push', 'schedule', 'workflow_dispatch']
    }
  });
  if (runtime.pool && environment.NEON_BRANCH) attachDatabasePool(runtime.pool);

  return {
    async fetch(request) {
      // Neon Functions runs behind a managed proxy. Use the final proxy-appended
      // address in X-Forwarded-For, never the caller-controlled first entry.
      const forwarded = request.headers.get('x-forwarded-for') || '';
      const addresses = forwarded.split(',').map(value => value.trim()).filter(Boolean);
      const remoteAddress = addresses.at(-1) || 'unknown';
      return handleFetchRequest(request, runtime, remoteAddress, { verifyUpdatePublisher, verifyFilterPublisher });
    }
  };
}

const handler = createNeonLicenseHandler();
export default handler;
