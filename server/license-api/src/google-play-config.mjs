import { createPrivateKey } from 'node:crypto';

const GOOGLE_PLAY_EMAIL = /^[^\\s@]+@[^\\s@]+\\.iam\\.gserviceaccount\\.com$/;
const GOOGLE_PLAY_PRODUCT_ID = /^[A-Za-z0-9_.-]{1,120}$/;

export function validateGooglePlayConfig(environment = {}) {
  const raw = {
    packageName: String(environment.GOOGLE_PLAY_PACKAGE_NAME || 'com.guardian.adblock').trim(),
    productIds: String(environment.GOOGLE_PLAY_PRODUCT_IDS || '').trim(),
    serviceAccountJson: String(environment.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON || '').trim(),
    rtdnAudience: String(environment.GOOGLE_PLAY_RTDN_AUDIENCE || '').trim(),
    rtdnServiceAccountEmail: String(environment.GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT_EMAIL || '').trim()
  };
  const supplied = Object.values(raw).filter(Boolean).length;
  const requiredValues = [
    raw.productIds,
    raw.serviceAccountJson,
    raw.rtdnAudience,
    raw.rtdnServiceAccountEmail
  ];
  if (requiredValues.every(value => !value)) return null;
  if (requiredValues.some(value => !value)) {
    throw new Error('Google Play billing configuration must be supplied as a complete set.');
  }
  if (!/^[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)+$/i.test(raw.packageName)) {
    throw new Error('GOOGLE_PLAY_PACKAGE_NAME is malformed.');
  }
  const productIds = raw.productIds.split(',').map(value => value.trim()).filter(Boolean);
  if (productIds.length < 1 || productIds.length > 10 ||
      productIds.some(value => !GOOGLE_PLAY_PRODUCT_ID.test(value)) ||
      new Set(productIds).size !== productIds.length) {
    throw new Error('GOOGLE_PLAY_PRODUCT_IDS must contain 1-10 unique valid product IDs.');
  }
  let serviceAccount;
  try {
    serviceAccount = JSON.parse(raw.serviceAccountJson);
  } catch {
    throw new Error('GOOGLE_PLAY_SERVICE_ACCOUNT_JSON must contain valid JSON.');
  }
  if (serviceAccount?.type !== 'service_account' ||
      typeof serviceAccount.client_email !== 'string' ||
      !GOOGLE_PLAY_EMAIL.test(serviceAccount.client_email) ||
      typeof serviceAccount.private_key !== 'string' ||
      !serviceAccount.private_key.includes('PRIVATE KEY')) {
    throw new Error('Google Play service account JSON is missing required service-account fields.');
  }
  let key;
  try {
    key = createPrivateKey(serviceAccount.private_key.replace(/\\\\n/g, '\\n'));
  } catch {
    throw new Error('Google Play service account private key is invalid.');
  }
  const bits = key.asymmetricKeyDetails?.modulusLength ?? 0;
  if (key.asymmetricKeyType !== 'rsa' || bits < 2048 || bits > 4096) {
    throw new Error('Google Play service account key must be RSA 2048-4096 bits.');
  }
  let audience;
  try {
    audience = new URL(raw.rtdnAudience);
  } catch {
    throw new Error('GOOGLE_PLAY_RTDN_AUDIENCE must be a valid HTTPS URL.');
  }
  if (audience.protocol !== 'https:' || !audience.hostname ||
      audience.username || audience.password || audience.search || audience.hash) {
    throw new Error('GOOGLE_PLAY_RTDN_AUDIENCE must be a clean HTTPS URL.');
  }
  if (!GOOGLE_PLAY_EMAIL.test(raw.rtdnServiceAccountEmail)) {
    throw new Error('GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT_EMAIL must be a Google service-account email.');
  }
  return Object.freeze({
    packageName: raw.packageName,
    productIds: productIds.join(','),
    serviceAccountJson: JSON.stringify(serviceAccount),
    rtdnAudience: audience.toString(),
    rtdnServiceAccountEmail: raw.rtdnServiceAccountEmail
  });
}
