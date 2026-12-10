import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { buildFilterNotification, sendFilterNotification, verifyFilterNotification } from '../scripts/send-filter-notification.mjs';
const baseEnv = {
  GUARDIAN_FILTER_SMTP_HOST:'smtp.example.test', GUARDIAN_FILTER_SMTP_PORT:'587',
  GUARDIAN_FILTER_SMTP_SECURE:'false', GUARDIAN_FILTER_SMTP_USER:'guardian@example.test',
  GUARDIAN_FILTER_SMTP_PASS:'test-secret', GUARDIAN_FILTER_SMTP_FROM:'Guardian <guardian@example.test>',
  GUARDIAN_FILTER_NOTIFY_EMAIL:'admin@example.test'
};
test('builds distinct success and failure messages with run evidence', () => {
  const ok=buildFilterNotification({status:'success',runUrl:'https://example.test/run/1',commit:'abc123',sourceCount:7});
  assert.match(ok.subject,/성공/); assert.match(ok.text,/대상 필터 수: 7/); assert.match(ok.text,/abc123/);
  const fail=buildFilterNotification({status:'failure',details:'upstream HTTP 503'});
  assert.match(fail.subject,/실패/); assert.match(fail.text,/upstream HTTP 503/);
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
  assert.match(script, /verifyFilterNotification\(\{\}\)/);
  assert.match(workflow, /- name: Verify SMTP notification delivery before publishing\\n        continue-on-error: true/);
  assert.match(workflow, /- name: Email filter update success\\n        if: success\(\)\\n        continue-on-error: true/);
});
