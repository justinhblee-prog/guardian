import test from 'node:test';
import assert from 'node:assert/strict';
import { sendFilterPublishNotification } from '../src/filter-publish-notification.mjs';

const environment = {
  GUARDIAN_ADMIN_SMTP_HOST: 'smtp.example.test',
  GUARDIAN_ADMIN_SMTP_PORT: '587',
  GUARDIAN_ADMIN_SMTP_SECURE: 'false',
  GUARDIAN_ADMIN_SMTP_USER: 'guardian@example.test',
  GUARDIAN_ADMIN_SMTP_PASS: 'test-secret',
  GUARDIAN_ADMIN_SMTP_FROM: 'Guardian <guardian@example.test>',
  GUARDIAN_ADMIN_EMAIL: 'admin@example.test'
};
const payload = {
  status: 'success',
  runUrl: 'https://github.com/justinhblee-prog/guardian/actions/runs/12345',
  commit: 'a'.repeat(40),
  sourceCount: 0,
  details: 'signed filters published'
};

test('uses server-side SMTP settings for a fixed administrator recipient', async () => {
  let options, message, closed = false;
  const result = await sendFilterPublishNotification({
    environment,
    mailer: { createTransport: value => {
      options = value;
      return {
        sendMail: async value => { message = value; return { accepted: ['admin@example.test'], messageId: 'mail-1' }; },
        close: () => { closed = true; }
      };
    }},
    adminEmail: 'admin@example.test',
    payload
  });
  assert.equal(options.auth.pass, 'test-secret');
  assert.equal(options.tls.minVersion, 'TLSv1.2');
  assert.equal(message.to, 'admin@example.test');
  assert.match(message.text, /signed filters published/);
  assert.equal(result.sent, true);
  assert.equal(closed, true);
});

test('verifies the existing SMTP transport without sending an email', async () => {
  let verified = 0;
  const result = await sendFilterPublishNotification({
    environment,
    mailer: { createTransport: () => ({ verify: async () => { verified += 1; }, close() {} }) },
    adminEmail: 'admin@example.test',
    payload: { status: 'verify' }
  });
  assert.equal(result.verified, true);
  assert.equal(verified, 1);
});

test('rejects malformed workflow metadata and never accepts a caller-selected recipient', async () => {
  await assert.rejects(sendFilterPublishNotification({
    environment,
    mailer: { createTransport: () => ({ sendMail: async () => ({ accepted: ['attacker@example.test'] }) }) },
    adminEmail: 'admin@example.test',
    payload: { ...payload, runUrl: 'https://attacker.invalid/run' }
  }), /filter_notification_payload_invalid/);
});

test('fails closed when server SMTP configuration is incomplete', async () => {
  await assert.rejects(sendFilterPublishNotification({
    environment: {},
    mailer: { createTransport: () => { throw new Error('must not create transport'); } },
    adminEmail: 'admin@example.test',
    payload
  }), /filter_notification_smtp_not_configured/);
});

test('does not report delivery when SMTP rejects the configured recipient', async () => {
  await assert.rejects(sendFilterPublishNotification({
    environment,
    mailer: { createTransport: () => ({ sendMail: async () => ({ accepted: [] }), close() {} }) },
    adminEmail: 'admin@example.test',
    payload
  }), /filter_notification_recipient_not_accepted/);
});
