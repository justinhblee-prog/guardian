import { defineConfig } from '@neon/config/v1';

export default defineConfig({
  auth: true,
  buckets: {
    // Beta/Dev APKs and manifests must never be anonymously readable.
    'guardian-private-updates': { access: 'private' }
  },
  functions: {
    guardianapi: {
      name: 'Guardian License API',
      source: './functions/guardianapi/index.mjs',
      env: {
        GUARDIAN_ADMIN_TOKEN: { value: process.env.GUARDIAN_ADMIN_TOKEN, required: false },
        GUARDIAN_ADMIN_EMAIL: { value: process.env.GUARDIAN_ADMIN_EMAIL, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_AUTH_SECRET: { value: process.env.GUARDIAN_ADMIN_AUTH_SECRET, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_SMTP_HOST: { value: process.env.GUARDIAN_ADMIN_SMTP_HOST, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_SMTP_PORT: { value: process.env.GUARDIAN_ADMIN_SMTP_PORT, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_SMTP_SECURE: { value: process.env.GUARDIAN_ADMIN_SMTP_SECURE, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_SMTP_USER: { value: process.env.GUARDIAN_ADMIN_SMTP_USER, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_SMTP_PASS: { value: process.env.GUARDIAN_ADMIN_SMTP_PASS, required: false, onUndefined: 'skip' },
        GUARDIAN_ADMIN_SMTP_FROM: { value: process.env.GUARDIAN_ADMIN_SMTP_FROM, required: false, onUndefined: 'skip' },
        GUARDIAN_LICENSE_LOOKUP_SECRET: { value: process.env.GUARDIAN_LICENSE_LOOKUP_SECRET, required: false },
        GUARDIAN_LICENSE_PUBLIC_KEY: { value: process.env.GUARDIAN_LICENSE_PUBLIC_KEY, required: false, onUndefined: 'skip' },
        GUARDIAN_LICENSE_PRIVATE_KEY: { value: process.env.GUARDIAN_LICENSE_PRIVATE_KEY, required: false, onUndefined: 'skip' },
        PG_POOL_MAX: { value: process.env.PG_POOL_MAX || '5' },
        GUARDIAN_RATE_LIMIT_WINDOW_MS: { value: process.env.GUARDIAN_RATE_LIMIT_WINDOW_MS || '60000' },
        GUARDIAN_RATE_LIMIT_MAX: { value: process.env.GUARDIAN_RATE_LIMIT_MAX || '30' }
      }
    }
  },
  branch: () => ({
    functions: {
      guardianapi: { runtime: 'nodejs24' }
    }
  })
});
