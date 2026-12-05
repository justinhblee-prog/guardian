import test from 'node:test';
import assert from 'node:assert/strict';
import { buildFilterNotification, sendFilterNotification } from '../scripts/send-filter-notification.mjs';

const env = {
  GUARDIAN_FILTER_SMTP_HOST: 'smtp.example.test',
  GUARDIAN_FILTER_SMTP_PORT: '587',
  GUARDIAN_FILTER_SMTP_SECURE: 'false',
  GUARDIAN_FILTER_SMTP_USER: 'guardian@example.test',
  GUARDIAN_FILTER_SMTP_PASS: 'test-secret',
  GUARDIAN_FILTER_SMTP_FROM: 'Guardian <guardian@example.test>',
  GUARDIAN_FILTER_NOTIFY_EMAIL: 'admin@example.test'
};

test('builds distinct Korean success and failure messages with run evidence', () => {
  const success = buildFilterNotification({ status: 'success', runUrl: 'https://example.test/run/1', commit: 'abc123', sourceCount: 7, timestamp: '2026-12-05T00:00:00Z' });
  assert.match(success.subject, /성공/);
  assert.match(success.text, /대상 필터 수: 7/);
  assert.match(success.text, /https:\/\/example.test\/run\/1/);
  const failure = buildFilterNotification({ status: 'failure', details: 'upstream HTTP 503' });
  assert.match(failure.subject, /실패/);
  assert.match(failure.text, /upstream HTTP 503/);
});

test('sends notification and accepts existing administrator SMTP variable names', async () => {
  let options;
  let message;
  const result = await sendFilterNotification({
    env: {
      GUARDIAN_ADMIN_SMTP_HOST: env.GUARDIAN_FILTER_SMTP_HOST,
      GUARDIAN_ADMIN_SMTP_PORT: env.GUARDIAN_FILTER_SMTP_PORT,
      GUARDIAN_ADMIN_SMTP_SECURE: env.GUARDIAN_FILTER_SMTP_SECURE,
      GUARDIAN_ADMIN_SMTP_USER: env.GUARDIAN_FILTER_SMTP_USER,
      GUARDIAN_ADMIN_SMTP_PASS: env.GUARDIAN_FILTER_SMTP_PASS,
      GUARDIAN_ADMIN_SMTP_FROM: env.GUARDIAN_FILTER_SMTP_FROM,
      GUARDIAN_ADMIN_EMAIL: 'admin@example.test'
    },
    payload: buildFilterNotification({ status: 'success' }),
    transporterFactory: value => {
      options = value;
      return { sendMail: async value => { message = value; return { accepted: ['admin@example.test'], messageId: 'test-message' }; } };
    }
  });
  assert.equal(options.host, 'smtp.example.test');
  assert.equal(options.tls.minVersion, 'TLSv1.2');
  assert.equal(message.to, 'admin@example.test');
  assert.equal(result.attempts, 1);
});

test('retries transient SMTP errors three times and reports failure', async () => {
  let attempts = 0;
  await assert.rejects(sendFilterNotification({
    env,
    payload: buildFilterNotification({ status: 'failure' }),
    sleepImpl: async () => {},
    transporterFactory: () => ({ sendMail: async () => { attempts += 1; throw new Error('temporary SMTP outage'); } })
  }), /failed after 3 attempts/);
  assert.equal(attempts, 3);
});

test('rejects incomplete SMTP configuration instead of silently claiming delivery', async () => {
  await assert.rejects(sendFilterNotification({ env: {}, payload: buildFilterNotification({ status: 'success' }) }), /settings are incomplete/);
});
