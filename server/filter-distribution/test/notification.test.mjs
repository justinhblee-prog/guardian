import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { buildFilterNotification, sendFilterNotification, sendFilterNotificationViaApi, verifyFilterNotification } from '../scripts/send-filter-notification.mjs';
const baseEnv = {
  GUARDIAN_FILTER_SMTP_HOST:'smtp.example.test', GUARDIAN_FILTER_SMTP_PORT:'587',
  GUARDIAN_FILTER_SMTP_SECURE:'false', GUARDIAN_FILTER_SMTP_USER:'guardian@example.test',
  GUARDIAN_FILTER_SMTP_PASS:'test-secret', GUARDIAN_FILTER_SMTP_FROM:'Guardian <guardian@example.test>',
  GUARDIAN_FILTER_NOTIFY_EMAIL:'admin@example.test'
};
test('builds distinct success and failure messages with run evidence', () => {
  const ok=buildFilterNotification({status:'success',runUrl:'https://example.test/run/1',commit:'abc123',sourceCount:7});
  assert.match(ok.subject,/성공/); assert.match(ok.text,/대상 필터 수: 7/); assert.match(ok.text,/abc123/);
  assert.equal(ok.status, 'success');
  assert.equal(ok.runUrl, 'https://example.test/run/1');
  assert.equal(ok.commit, 'abc123');
  assert.equal(ok.sourceCount, 7);
  const fail=buildFilterNotification({status:'failure',details:'upstream HTTP 503'});
  assert.match(fail.subject,/실패/); assert.match(fail.text,/upstream HTTP 503/);
  assert.equal(fail.status, 'failure');
  assert.equal(fail.details, 'upstream HTTP 503');
});
test('reuses administrator SMTP variables and sends to administrator email', async () => {
  let options, message;
  const env={GUARDIAN_ADMIN_SMTP_HOST:baseEnv.GUARDIAN_FILTER_SMTP_HOST,GUARDIAN_ADMIN_SMTP_PORT:'587',GUARDIAN_ADMIN_SMTP_SECURE:'false',GUARDIAN_ADMIN_SMTP_USER:baseEnv.GUARDIAN_FILTER_SMTP_USER,GUARDIAN_ADMIN_SMTP_PASS:'test-secret',GUARDIAN_ADMIN_SMTP_FROM:baseEnv.GUARDIAN_FILTER_SMTP_FROM,GUARDIAN_ADMIN_EMAIL:'admin@example.test'};
  const result=await sendFilterNotification({env,payload:buildFilterNotification({status:'success'}),transporterFactory:o=>{options=o;return {sendMail:async m=>{message=m;return {accepted:['admin@example.test'],messageId:'test-id'};}};}});
  assert.equal(options.tls.minVersion,'TLSv1.2'); assert.equal(message.to,'admin@example.test'); assert.equal(result.attempts,1);
});
test('verifies SMTP credentials and recipient before any filter is published', async () => {
  let options, verified = 0, closed = 0;
  const result = await verifyFilterNotification({
    env: baseEnv,
    transporterFactory: value => {
      options = value;
      return {
        verify: async () => { verified += 1; return true; },
        close: () => { closed += 1; }
      };
    }
  });
  assert.equal(result.verified, true);
  assert.equal(verified, 1);
  assert.equal(closed, 1);
  assert.equal(options.host, baseEnv.GUARDIAN_FILTER_SMTP_HOST);
  assert.equal(options.auth.user, baseEnv.GUARDIAN_FILTER_SMTP_USER);
});
test('SMTP preflight rejects missing configuration before publishing', async () => {
  await assert.rejects(verifyFilterNotification({ env: {} }), /settings incomplete/);
});
test('retries transient SMTP failures three times', async () => {
  let attempts=0;
  await assert.rejects(sendFilterNotification({env:baseEnv,payload:buildFilterNotification({status:'failure'}),sleepImpl:async()=>{},transporterFactory:()=>({sendMail:async()=>{attempts++;throw new Error('SMTP outage');}})}),/failed after 3 attempts/);
  assert.equal(attempts,3);
});
test('rejects incomplete SMTP configuration', async () => {
  await assert.rejects(sendFilterNotification({env:{},payload:buildFilterNotification({status:'success'})}),/settings incomplete/);
});
test('retries when SMTP accepts no recipient instead of reporting delivery success', async () => {
  let attempts = 0;
  await assert.rejects(
    sendFilterNotification({
      env: baseEnv,
      payload: buildFilterNotification({ status: 'success' }),
      sleepImpl: async () => {},
      transporterFactory: () => ({
        sendMail: async () => { attempts += 1; return { accepted: [], messageId: 'rejected' }; }
      })
    }),
    /SMTP notification failed after 3 attempts/
  );
  assert.equal(attempts, 3);
});


test('daily publisher treats SMTP notification as best-effort and passes CLI defaults', async () => {
  const script = await readFile(new URL('../scripts/send-filter-notification.mjs', import.meta.url), 'utf8');
  const workflow = await readFile(new URL('../../../.github/workflows/guardian-daily-filter-publish.yml', import.meta.url), 'utf8');
  assert.match(script, /sendFilterNotificationViaApi\(\{ payload: \{ status: 'verify' \} \}\)/);
  assert.match(workflow, /- name: Verify Neon-backed filter notification channel before publishing\n        continue-on-error: true/);
  assert.match(workflow, /id-token: write/);
  assert.match(workflow, /success-remote/);
  assert.match(workflow, /failure-remote/);
  assert.match(workflow, /- name: Email filter update success through Neon\n        if: success\(\)\n        continue-on-error: true/);
  const failureDetailsLine = workflow.split('\n').find(line =>
    line.includes('GUARDIAN_FILTER_NOTIFICATION_DETAILS:') &&
    line.includes('steps.collect_third_party.outcome')
  );
  assert.ok(failureDetailsLine, 'failure notification details environment value must exist');
  assert.match(
    failureDetailsLine,
    /^\s+GUARDIAN_FILTER_NOTIFICATION_DETAILS: "\$\{\{.*\}\}"$/,
    'failure notification expression must be quoted as a YAML string to keep embedded colons parseable'
  );
});


test('remote notification requests a scoped GitHub OIDC token and calls Neon without SMTP secrets', async () => {
  const calls = [];
  const result = await sendFilterNotificationViaApi({
    env: {
      GUARDIAN_FILTER_NOTIFICATION_API_URL: 'https://guardian.example.test/v1/internal/filter-notification',
      ACTIONS_ID_TOKEN_REQUEST_URL: 'https://token.actions.githubusercontent.com/oidc',
      ACTIONS_ID_TOKEN_REQUEST_TOKEN: 'runtime-token'
    },
    payload: { status: 'verify' },
    fetchImpl: async (url, options) => {
      calls.push({ url: String(url), options });
      if (calls.length === 1) return new Response(JSON.stringify({ value: 'short-lived-oidc-token' }), { status: 200 });
      return new Response(JSON.stringify({ verified: true }), { status: 200 });
    }
  });
  assert.equal(result.verified, true);
  assert.match(calls[0].url, /audience=guardian-filter-publish/);
  assert.equal(calls[0].options.headers.authorization, 'Bearer runtime-token');
  assert.equal(calls[1].options.headers.authorization, 'Bearer short-lived-oidc-token');
  assert.equal(JSON.parse(calls[1].options.body).status, 'verify');
});

test('remote notification fails closed when OIDC runtime credentials are absent', async () => {
  await assert.rejects(sendFilterNotificationViaApi({ env: {}, payload: { status: 'verify' } }), /configuration is incomplete/);
});
