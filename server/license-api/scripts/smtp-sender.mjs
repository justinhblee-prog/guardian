export function resolveAdminEmail(env = process.env) {
  const sender = env.GUARDIAN_ADMIN_SMTP_FROM?.trim() || env.GUARDIAN_ADMIN_SMTP_USER?.trim();
  if (!sender) throw new Error('Missing required setting: GUARDIAN_ADMIN_SMTP_USER');
  const email = sender.toLowerCase();
  if (!/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(email)) {
    throw new Error('Configured SMTP sender is not a valid admin email');
  }
  return email;
}

export function resolveSmtpFrom(env = process.env) {
  const user = env.GUARDIAN_ADMIN_SMTP_USER?.trim();
  if (!user) throw new Error('Missing required SMTP setting: GUARDIAN_ADMIN_SMTP_USER');
  return env.GUARDIAN_ADMIN_SMTP_FROM?.trim() || user;
}
