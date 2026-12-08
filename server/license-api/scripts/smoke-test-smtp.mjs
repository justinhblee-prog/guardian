import nodemailer from 'nodemailer';
import { resolveSmtpFrom } from './smtp-sender.mjs';

const required = name => {
  const value = process.env[name];
  if (!value?.trim()) throw new Error(`Missing required SMTP setting: ${name}`);
  return value.trim();
};

const host = required('GUARDIAN_ADMIN_SMTP_HOST');
const port = Number(required('GUARDIAN_ADMIN_SMTP_PORT'));
const secure = required('GUARDIAN_ADMIN_SMTP_SECURE').toLowerCase() === 'true';
const user = required('GUARDIAN_ADMIN_SMTP_USER');
const pass = required('GUARDIAN_ADMIN_SMTP_PASS').replace(/\s+/g, '');
if (pass.length !== 16) throw new Error('Gmail App Password must contain 16 characters after whitespace removal');
const from = resolveSmtpFrom(process.env);

if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Invalid SMTP port');
if (from.toLowerCase() !== user.toLowerCase()) {
  throw new Error('SMTP smoke test is restricted to the configured sender mailbox');
}

const transport = nodemailer.createTransport({
  host,
  port,
  secure: secure || port === 465,
  auth: { user, pass },
  connectionTimeout: 15000,
  greetingTimeout: 15000,
  socketTimeout: 30000
});

try {
  await transport.verify();
  const result = await transport.sendMail({
    from,
    to: from,
    subject: '[Guardian] SMTP delivery test',
    text: 'This is a one-time SMTP configuration test from Guardian. No license or customer record was created or changed.'
  });
  if (!Array.isArray(result.accepted) || !result.accepted.some(value => String(value).toLowerCase() === from.toLowerCase())) {
    throw new Error('Gmail SMTP did not accept the configured sender mailbox as recipient');
  }
  console.log(`Gmail SMTP authentication and recipient acceptance succeeded. Message ID: ${result.messageId || 'accepted'}`);
} finally {
  transport.close();
}
