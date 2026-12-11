const DEVICE_PATTERN = /^[a-fA-F0-9]{64}$/;
const LICENSE_REF_PATTERN = /^[a-zA-Z0-9._-]{8,128}$/;
const RSA_ALGORITHM_IDENTIFIER = Uint8Array.from([
  0x30, 0x0d, 0x06, 0x09, 0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00
]);

function decodeBase64(value) {
  if (typeof value !== 'string' || !/^[A-Za-z0-9+/]+={0,2}$/.test(value) || value.length % 4 !== 0) {
    throw new Error('GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64 must be valid base64.');
  }
  const binary = atob(value);
  return Uint8Array.from(binary, (character) => character.charCodeAt(0));
}

function encodeBase64(bytes) {
  let binary = '';
  for (let offset = 0; offset < bytes.length; offset += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + 0x8000));
  }
  return btoa(binary);
}

function readTlv(bytes, offset) {
  if (offset + 2 > bytes.length) throw new Error('Invalid PKCS#8 DER.');
  const tag = bytes[offset];
  let length = bytes[offset + 1];
  let cursor = offset + 2;
  if (length & 0x80) {
    const count = length & 0x7f;
    if (count === 0 || count > 4 || cursor + count > bytes.length) throw new Error('Invalid PKCS#8 DER length.');
    length = 0;
    for (let i = 0; i < count; i += 1) length = length * 256 + bytes[cursor++];
  }
  const end = cursor + length;
  if (end > bytes.length) throw new Error('Truncated PKCS#8 DER.');
  return { tag, start: cursor, end, next: end };
}

function derLength(length) {
  if (length < 0x80) return Uint8Array.of(length);
  const octets = [];
  let value = length;
  while (value > 0) { octets.unshift(value & 0xff); value >>>= 8; }
  return Uint8Array.of(0x80 | octets.length, ...octets);
}

function derWrap(tag, value) {
  return Uint8Array.from([tag, ...derLength(value.length), ...value]);
}

function concat(...parts) {
  const output = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0));
  let offset = 0;
  for (const part of parts) { output.set(part, offset); offset += part.length; }
  return output;
}

function publicSpkiFromPkcs8(pkcs8) {
  const outer = readTlv(pkcs8, 0);
  if (outer.tag !== 0x30) throw new Error('License signing key must be PKCS#8 DER.');
  const version = readTlv(pkcs8, outer.start);
  const algorithm = readTlv(pkcs8, version.next);
  const privateOctets = readTlv(pkcs8, algorithm.next);
  if (version.tag !== 0x02 || algorithm.tag !== 0x30 || privateOctets.tag !== 0x04) {
    throw new Error('License signing key must be an RSA PKCS#8 private key.');
  }
  const rsa = pkcs8.subarray(privateOctets.start, privateOctets.end);
  const rsaSequence = readTlv(rsa, 0);
  if (rsaSequence.tag !== 0x30) throw new Error('Invalid RSA private key.');
  const rsaVersion = readTlv(rsa, rsaSequence.start);
  const modulus = readTlv(rsa, rsaVersion.next);
  const exponent = readTlv(rsa, modulus.next);
  if (rsaVersion.tag !== 0x02 || modulus.tag !== 0x02 || exponent.tag !== 0x02) {
    throw new Error('Invalid RSA public parameters.');
  }
  const n = rsa.subarray(modulus.start, modulus.end);
  const e = rsa.subarray(exponent.start, exponent.end);
  const rsaPublicKey = derWrap(0x30, concat(derWrap(0x02, n), derWrap(0x02, e)));
  const bitString = derWrap(0x03, concat(Uint8Array.of(0), rsaPublicKey));
  return derWrap(0x30, concat(RSA_ALGORITHM_IDENTIFIER, bitString));
}

function validateClaims({ licenseRef, deviceBinding, expiresAt, now, maxTtlSeconds }) {
  if (typeof licenseRef !== 'string' || !LICENSE_REF_PATTERN.test(licenseRef)) {
    throw new Error('라이선스 참조 값이 올바르지 않습니다.');
  }
  if (typeof deviceBinding !== 'string' || !DEVICE_PATTERN.test(deviceBinding)) {
    throw Object.assign(new Error('기기 바인딩 값이 올바르지 않습니다.'), { status: 400 });
  }
  if (!Number.isFinite(now) || now < 0) throw new Error('현재 시각이 올바르지 않습니다.');
  if (!Number.isInteger(maxTtlSeconds) || maxTtlSeconds < 1) throw new Error('토큰 최대 유효기간이 올바르지 않습니다.');
  const licenseExpiry = expiresAt === null
    ? 253402300799
    : Math.floor(new Date(expiresAt).getTime() / 1000);
  const issued = Math.floor(now / 1000);
  if (!Number.isSafeInteger(licenseExpiry) || licenseExpiry <= issued) {
    throw new Error('라이선스 만료 시각이 올바르지 않습니다.');
  }
  return { device: deviceBinding.toLowerCase(), issued, licenseExpiry, expiry: Math.min(licenseExpiry, issued + maxTtlSeconds) };
}

export async function createEntitlementToken({
  licenseRef, deviceBinding, expiresAt, privateKeyPkcs8B64, now = Date.now(),
  maxTtlSeconds = 24 * 60 * 60
}) {
  const claims = validateClaims({ licenseRef, deviceBinding, expiresAt, now, maxTtlSeconds });
  const pkcs8 = decodeBase64(privateKeyPkcs8B64);
  const key = await crypto.subtle.importKey(
    'pkcs8', pkcs8,
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' },
    false, ['sign']
  );
  const payload = [
    'tokenVersion=1',
    'product=guardian',
    'entitlement=pro',
    `issuedAt=${claims.issued}`,
    `licenseExpiresAt=${claims.licenseExpiry}`,
    `expiresAt=${claims.expiry}`,
    `licenseRef=${licenseRef}`,
    `deviceBinding=${claims.device}`
  ].join('\n');
  const signature = await crypto.subtle.sign(
    'RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(payload)
  );
  return { payload, signature: encodeBase64(new Uint8Array(signature)) };
}

export async function licenseSigningPublicKeyInfo(privateKeyPkcs8B64) {
  const pkcs8 = decodeBase64(privateKeyPkcs8B64);
  const spki = publicSpkiFromPkcs8(pkcs8);
  const key = await crypto.subtle.importKey(
    'spki', spki,
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' },
    true, ['verify']
  );
  const details = await crypto.subtle.exportKey('jwk', key);
  const modulus = decodeBase64(details.n.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - details.n.length % 4) % 4));
  let leadingZeroBits = 0;
  for (let mask = 0x80; mask > 0 && (modulus[0] & mask) === 0; mask >>= 1) leadingZeroBits += 1;
  const modulusBits = modulus.length * 8 - leadingZeroBits;
  if (modulusBits < 2048) throw new Error('RSA 2048-bit license signing key is required.');
  const digest = await crypto.subtle.digest('SHA-256', spki);
  return {
    publicKey: encodeBase64(spki),
    publicKeySha256: Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('')
  };
}
