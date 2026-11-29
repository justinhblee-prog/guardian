import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync } from 'node:crypto';
import { validateGooglePlayConfig } from '../src/google-play-config.mjs';

function validEnvironment() {
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  return {
    GOOGLE_PLAY_PACKAGE_NAME: 'com.guardian.adblock',
    GOOGLE_PLAY_PRODUCT_IDS: 'guardian_pro_monthly,guardian_pro_yearly',
    GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: JSON.stringify({
      type: 'service_account',
      project_id: 'guardian-billing-test',
      client_email: 'guardian-billing@example.iam.gserviceaccount.com',
      private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }).toString().replace(/\n/g, '\\n')
    }),
    GOOGLE_PLAY_RTDN_AUDIENCE: 'https://guardian.example.test/v1/billing/google-play/rtdn',
    GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT_EMAIL: 'guardian-rtdn@example.iam.gserviceaccount.com'
  };
}

test('Google Play configuration remains disabled when no Play credentials are supplied', () => {
  assert.equal(validateGooglePlayConfig({}), null);
});

test('Google Play configuration validates SKU, service-account key and RTDN audience', () => {
  const result = validateGooglePlayConfig(validEnvironment());
  assert.equal(result.packageName, 'com.guardian.adblock');
  assert.equal(result.productIds, 'guardian_pro_monthly,guardian_pro_yearly');
  assert.equal(result.rtdnAudience, 'https://guardian.example.test/v1/billing/google-play/rtdn');
  assert.equal(result.rtdnServiceAccountEmail, 'guardian-rtdn@example.iam.gserviceaccount.com');
  assert.ok(JSON.parse(result.serviceAccountJson).private_key.includes('PRIVATE KEY'));
});

test('partial Google Play deployment configuration fails closed', () => {
  assert.throws(
    () => validateGooglePlayConfig({ GOOGLE_PLAY_PRODUCT_IDS: 'guardian_pro_monthly' }),
    /complete set/
  );
});

test('invalid, duplicate and excessive product IDs are rejected', () => {
  for (const productIds of ['bad sku', 'same,same', Array.from({ length: 11 }, (_, i) => 'sku' + i).join(',')]) {
    assert.throws(
      () => validateGooglePlayConfig({ ...validEnvironment(), GOOGLE_PLAY_PRODUCT_IDS: productIds }),
      /GOOGLE_PLAY_PRODUCT_IDS/
    );
  }
});

test('non-HTTPS RTDN audiences and non-service-account emails are rejected', () => {
  const env = validEnvironment();
  assert.throws(
    () => validateGooglePlayConfig({ ...env, GOOGLE_PLAY_RTDN_AUDIENCE: 'http://guardian.example.test/rtdn' }),
    /clean HTTPS URL/
  );
  assert.throws(
    () => validateGooglePlayConfig({ ...env, GOOGLE_PLAY_RTDN_SERVICE_ACCOUNT_EMAIL: 'attacker@example.com' }),
    /Google service-account email/
  );
});
