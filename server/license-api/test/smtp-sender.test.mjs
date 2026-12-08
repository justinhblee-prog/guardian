import test from 'node:test';
import assert from 'node:assert/strict';
import { resolveAdminEmail, resolveSmtpFrom } from '../scripts/smtp-sender.mjs';

test('admin email uses explicit sender when configured', () => {
  assert.equal(resolveAdminEmail({
    GUARDIAN_ADMIN_SMTP_FROM: ' Admin@Example.com ',
    GUARDIAN_ADMIN_SMTP_USER: 'smtp-user@example.com'
  }), 'admin@example.com');
});

test('admin email falls back to SMTP user when sender is unset', () => {
  assert.equal(resolveAdminEmail({
    GUARDIAN_ADMIN_SMTP_USER: ' Admin@Example.com '
  }), 'admin@example.com');
});

test('admin email rejects missing SMTP identity', () => {
  assert.throws(() => resolveAdminEmail({}), /GUARDIAN_ADMIN_SMTP_USER/);
});

test('SMTP from uses explicit sender when configured', () => {
  assert.equal(resolveSmtpFrom({
    GUARDIAN_ADMIN_SMTP_FROM: ' sender@example.com ',
    GUARDIAN_ADMIN_SMTP_USER: 'smtp-user@example.com'
  }), 'sender@example.com');
});

test('SMTP from falls back to trimmed SMTP user when sender is unset', () => {
  assert.equal(resolveSmtpFrom({
    GUARDIAN_ADMIN_SMTP_USER: ' smtp-user@example.com '
  }), 'smtp-user@example.com');
});

test('SMTP from rejects missing SMTP user', () => {
  assert.throws(() => resolveSmtpFrom({}), /GUARDIAN_ADMIN_SMTP_USER/);
});
