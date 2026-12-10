import test from 'node:test';
import assert from 'node:assert/strict';
import { handleFetchRequest } from '../src/fetch-adapter.mjs';

async function request(path, token = 'verified-publisher-token') {
  let captured;
  const runtime = {
    async handleNodeRequest(req, res) {
      captured = req;
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end('{}');
    }
  };
  const response = await handleFetchRequest(
    new Request('https://guardian.example' + path, {
      method: 'GET',
      headers: { authorization: 'Bearer ' + token }
    }),
    runtime,
    '127.0.0.1',
    { verifyUpdatePublisher: async value => value === 'verified-publisher-token' }
  );
  assert.equal(response.status, 200);
  return captured;
}

test('verified GitHub publisher may read back BETA and STABLE manifests for round-trip verification', async () => {
  for (const channel of ['beta', 'stable']) {
    const req = await request('/v1/updates/' + channel + '?track=PAID');
    assert.equal(req.guardianUpdatePublisherAuthenticated, true);
  }
  const adminList = await request('/v1/admin/updates');
  assert.equal(adminList.guardianUpdatePublisherAuthenticated, true);
});

test('unverified callers do not receive publisher privileges on customer update routes', async () => {
  const req = await request('/v1/updates/stable?track=PAID', 'not-a-publisher-token');
  assert.equal(req.guardianUpdatePublisherAuthenticated, undefined);
  const adminList = await request('/v1/admin/updates', 'not-a-publisher-token');
  assert.equal(adminList.guardianUpdatePublisherAuthenticated, undefined);
});

test('publisher privileges remain limited to the explicitly verified update routes', async () => {
  const req = await request('/v1/licenses/status');
  assert.equal(req.guardianUpdatePublisherAuthenticated, undefined);
});


