import test, { before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, randomUUID, sign, verify } from 'node:crypto';
import { createServer as createNetServer } from 'node:net';
import { readFileSync } from 'node:fs';
import { createPostgresRateLimiter } from '../src/rate-limit.mjs';

const databaseUrl = process.env.DATABASE_URL;
if (!databaseUrl) {
  test('PostgreSQL license API integration suite', { skip: 'DATABASE_URL is not configured outside CI integration runs.' }, () => {});
} else {
  process.env.NODE_ENV = 'test';
  process.env.GUARDIAN_ADMIN_TOKEN = 'integration-admin-token-which-is-long-enough';
  process.env.GUARDIAN_LICENSE_LOOKUP_SECRET = 'integration-lookup-secret-at-least-32-characters';
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  process.env.GUARDIAN_LICENSE_PRIVATE_KEY = privateKey.export({ type: 'pkcs8', format: 'pem' }).toString();
  process.env.AWS_ACCESS_KEY_ID = 'integration-storage-access-key';
  process.env.AWS_SECRET_ACCESS_KEY = 'integration-storage-secret-key-long-enough';
  process.env.AWS_ENDPOINT_URL_S3 = 'https://storage.integration.example/';
  process.env.AWS_REGION = 'ap-southeast-1';
  process.env.GUARDIAN_ADMIN_EMAIL = 'guardian-admin@integration.example';
  process.env.GUARDIAN_ADMIN_AUTH_SECRET = 'integration-admin-auth-secret-at-least-32-characters';
  process.env.GUARDIAN_ADMIN_SMTP_HOST = '127.0.0.1';
  process.env.GUARDIAN_ADMIN_SMTP_USER = 'integration-user';
  process.env.GUARDIAN_ADMIN_SMTP_PASS = 'integration-password';
  process.env.GUARDIAN_ADMIN_SMTP_FROM = 'Guardian Test <guardian@example.test>';
  process.env.GUARDIAN_ADMIN_SMTP_SECURE = 'false';
  let capturedAdminEmail = '';
  let smtpBuffer = '';
  const smtpServer = createNetServer(socket => {
    socket.write('220 guardian-integration ESMTP\r\n');
    let buffer = '';
    let dataMode = false;
    let authStep = 0;
    socket.on('data', chunk => {
      buffer += chunk.toString('utf8');
      while (true) {
        if (dataMode) {
          const end = buffer.indexOf('\r\n.\r\n');
          if (end < 0) return;
          capturedAdminEmail = buffer.slice(0, end);
          buffer = buffer.slice(end + 5);
          dataMode = false;
          socket.write('250 2.0.0 queued\r\n');
          continue;
        }
        const end = buffer.indexOf('\r\n');
        if (end < 0) return;
        const line = buffer.slice(0, end);
        buffer = buffer.slice(end + 2);
        const command = line.split(' ')[0].toUpperCase();
        if (command === 'EHLO' || command === 'HELO') socket.write('250-localhost\r\n250 AUTH PLAIN LOGIN\r\n');
        else if (command === 'AUTH') {
          if (line.toUpperCase().startsWith('AUTH LOGIN')) { authStep = 1; socket.write('334 VXNlcm5hbWU6\r\n'); }
          else socket.write('235 2.7.0 authenticated\r\n');
        } else if (authStep === 1) { authStep = 2; socket.write('334 UGFzc3dvcmQ6\r\n'); }
        else if (authStep === 2) { authStep = 0; socket.write('235 2.7.0 authenticated\r\n'); }
        else if (command === 'MAIL' || command === 'RCPT' || command === 'RSET') socket.write('250 2.1.0 ok\r\n');
        else if (command === 'DATA') { dataMode = true; socket.write('354 end with <CRLF>.<CRLF>\r\n'); }
        else if (command === 'QUIT') { socket.write('221 2.0.0 bye\r\n'); socket.end(); }
        else socket.write('250 2.0.0 ok\r\n');
      }
    });
    socket.on('error', () => {});
  });
  await new Promise(resolve => smtpServer.listen(0, '127.0.0.1', resolve));
  process.env.GUARDIAN_ADMIN_SMTP_PORT = String(smtpServer.address().port);
  process.env.GUARDIAN_RATE_LIMIT_MAX = '100';

  const { default: pg } = await import('pg');
  const pool = new pg.Pool({ connectionString: databaseUrl });
  const { server, pool: apiPool } = await import('../src/server.mjs');
  let baseUrl;
  const adminHeaders = {
    'content-type': 'application/json',
    authorization: `Bearer ${process.env.GUARDIAN_ADMIN_TOKEN}`
  };
  const post = async (path, body, headers = {}) => fetch(`${baseUrl}${path}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...headers },
    body: JSON.stringify(body)
  });
  const issue = async (maxDevices = 1) => {
    const response = await post('/v1/admin/licenses', { validDays: 30, maxDevices }, adminHeaders);
    assert.equal(response.status, 200);
    return response.json();
  };
  const assertSignedToken = (token, expectedLicenseExpiresAt = undefined) => {
    assert.equal(typeof token.payload, 'string');
    assert.equal(typeof token.signature, 'string');
    assert.equal(token.data, undefined, 'activation response must expose the signed token at the top level');
    assert.equal(verify(
      'RSA-SHA256',
      Buffer.from(token.payload, 'utf8'),
      publicKey,
      Buffer.from(token.signature, 'base64')
    ), true);
    assert.ok(token.payload.startsWith(["tokenVersion=1", "product=guardian", "entitlement=pro"].join(String.fromCharCode(10))));
    const issuedAt = Number(/^issuedAt=(\d+)$/m.exec(token.payload)?.[1]);
    const expiresAt = Number(/^expiresAt=(\d+)$/m.exec(token.payload)?.[1]);
    const licenseExpiryClaim = /^licenseExpiresAt=(\d+)$/m.exec(token.payload);
    assert.equal(token.expiresIn, expiresAt - issuedAt);
    assert.ok(token.expiresIn > 0 && token.expiresIn <= 24 * 60 * 60);
    if (expectedLicenseExpiresAt === null) {
      assert.ok(licenseExpiryClaim, 'perpetual license must carry the shared display sentinel');
      assert.equal(Number(licenseExpiryClaim[1]), 253402300799);
    } else {
      assert.ok(licenseExpiryClaim, 'dated license must carry its independent calendar expiry');
      const licenseExpiresAt = Number(licenseExpiryClaim[1]);
      assert.ok(Number.isFinite(licenseExpiresAt) && licenseExpiresAt >= expiresAt);
      assert.ok(licenseExpiresAt > issuedAt, 'underlying license expiry must be separate from the short refresh-token expiry');
      if (expectedLicenseExpiresAt !== undefined) {
        assert.equal(licenseExpiresAt, Math.floor(new Date(expectedLicenseExpiresAt).getTime() / 1000));
      }
    }
  };

  before(async () => {
    await pool.query('CREATE SCHEMA IF NOT EXISTS neon_auth');
    await pool.query(`CREATE TABLE IF NOT EXISTS neon_auth."user" (
      id uuid PRIMARY KEY,
      name text NOT NULL DEFAULT '',
      email text NOT NULL UNIQUE,
      "emailVerified" boolean NOT NULL DEFAULT false,
      role text,
      banned boolean,
      "banExpires" timestamptz
    )`);
    await pool.query(`CREATE TABLE IF NOT EXISTS neon_auth.session (
      id uuid PRIMARY KEY,
      token text NOT NULL UNIQUE,
      "expiresAt" timestamptz NOT NULL,
      "userId" uuid NOT NULL REFERENCES neon_auth."user"(id) ON DELETE CASCADE
    )`);
    await pool.query('TRUNCATE neon_auth.session, neon_auth."user" CASCADE');
    await pool.query('TRUNCATE guardian_admin_sessions, guardian_admin_auth_challenges, guardian_update_manifests, api_rate_limit_buckets, support_tickets, license_events, activations, licenses RESTART IDENTITY CASCADE');
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    baseUrl = `http://127.0.0.1:${server.address().port}`;
  });


  test('administrator email OTP is delivered, verified once and exchanged for an HttpOnly session cookie', async () => {
    const request = await post('/v1/admin/auth/request-code', { email: process.env.GUARDIAN_ADMIN_EMAIL });
    assert.equal(request.status, 200);
    assert.deepEqual(await request.json(), { sent: true, expiresIn: 600 });
    assert.match(capturedAdminEmail, /Guardian/);
    const bodyStart = capturedAdminEmail.indexOf('\r\n\r\n');
    assert.ok(bodyStart >= 0, 'SMTP message must include MIME headers and a body');
    let messageBody = capturedAdminEmail.slice(bodyStart + 4);
    const transferEncoding = /Content-Transfer-Encoding:\s*([^\r\n]+)/i.exec(capturedAdminEmail)?.[1]?.trim().toLowerCase();
    if (transferEncoding === 'base64') messageBody = Buffer.from(messageBody.replace(/\s/g, ''), 'base64').toString('utf8');
    else if (transferEncoding === 'quoted-printable') {
      messageBody = messageBody.replace(/=\r\n/g, '').replace(/=([A-F0-9]{2})/gi, (_, hex) => String.fromCharCode(parseInt(hex, 16)));
    }
    const codeMatch = /관리자 로그인 인증 코드: (\d{6})/.exec(messageBody);
    assert.ok(codeMatch, 'decoded SMTP message body must contain the six digit OTP');
    const code = codeMatch[1];

    const invalid = await post('/v1/admin/auth/verify-code', {
      email: process.env.GUARDIAN_ADMIN_EMAIL, code: '000000'
    });
    assert.equal(invalid.status, 401);

    const verified = await post('/v1/admin/auth/verify-code', {
      email: process.env.GUARDIAN_ADMIN_EMAIL, code
    });
    assert.equal(verified.status, 200);
    const cookie = verified.headers.get('set-cookie');
    assert.match(cookie, /guardian_admin_session=/);
    assert.match(cookie, /HttpOnly/);
    assert.match(cookie, /Secure/);
    assert.match(cookie, /SameSite=Strict/);
    const token = /guardian_admin_session=([^;]+)/.exec(cookie)?.[1];
    assert.ok(token && token.length >= 32);

    const sessionHeaders = { cookie: `guardian_admin_session=${token}` };
    const restored = await fetch(`${baseUrl}/v1/admin/auth/verify`, { headers: sessionHeaders });
    assert.equal(restored.status, 200);
    assert.deepEqual(await restored.json(), { authenticated: true, channels: ['admin'] });

    const licenses = await fetch(`${baseUrl}/v1/admin/licenses`, { headers: sessionHeaders });
    assert.equal(licenses.status, 200);

    const logout = await post('/v1/admin/auth/logout', {}, sessionHeaders);
    assert.equal(logout.status, 200);
    assert.match(logout.headers.get('set-cookie'), /Max-Age=0/);
    const rejected = await fetch(`${baseUrl}/v1/admin/auth/verify`, { headers: sessionHeaders });
    assert.equal(rejected.status, 401);
  });

  test('Neon Auth verified admin session exchanges to a revocable Guardian admin cookie', async () => {
    const adminId = randomUUID();
    const sessionId = randomUUID();
    const sessionToken = `neon-auth-integration-${randomUUID()}-session-token`;
    await pool.query(
      `INSERT INTO neon_auth."user"(id,name,email,"emailVerified",role,banned,"banExpires")
       VALUES($1,'Neon Admin Integration','neon-admin-integration@example.test',true,'admin',false,NULL)`,
      [adminId]
    );
    await pool.query(
      `INSERT INTO neon_auth.session(id,token,"expiresAt","userId")
       VALUES($1,$2,now()+interval '1 hour',$3)`,
      [sessionId, sessionToken, adminId]
    );

    const exchanged = await post('/v1/admin/auth/neon-session', { sessionToken });
    assert.equal(exchanged.status, 200);
    const exchangeBody = await exchanged.json();
    assert.equal(exchangeBody.authenticated, true);
    assert.equal(exchangeBody.email, 'neon-admin-integration@example.test');
    assert.equal(exchangeBody.expiresIn, 8 * 60 * 60);
    const cookieHeader = exchanged.headers.get('set-cookie');
    assert.match(cookieHeader, /guardian_admin_session=/);
    assert.match(cookieHeader, /HttpOnly/);
    assert.match(cookieHeader, /Secure/);
    assert.match(cookieHeader, /SameSite=Strict/);
    const cookie = cookieHeader.split(';', 1)[0];

    const verified = await fetch(`${baseUrl}/v1/admin/auth/verify`, { headers: { cookie } });
    assert.equal(verified.status, 200);
    assert.deepEqual(await verified.json(), { authenticated: true, channels: ['admin'] });

    const logout = await post('/v1/admin/auth/logout', {}, { cookie });
    assert.equal(logout.status, 200);
    const afterLogout = await fetch(`${baseUrl}/v1/admin/auth/verify`, { headers: { cookie } });
    assert.equal(afterLogout.status, 401);

    const deniedCases = [
      { id: randomUUID(), email: 'neon-member@example.test', verified: true, role: 'member', banned: false, banExpires: null },
      { id: randomUUID(), email: 'neon-unverified@example.test', verified: false, role: 'admin', banned: false, banExpires: null },
      { id: randomUUID(), email: 'neon-banned@example.test', verified: true, role: 'admin', banned: true, banExpires: null },
      { id: randomUUID(), email: 'neon-ban-expiry@example.test', verified: true, role: 'admin', banned: true, banExpires: new Date(Date.now() + 60_000) }
    ];
    for (const denied of deniedCases) {
      const deniedToken = `neon-auth-integration-${randomUUID()}-session-token`;
      await pool.query(
        `INSERT INTO neon_auth."user"(id,name,email,"emailVerified",role,banned,"banExpires")
         VALUES($1,'Neon Auth Negative Test',$2,$3,$4,$5,$6)`,
        [denied.id, denied.email, denied.verified, denied.role, denied.banned, denied.banExpires]
      );
      await pool.query(
        `INSERT INTO neon_auth.session(id,token,"expiresAt","userId")
         VALUES($1,$2,now()+interval '1 hour',$3)`,
        [randomUUID(), deniedToken, denied.id]
      );
      const response = await post('/v1/admin/auth/neon-session', { sessionToken: deniedToken });
      assert.equal(response.status, 401, `Neon Auth denial expected for ${denied.email}`);
    }
  });

  test('PostgreSQL rate limiter prunes expired buckets during bounded cleanup', async () => {
    const cleanup = createPostgresRateLimiter(pool, {
      windowMs: 1_000,
      maxRequests: 2,
      cleanupEvery: 1
    });
    const staleKey = `expired-rate-limit-test:${randomUUID()}`;
    try {
      await pool.query(
        `INSERT INTO api_rate_limit_buckets(bucket_key, window_started_at, request_count)
         VALUES($1, clock_timestamp() - interval '2 seconds', 1)`,
        [staleKey]
      );
      await cleanup(`active-rate-limit-test:${randomUUID()}`);
      const stale = await pool.query(
        'SELECT bucket_key FROM api_rate_limit_buckets WHERE bucket_key=$1',
        [staleKey]
      );
      assert.equal(stale.rowCount, 0);
    } finally {
      await pool.query(
        'DELETE FROM api_rate_limit_buckets WHERE bucket_key LIKE $1',
        ['%rate-limit-test:%']
      );
    }
  });

  test('license issuance stores only salted hashes and an HMAC lookup index, never the plaintext key', async () => {
    const issued = await issue(1);
    const stored = await pool.query(
      `SELECT key_salt, key_hash, key_lookup, to_jsonb(l)::text AS serialized
       FROM licenses l
       WHERE id=$1`,
      [issued.license.id]
    );
    assert.equal(stored.rowCount, 1);
    const row = stored.rows[0];
    assert.match(row.key_salt, /^[a-f0-9]{32}$/i);
    assert.match(row.key_hash, /^[a-f0-9]{128}$/i);
    assert.match(row.key_lookup, /^[a-f0-9]{64}$/i);
    assert.equal(row.serialized.includes(issued.licenseKey), false);
    assert.notEqual(row.key_lookup, issued.licenseKey);
    assert.equal(await (async () => {
      const lookup = await pool.query(
        'SELECT id FROM licenses WHERE key_lookup=$1',
        [row.key_lookup]
      );
      return lookup.rowCount;
    })(), 1);
  });

  test('admin can reveal, copy and resend a newly issued encrypted license key', async () => {
    const email = `key-recovery-${randomUUID()}@example.test`;
    const response = await post('/v1/admin/licenses', {
      validDays: 30,
      maxDevices: 2,
      customer: { name: 'Key Recovery Customer', email, orderRef: 'ORDER-KEY-RECOVERY' }
    }, adminHeaders);
    assert.equal(response.status, 200);
    const issued = await response.json();
    assert.match(issued.licenseKey, /^GDN-/);
    assert.equal(issued.emailSent, true);

    const stored = await pool.query(
      'SELECT key_ciphertext,key_iv,key_tag,to_jsonb(l)::text AS serialized,email_delivery_status FROM licenses l WHERE id=$1',
      [issued.license.id]
    );
    assert.equal(stored.rowCount, 1);
    assert.ok(stored.rows[0].key_ciphertext && stored.rows[0].key_iv && stored.rows[0].key_tag);
    assert.equal(stored.rows[0].serialized.includes(issued.licenseKey), false);
    assert.equal(stored.rows[0].email_delivery_status, 'sent');

    const revealed = await fetch(`${baseUrl}/v1/admin/licenses/${encodeURIComponent(issued.license.id)}/key`, { headers: adminHeaders });
    assert.equal(revealed.status, 200);
    assert.deepEqual(await revealed.json(), { licenseId: issued.license.id, licenseKey: issued.licenseKey });

    const listed = await fetch(`${baseUrl}/v1/admin/licenses`, { headers: adminHeaders });
    assert.equal(listed.status, 200);
    const license = (await listed.json()).licenses.find(item => item.id === issued.license.id);
    assert.equal(license.key_available, true);
    assert.equal(license.customer_email, email);
    assert.equal(license.email_delivery_status, 'sent');

    const resent = await post(`/v1/admin/licenses/${encodeURIComponent(issued.license.id)}/email`, {}, adminHeaders);
    assert.equal(resent.status, 200);
    const resentBody = await resent.json();
    assert.equal(resentBody.emailSent, true);
    assert.equal(resentBody.recipient, email);

    const events = await pool.query(
      "SELECT event_type FROM license_events WHERE license_id=$1 AND event_type IN ('key_viewed','email_sent') ORDER BY event_type",
      [issued.license.id]
    );
    assert.deepEqual(events.rows.map(row => row.event_type), ['email_sent', 'email_sent', 'key_viewed']);
  });

  test('admin reissue atomically revokes the old license, deactivates devices and emails a replacement key', async () => {
    const email = `license-reissue-${randomUUID()}@example.test`;
    const issuedResponse = await post('/v1/admin/licenses', {
      validDays: 30,
      maxDevices: 2,
      customer: { name: 'Reissue Integration Customer', email, orderRef: 'ORDER-REISSUE' }
    }, adminHeaders);
    assert.equal(issuedResponse.status, 200);
    const issued = await issuedResponse.json();
    const oldKey = issued.licenseKey;
    const oldId = issued.license.id;
    const device = 'c'.repeat(64);

    const activation = await post('/v1/licenses/activate', {
      licenseKey: oldKey, deviceBinding: device, appVersion: 'reissue-integration-test'
    });
    assert.equal(activation.status, 200);

    const reissueResponses = await Promise.all([
      post(`/v1/admin/licenses/${encodeURIComponent(oldId)}/reissue`, {}, adminHeaders),
      post(`/v1/admin/licenses/${encodeURIComponent(oldId)}/reissue`, {}, adminHeaders)
    ]);
    assert.deepEqual(reissueResponses.map(response => response.status).sort(), [200, 409]);
    const reissueResponse = reissueResponses.find(response => response.status === 200);
    const reissued = await reissueResponse.json();
    assert.match(reissued.licenseKey, /^GDN-(?:[A-F0-9]{8}-){5}[A-F0-9]{8}$/);
    assert.notEqual(reissued.licenseKey, oldKey);
    assert.equal(reissued.emailSent, true);
    assert.equal(reissued.recipient, email);
    assert.equal(reissued.license.status, 'active');
    assert.equal(new Date(reissued.license.expires_at).getTime(), new Date(issued.license.expires_at).getTime());

    const rows = await pool.query(
      'SELECT id,status,expires_at,key_hash,key_ciphertext,email_delivery_status FROM licenses WHERE id=ANY($1::uuid[]) ORDER BY created_at',
      [[oldId, reissued.license.id]]
    );
    assert.equal(rows.rowCount, 2);
    assert.equal(rows.rows.find(row => row.id === oldId).status, 'revoked');
    assert.equal(rows.rows.find(row => row.id === reissued.license.id).status, 'active');
    assert.ok(rows.rows.find(row => row.id === reissued.license.id).key_ciphertext);
    assert.equal(rows.rows.find(row => row.id === reissued.license.id).email_delivery_status, 'sent');

    const oldActivation = await pool.query(
      'SELECT deactivated_at FROM activations WHERE license_id=$1 AND device_binding=$2',
      [oldId, device]
    );
    assert.equal(oldActivation.rowCount, 1);
    assert.ok(oldActivation.rows[0].deactivated_at);

    const events = await pool.query(
      "SELECT event_type FROM license_events WHERE license_id=ANY($1::uuid[]) AND event_type IN ('reissued','issued','email_sent') ORDER BY event_type",
      [[oldId, reissued.license.id]]
    );
    assert.ok(events.rows.some(row => row.event_type === 'reissued'));
    assert.ok(events.rows.some(row => row.event_type === 'email_sent'));
  });

  test('database pool applies bounded connection, statement and transaction timeouts', () => {
    assert.equal(apiPool.options.max, 10);
    assert.equal(apiPool.options.connectionTimeoutMillis, 5_000);
    assert.equal(apiPool.options.idleTimeoutMillis, 30_000);
    assert.equal(apiPool.options.statement_timeout, 10_000);
    assert.equal(apiPool.options.query_timeout, 12_000);
    assert.equal(apiPool.options.idle_in_transaction_session_timeout, 15_000);
  });

  test('PostgreSQL rate limits are shared across API instances and concurrent requests', async () => {
    const firstInstance = createPostgresRateLimiter(pool, { windowMs: 60_000, maxRequests: 3 });
    const secondInstance = createPostgresRateLimiter(pool, { windowMs: 60_000, maxRequests: 3 });
    const key = `shared-rate-limit-test:${randomUUID()}`;
    try {
      const decisions = await Promise.all(
        Array.from({ length: 12 }, (_, index) =>
          (index % 2 === 0 ? firstInstance : secondInstance)(key)
        )
      );
      assert.equal(decisions.filter(item => item.allowed).length, 3);
      assert.equal(decisions.filter(item => !item.allowed).length, 9);
      assert.ok(decisions.every(item => item.limit === 3));
    } finally {
      await pool.query('DELETE FROM api_rate_limit_buckets WHERE bucket_key=$1', [key]);
    }
  });

  test('stable is public while beta/dev updates require admin and APK publication verifies bytes', async () => {
    const apkBytes = Buffer.from('guardian-private-update-apk-test-fixture');
    const sha256 = createHash('sha256').update(apkBytes).digest('hex');
    const metadata = {
      channel: 'dev',
      versionCode: 876,
      versionName: '0.8.76-dev',
      sha256,
      signerSha256: 'b'.repeat(64),
      sizeBytes: apkBytes.length,
      minSupportedVersionCode: 1,
      releaseNotes: 'private development test'
    };
    const originalFetch = globalThis.fetch;
    globalThis.fetch = async (input, init = {}) => {
      const target = new URL(typeof input === 'string' ? input : input.url);
      if (target.host === 'storage.integration.example') {
        assert.equal(init.method, undefined);
        return new Response(apkBytes, {
          status: 200,
          headers: { 'content-length': String(apkBytes.length) }
        });
      }
      return originalFetch(input, init);
    };
    try {
      for (const track of ['FREE', 'PAID']) {
        const trackMetadata = { ...metadata, track };
        const upload = await post('/v1/admin/updates/upload-url', trackMetadata, adminHeaders);
        assert.equal(upload.status, 200);
        const uploadInfo = await upload.json();
        assert.equal(uploadInfo.method, 'PUT');
        assert.equal(new URL(uploadInfo.uploadUrl).searchParams.get('X-Amz-Expires'), '600');
        assert.match(uploadInfo.objectKey, new RegExp('^android/dev/' + track.toLowerCase() + '/876-[a-f0-9]{64}\\.apk$'));

        const published = await post('/v1/admin/updates/publish', {
          ...trackMetadata, objectKey: uploadInfo.objectKey
        }, adminHeaders);
        assert.equal(published.status, 200);
        const publishedUpdate = (await published.json()).update;
        assert.equal(publishedUpdate.versionCode, 876);
        assert.equal(publishedUpdate.track, track);
      }

      const publicStable = await fetch(`${baseUrl}/v1/updates/stable`);
      assert.equal(publicStable.status, 200);
      assert.deepEqual(await publicStable.json(), { update: null });

      const privateWithoutToken = await fetch(`${baseUrl}/v1/updates/dev`);
      assert.equal(privateWithoutToken.status, 401);

      const betaMetadata = {
        ...metadata,
        channel: 'beta',
        track: 'FREE',
        versionName: '0.8.76-beta',
        releaseNotes: 'beta public approval test'
      };
      const betaUpload = await post('/v1/admin/updates/upload-url', betaMetadata, adminHeaders);
      assert.equal(betaUpload.status, 200);
      const betaUploadInfo = await betaUpload.json();
      const betaPublishPrivate = await post('/v1/admin/updates/publish', {
        ...betaMetadata, objectKey: betaUploadInfo.objectKey, publicToUsers: false
      }, adminHeaders);
      assert.equal(betaPublishPrivate.status, 200);
      const hiddenBeta = await fetch(`${baseUrl}/v1/updates/beta?track=FREE`);
      assert.equal(hiddenBeta.status, 200);
      assert.deepEqual(await hiddenBeta.json(), { update: null });

      const betaPublishPublic = await post('/v1/admin/updates/publish', {
        ...betaMetadata, objectKey: betaUploadInfo.objectKey, publicToUsers: true
      }, adminHeaders);
      assert.equal(betaPublishPublic.status, 200);
      const visibleBeta = await fetch(`${baseUrl}/v1/updates/beta?track=FREE`);
      assert.equal(visibleBeta.status, 200);
      assert.equal((await visibleBeta.json()).update.versionName, '0.8.76-beta');

      const paidStableWithoutEntitlement = await fetch(`${baseUrl}/v1/updates/stable?track=PAID`);
      assert.equal(paidStableWithoutEntitlement.status, 401);

      const paidStableMetadata = {
        ...metadata,
        channel: 'stable',
        track: 'PAID',
        versionName: '0.8.76',
        releaseNotes: 'paid stable entitlement test'
      };
      const paidUpload = await post('/v1/admin/updates/upload-url', paidStableMetadata, adminHeaders);
      assert.equal(paidUpload.status, 200);
      const paidUploadInfo = await paidUpload.json();
      const paidPublished = await post('/v1/admin/updates/publish', {
        ...paidStableMetadata, objectKey: paidUploadInfo.objectKey
      }, adminHeaders);
      assert.equal(paidPublished.status, 200);

      const issuedForUpdate = await issue(1);
      const deviceBinding = '2'.repeat(64);
      const activated = await post('/v1/licenses/activate', {
        licenseKey: issuedForUpdate.licenseKey,
        deviceBinding,
        appVersion: '0.8.76'
      });
      assert.equal(activated.status, 200);
      const entitlement = await activated.json();
      const entitledStable = await fetch(`${baseUrl}/v1/updates/stable?track=PAID`, {
        headers: {
          'x-guardian-entitlement-payload': Buffer.from(entitlement.payload, 'utf8').toString('base64'),
          'x-guardian-entitlement-signature': entitlement.signature
        }
      });
      assert.equal(entitledStable.status, 200);
      assert.equal((await entitledStable.json()).update.versionName, '0.8.76');

      // NULL expiry is a valid lifetime entitlement; only its signed device token expires.
      const lifetimeIssueResponse = await post('/v1/admin/licenses', {
        planCode: 'lifetime', validDays: 0, maxDevices: 1
      }, adminHeaders);
      assert.equal(lifetimeIssueResponse.status, 200);
      const lifetimeLicense = await lifetimeIssueResponse.json();
      assert.equal(lifetimeLicense.license.expires_at, null);
      const lifetimeDevice = 'f'.repeat(64);
      const lifetimeActivation = await post('/v1/licenses/activate', {
        licenseKey: lifetimeLicense.licenseKey, deviceBinding: lifetimeDevice, appVersion: 'lifetime-entitlement'
      });
      assert.equal(lifetimeActivation.status, 200);
      const lifetimeToken = await lifetimeActivation.json();
      assertSignedToken(lifetimeToken, null);
      assert.match(lifetimeToken.payload, /^licenseExpiresAt=\d+$/m);
      const lifetimeStatus = await post('/v1/licenses/status', {
        deviceBinding: lifetimeDevice, licenseRef: lifetimeToken.licenseRef
      });
      const lifetimeStatusBody = await lifetimeStatus.json();
      assert.equal(lifetimeStatusBody.status, 'active');
      assert.equal(lifetimeStatusBody.expiresAt, null);
      const lifetimeRefresh = await post('/v1/licenses/refresh', {
        deviceBinding: lifetimeDevice, licenseRef: lifetimeToken.licenseRef
      });
      assert.equal(lifetimeRefresh.status, 200);
      const lifetimeRefreshedToken = await lifetimeRefresh.json();
      assertSignedToken(lifetimeRefreshedToken, null);
      const lifetimePaidUpdate = await fetch(`${baseUrl}/v1/updates/stable?track=PAID`, {
        headers: {
          'x-guardian-entitlement-payload': Buffer.from(lifetimeRefreshedToken.payload, 'utf8').toString('base64'),
          'x-guardian-entitlement-signature': lifetimeRefreshedToken.signature
        }
      });
      assert.equal(lifetimePaidUpdate.status, 200);
      assert.equal((await lifetimePaidUpdate.json()).update.versionName, '0.8.76');

      await pool.query(
        "UPDATE licenses SET expires_at=now()-interval '1 second' WHERE license_ref=$1",
        [entitlement.licenseRef]
      );
      const expiredPaidUpdate = await fetch(`${baseUrl}/v1/updates/stable?track=PAID`, {
        headers: {
          'x-guardian-entitlement-payload': Buffer.from(entitlement.payload, 'utf8').toString('base64'),
          'x-guardian-entitlement-signature': entitlement.signature
        }
      });
      assert.equal(expiredPaidUpdate.status, 403);

      const revokedLicense = await issue(1);
      const revokedDevice = 'c'.repeat(64);
      const revokedActivation = await post('/v1/licenses/activate', {
        licenseKey: revokedLicense.licenseKey, deviceBinding: revokedDevice, appVersion: 'revoked-paid-update'
      });
      assert.equal(revokedActivation.status, 200);
      const revokedEntitlement = await revokedActivation.json();
      await pool.query("UPDATE licenses SET status='revoked' WHERE id=$1", [revokedLicense.license.id]);
      const revokedPaidUpdate = await fetch(`${baseUrl}/v1/updates/stable?track=PAID`, {
        headers: {
          'x-guardian-entitlement-payload': Buffer.from(revokedEntitlement.payload, 'utf8').toString('base64'),
          'x-guardian-entitlement-signature': revokedEntitlement.signature
        }
      });
      assert.equal(revokedPaidUpdate.status, 403);

      const deviceBoundLicense = await issue(1);
      const registeredDevice = 'd'.repeat(64);
      const wrongDevice = 'e'.repeat(64);
      const deviceActivation = await post('/v1/licenses/activate', {
        licenseKey: deviceBoundLicense.licenseKey, deviceBinding: registeredDevice, appVersion: 'wrong-device-paid-update'
      });
      assert.equal(deviceActivation.status, 200);
      const deviceEntitlement = await deviceActivation.json();
      const wrongDevicePayload = deviceEntitlement.payload.replace(
        `deviceBinding=${registeredDevice}`,
        `deviceBinding=${wrongDevice}`
      );
      const wrongDeviceSignature = sign('RSA-SHA256', Buffer.from(wrongDevicePayload, 'utf8'), privateKey).toString('base64');
      const wrongDevicePaidUpdate = await fetch(`${baseUrl}/v1/updates/stable?track=PAID`, {
        headers: {
          'x-guardian-entitlement-payload': Buffer.from(wrongDevicePayload, 'utf8').toString('base64'),
          'x-guardian-entitlement-signature': wrongDeviceSignature
        }
      });
      assert.equal(wrongDevicePaidUpdate.status, 403);

      for (const track of ['FREE', 'PAID']) {
        const listed = await fetch(`${baseUrl}/v1/admin/updates?channel=dev&track=${track}`, { headers: adminHeaders });
        assert.equal(listed.status, 200);
        const listedUpdates = (await listed.json()).updates;
        assert.ok(listedUpdates.length > 0);
        assert.ok(listedUpdates.every(item => item.track === track));

        const privateWithToken = await fetch(`${baseUrl}/v1/updates/dev?track=${track}`, { headers: adminHeaders });
        assert.equal(privateWithToken.status, 200);
        const privateUpdate = (await privateWithToken.json()).update;
        assert.equal(privateUpdate.versionCode, 876);
        assert.equal(privateUpdate.track, track);
        assert.equal(new URL(privateUpdate.apkUrl).searchParams.get('X-Amz-Expires'), '300');
      }
    } finally {
      globalThis.fetch = originalFetch;
    }
  });

  test('readiness endpoint requires a reachable database and valid RSA signer', async () => {
    const response = await fetch(`${baseUrl}/ready`);
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), { ok: true, service: 'guardian-license-api', database: 'ready', signer: 'ready' });
  });

  after(async () => {
    await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
    await new Promise((resolve, reject) => smtpServer.close(error => error ? reject(error) : resolve()));
    await apiPool.end();
    await pool.end();
  });

  test('admin routes reject requests without a valid bearer token', async () => {
    const response = await fetch(`${baseUrl}/v1/admin/licenses`);
    assert.equal(response.status, 401);
  });

  test('customer directory never discloses customer PII without admin authentication', async () => {
    const response = await fetch(`${baseUrl}/v1/admin/customers`);
    assert.equal(response.status, 401);
    assert.deepEqual(await response.json(), { error: '관리자 인증에 실패했습니다.' });
  });

  test('admin routes require the Bearer authorization scheme', async () => {
    const bare = await post('/v1/admin/licenses/not-a-uuid/revoke', {}, {
      authorization: process.env.GUARDIAN_ADMIN_TOKEN
    });
    assert.equal(bare.status, 401);
    const malformed = await post('/v1/admin/licenses/not-a-uuid/revoke', {}, adminHeaders);
    assert.equal(malformed.status, 400);
  });

  test('admin customer directory stores and searches validated customer details', async () => {
    const email = `customer-${randomUUID()}@example.test`;
    const response = await post('/v1/admin/licenses', {
      validDays: 30,
      maxDevices: 2,
      customer: { name: 'Integration Customer', email, orderRef: 'ORDER-TEST-001' }
    }, adminHeaders);
    assert.equal(response.status, 200);
    const issued = await response.json();
    assert.match(issued.licenseKey, /^GDN-/);
    const listed = await fetch(`${baseUrl}/v1/admin/customers?q=${encodeURIComponent(email)}`, { headers: adminHeaders });
    assert.equal(listed.status, 200);
    const data = await listed.json();
    assert.equal(data.customers.length, 1);
    assert.equal(data.customers[0].name, 'Integration Customer');
    assert.equal(data.customers[0].email, email);
    assert.equal(data.customers[0].license_count, 1);
    assert.equal(data.customers[0].active_licenses, 1);
    const linked = await pool.query('SELECT customer_id,order_ref FROM licenses WHERE id=$1', [issued.license.id]);
    assert.ok(linked.rows[0].customer_id);
    assert.equal(linked.rows[0].order_ref, 'ORDER-TEST-001');
  });

  test('repeat issuance for the same email reuses one customer and preserves per-license order references', async () => {
    const email = `shared-customer-${randomUUID()}@example.test`;
    const first = await post('/v1/admin/licenses', {
      planCode: 'annual_365d',
      validDays: 365,
      maxDevices: 1,
      customer: { name: 'First Customer Name', email, orderRef: 'ORDER-FIRST' }
    }, adminHeaders);
    assert.equal(first.status, 200);
    const firstIssued = await first.json();

    const second = await post('/v1/admin/licenses', {
      planCode: 'monthly_30d',
      validDays: 30,
      maxDevices: 2,
      customer: { name: 'Updated Customer Name', email: email.toUpperCase(), orderRef: 'ORDER-SECOND' }
    }, adminHeaders);
    assert.equal(second.status, 200);
    const secondIssued = await second.json();

    const linked = await pool.query(
      'SELECT id,customer_id,order_ref,max_devices FROM licenses WHERE id = ANY($1::uuid[]) ORDER BY order_ref',
      [[firstIssued.license.id, secondIssued.license.id]]
    );
    assert.equal(linked.rowCount, 2);
    assert.ok(linked.rows[0].customer_id);
    assert.equal(linked.rows[0].customer_id, linked.rows[1].customer_id);
    assert.deepEqual(linked.rows.map(row => row.order_ref), ['ORDER-FIRST', 'ORDER-SECOND']);
    assert.deepEqual(linked.rows.map(row => row.max_devices), [1, 2]);

    const directory = await fetch(
      `${baseUrl}/v1/admin/customers?q=${encodeURIComponent(email)}`,
      { headers: adminHeaders }
    );
    assert.equal(directory.status, 200);
    const customers = (await directory.json()).customers;
    assert.equal(customers.length, 1);
    assert.equal(customers[0].name, 'Updated Customer Name');
    assert.equal(customers[0].email, email);
    assert.equal(customers[0].license_count, 2);
    assert.equal(customers[0].active_licenses, 2);

    const audit = await pool.query(
      'SELECT metadata::text AS metadata FROM license_events WHERE license_id = ANY($1::uuid[]) AND event_type = $2',
      [[firstIssued.license.id, secondIssued.license.id], 'issued']
    );
    assert.equal(audit.rowCount, 2);
    for (const row of audit.rows) {
      assert.match(row.metadata, /"customerLinked"\s*:\s*true/);
      assert.doesNotMatch(row.metadata, /First Customer Name|Updated Customer Name|shared-customer-|ORDER-FIRST|ORDER-SECOND/);
    }
  });

  test('named plan presets reject duration mismatches and unknown plan codes', async () => {
    const mismatch = await post('/v1/admin/licenses', {
      planCode: 'annual_365d',
      validDays: 30,
      maxDevices: 1
    }, adminHeaders);
    assert.equal(mismatch.status, 400);

    const unknown = await post('/v1/admin/licenses', {
      planCode: 'lifetime_unlimited',
      validDays: 365,
      maxDevices: 1
    }, adminHeaders);
    assert.equal(unknown.status, 400);

    const valid = await post('/v1/admin/licenses', {
      planCode: 'quarterly_90d',
      validDays: 90,
      maxDevices: 3
    }, adminHeaders);
    assert.equal(valid.status, 200);
    const issued = await valid.json();
    assert.equal(issued.license.max_devices, 3);
  });

  test('customer issuance rejects malformed email and overlong fields', async () => {
    const invalidEmail = await post('/v1/admin/licenses', {
      validDays: 30, maxDevices: 1, customer: { name: 'Test', email: 'not-an-email' }
    }, adminHeaders);
    assert.equal(invalidEmail.status, 400);
    const invalidName = await post('/v1/admin/licenses', {
      validDays: 30, maxDevices: 1, customer: { name: 'x'.repeat(121), email: 'valid@example.test' }
    }, adminHeaders);
    assert.equal(invalidName.status, 400);
  });

  test('activation issues a valid signed entitlement and is idempotent per device', async () => {
    const created = await issue(1);
    assert.match(created.licenseKey, /^GDN-(?:[A-F0-9]{8}-){5}[A-F0-9]{8}$/);
    const device = 'a'.repeat(64);
    const activate = () => post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding: device, appVersion: 'integration-test'
    });
    const first = await activate();
    assert.equal(first.status, 200);
    const firstToken = await first.json();
    assert.equal(firstToken.licenseStatus, 'pro');
    assertSignedToken(firstToken);

    const second = await activate();
    assert.equal(second.status, 200);
    assertSignedToken(await second.json());
    const count = await pool.query('SELECT count(*)::int AS n FROM activations WHERE license_id=$1 AND deactivated_at IS NULL', [created.license.id]);
    assert.equal(count.rows[0].n, 1);

    const overflow = await post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding: 'b'.repeat(64), appVersion: 'second-device'
    });
    assert.equal(overflow.status, 409);
  });

  test('annual activation and refresh preserve the full calendar license expiry separately from the 24-hour token', async () => {
    const response = await post('/v1/admin/licenses', {
      planCode: 'annual_365d', validDays: 365, maxDevices: 1
    }, adminHeaders);
    assert.equal(response.status, 200);
    const issued = await response.json();
    assert.ok(issued.license.expires_at, 'annual license must have a calendar expiry');

    const deviceBinding = 'd'.repeat(64);
    const activate = await post('/v1/licenses/activate', {
      licenseKey: issued.licenseKey, deviceBinding, appVersion: 'annual-expiry-regression'
    });
    assert.equal(activate.status, 200);
    const activated = await activate.json();
    assertSignedToken(activated, issued.license.expires_at);
    assert.ok(activated.expiresIn <= 24 * 60 * 60);
    const calendarExpiry = Number(/^licenseExpiresAt=(\\d+)$/m.exec(activated.payload)?.[1]);
    const tokenExpiry = Number(/^expiresAt=(\\d+)$/m.exec(activated.payload)?.[1]);
    assert.ok(calendarExpiry - tokenExpiry > 360 * 24 * 60 * 60,
      'annual calendar expiry must not be mistaken for the short refresh-token expiry');

    const refresh = await post('/v1/licenses/refresh', {
      deviceBinding, licenseRef: issued.license.license_ref
    });
    assert.equal(refresh.status, 200);
    assertSignedToken(await refresh.json(), issued.license.expires_at);
  });

  test('status, refresh and deactivation are scoped to the activated device and license', async () => {
    const rows = await pool.query(
      'SELECT l.license_ref FROM licenses l JOIN activations a ON a.license_id=l.id WHERE a.device_binding=$1 AND a.deactivated_at IS NULL LIMIT 1',
      ['a'.repeat(64)]
    );
    const licenseRef = rows.rows[0].license_ref;
    const status = await post('/v1/licenses/status', { deviceBinding: 'a'.repeat(64), licenseRef });
    assert.equal(status.status, 200);
    assert.equal((await status.json()).status, 'active');

    const refresh = await post('/v1/licenses/refresh', { deviceBinding: 'a'.repeat(64), licenseRef });
    assert.equal(refresh.status, 200);
    assertSignedToken(await refresh.json());

    const wrongDevice = await post('/v1/licenses/refresh', { deviceBinding: 'c'.repeat(64), licenseRef });
    assert.equal(wrongDevice.status, 403);

    const deactivate = await post('/v1/licenses/deactivate', { deviceBinding: 'a'.repeat(64), licenseRef });
    assert.equal(deactivate.status, 200);
    assert.equal((await deactivate.json()).deactivated, 1);
    const deactivationEvent = await pool.query(
      "SELECT count(*)::int AS n FROM license_events WHERE event_type='deactivated' AND license_id=(SELECT id FROM licenses WHERE license_ref=$1)",
      [licenseRef]
    );
    assert.equal(deactivationEvent.rows[0].n, 1);

    const afterDeactivate = await post('/v1/licenses/status', { deviceBinding: 'a'.repeat(64), licenseRef });
    assert.equal((await afterDeactivate.json()).status, 'free');
    const refreshAfterDeactivate = await post('/v1/licenses/refresh', { deviceBinding: 'a'.repeat(64), licenseRef });
    assert.equal(refreshAfterDeactivate.status, 403);
  });


  test('a refresh waiting behind deactivation cannot issue a token for a released device slot', async () => {
    const created = await issue(1);
    const device = '8'.repeat(64);
    const activation = await post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding: device, appVersion: 'refresh-deactivation-race'
    });
    assert.equal(activation.status, 200);

    const lockClient = await pool.connect();
    let pendingRefresh;
    try {
      await lockClient.query('BEGIN');
      await lockClient.query(
        'SELECT id FROM activations WHERE license_id=$1 AND device_binding=$2 FOR UPDATE',
        [created.license.id, device]
      );

      pendingRefresh = post('/v1/licenses/refresh', {
        deviceBinding: device, licenseRef: created.license.license_ref
      });

      // Start the refresh while the deactivation transaction owns the
      // activation row lock. Give the HTTP request a short opportunity to
      // enter the API before releasing the lock; correctness is asserted by
      // the response and final database state below, not pg_stat_activity
      // polling (which is timing-sensitive on shared CI runners).
      await new Promise(resolve => setTimeout(resolve, 150));

      await lockClient.query(
        'UPDATE activations SET deactivated_at=now() WHERE license_id=$1 AND device_binding=$2',
        [created.license.id, device]
      );
      await lockClient.query('COMMIT');

      const response = await pendingRefresh;
      assert.equal(response.status, 403);
      const remaining = await pool.query(
        'SELECT count(*)::int AS n FROM activations WHERE license_id=$1 AND device_binding=$2 AND deactivated_at IS NULL',
        [created.license.id, device]
      );
      assert.equal(remaining.rows[0].n, 0);
    } catch (error) {
      await lockClient.query('ROLLBACK').catch(() => {});
      throw error;
    } finally {
      lockClient.release();
    }
  });

  test('concurrent activations cannot exceed the license device limit', async () => {
    const created = await issue(1);
    const activate = deviceBinding => post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding, appVersion: 'concurrency-test'
    });
    const responses = await Promise.all([activate('e'.repeat(64)), activate('f'.repeat(64))]);
    assert.deepEqual(responses.map(response => response.status).sort(), [200, 409]);
    const count = await pool.query(
      'SELECT count(*)::int AS n FROM activations WHERE license_id=$1 AND deactivated_at IS NULL',
      [created.license.id]
    );
    assert.equal(count.rows[0].n, 1);
  });

  test('revocation disables all device activations and is visible in audit history', async () => {
    const created = await issue(2);
    const device = 'd'.repeat(64);
    const activation = await post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding: device, appVersion: 'integration-test'
    });
    assert.equal(activation.status, 200);

    const revoke = await post(
      `/v1/admin/licenses/${encodeURIComponent(created.license.id)}/revoke`,
      {},
      adminHeaders
    );
    assert.equal(revoke.status, 200);
    assert.equal((await revoke.json()).revoked, true);

    const denied = await post('/v1/licenses/refresh', {
      deviceBinding: device, licenseRef: created.license.license_ref
    });
    assert.equal(denied.status, 403);

    const audit = await fetch(`${baseUrl}/v1/admin/events`, { headers: adminHeaders });
    assert.equal(audit.status, 200);
    const events = (await audit.json()).events;
    assert.ok(events.some(event => event.event_type === 'issued' && event.license_ref === created.license.license_ref));
    assert.ok(events.some(event => event.event_type === 'activated' && event.license_ref === created.license.license_ref));
    assert.ok(events.some(event => event.event_type === 'revoked' && event.license_ref === created.license.license_ref));
  });

  test('expired licenses cannot refresh Pro but can still release their device activation', async () => {
    const created = await issue(1);
    const device = '7'.repeat(64);
    const activation = await post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding: device, appVersion: 'expired-license-deactivate'
    });
    assert.equal(activation.status, 200);

    await pool.query(
      "UPDATE licenses SET expires_at=now()-interval '1 second' WHERE id=$1",
      [created.license.id]
    );

    const status = await post('/v1/licenses/status', {
      deviceBinding: device, licenseRef: created.license.license_ref
    });
    assert.equal(status.status, 200);
    assert.equal((await status.json()).status, 'free');

    const refresh = await post('/v1/licenses/refresh', {
      deviceBinding: device, licenseRef: created.license.license_ref
    });
    assert.equal(refresh.status, 403);

    const deactivate = await post('/v1/licenses/deactivate', {
      deviceBinding: device, licenseRef: created.license.license_ref
    });
    assert.equal(deactivate.status, 200);
    assert.equal((await deactivate.json()).deactivated, 1);

    const active = await pool.query(
      'SELECT count(*)::int AS n FROM activations WHERE license_id=$1 AND deactivated_at IS NULL',
      [created.license.id]
    );
    assert.equal(active.rows[0].n, 0);
  });

  test('admin can inspect activations and release one device without revoking the license', async () => {
    const created = await issue(2);
    const firstDevice = 'c'.repeat(64);
    const secondDevice = 'd'.repeat(64);
    for (const [deviceBinding, appVersion] of [
      [firstDevice, 'pixel-test'],
      [secondDevice, 'tablet-test']
    ]) {
      const response = await post('/v1/licenses/activate', {
        licenseKey: created.licenseKey, deviceBinding, appVersion
      });
      assert.equal(response.status, 200);
    }

    const path = `/v1/admin/licenses/${encodeURIComponent(created.license.id)}/activations`;
    const unauthorized = await fetch(`${baseUrl}${path}`);
    assert.equal(unauthorized.status, 401);

    const listing = await fetch(`${baseUrl}${path}`, { headers: adminHeaders });
    assert.equal(listing.status, 200);
    const activations = (await listing.json()).activations;
    assert.equal(activations.length, 2);
    const first = activations.find(item => item.device_hint === firstDevice.slice(-8));
    assert.ok(first);
    assert.equal(first.app_version, 'pixel-test');

    const invalidId = await post(
      `/v1/admin/licenses/${encodeURIComponent(created.license.id)}/activations/not-a-uuid/deactivate`,
      {},
      adminHeaders
    );
    assert.equal(invalidId.status, 400);

    const released = await post(
      `${path}/${encodeURIComponent(first.id)}/deactivate`,
      {},
      adminHeaders
    );
    assert.equal(released.status, 200);
    assert.deepEqual(await released.json(), { deactivated: true });

    const firstRefresh = await post('/v1/licenses/refresh', {
      deviceBinding: firstDevice, licenseRef: created.license.license_ref
    });
    assert.equal(firstRefresh.status, 403);
    const secondRefresh = await post('/v1/licenses/refresh', {
      deviceBinding: secondDevice, licenseRef: created.license.license_ref
    });
    assert.equal(secondRefresh.status, 200);
    assertSignedToken(await secondRefresh.json());

    const audit = await fetch(`${baseUrl}/v1/admin/events`, { headers: adminHeaders });
    assert.equal(audit.status, 200);
    const events = (await audit.json()).events;
    assert.ok(events.some(event =>
      event.event_type === 'admin_device_deactivated' &&
      event.license_ref === created.license.license_ref &&
      event.metadata.deviceHint === firstDevice.slice(-8)
    ));

    const repeated = await post(
      `${path}/${encodeURIComponent(first.id)}/deactivate`,
      {},
      adminHeaders
    );
    assert.equal(repeated.status, 409);
  });

  test('FREE or PAID is derived only from the device license state, not a product permission flag', async () => {
    const created = await issue(1);
    const device = '9'.repeat(64);
    const activation = await post('/v1/licenses/activate', {
      licenseKey: created.licenseKey, deviceBinding: device, appVersion: 'license-state-test'
    });
    assert.equal(activation.status, 200);
    const licenseRef = created.license.license_ref;

    const registered = await post('/v1/licenses/status', { deviceBinding: device, licenseRef });
    assert.equal(registered.status, 200);
    assert.equal((await registered.json()).status, 'active');
    const refresh = await post('/v1/licenses/refresh', { deviceBinding: device, licenseRef });
    assert.equal(refresh.status, 200);
    assertSignedToken(await refresh.json());

    const unregistered = await post('/v1/licenses/status', {
      deviceBinding: device, licenseRef: '00000000-0000-4000-8000-000000000000'
    });
    assert.equal(unregistered.status, 200);
    assert.equal((await unregistered.json()).status, 'free');
  });


  test('existing license databases can apply migrations 002 through 014 repeatedly', async () => {
    await pool.query('DROP TABLE IF EXISTS license_applications; DROP TABLE IF EXISTS guardian_admin_sessions; DROP TABLE IF EXISTS guardian_admin_auth_challenges; DROP TABLE IF EXISTS guardian_update_manifests; DROP TABLE IF EXISTS support_tickets; DROP TABLE IF EXISTS api_rate_limit_buckets;');
    // Simulate a pre-014 production schema so the upgrade proves it removes the old global switch.
    await pool.query('ALTER TABLE products ADD COLUMN IF NOT EXISTS active boolean NOT NULL DEFAULT true');
    for (const migrationPath of [
      new URL('../migrations/002_shared_rate_limit_buckets.sql', import.meta.url),
      new URL('../migrations/003_support_tickets.sql', import.meta.url),
      new URL('../migrations/004_customers.sql', import.meta.url),
      new URL('../migrations/005_shared_guardian_product.sql', import.meta.url),
      new URL('../migrations/006_private_update_channels.sql', import.meta.url),
      new URL('../migrations/007_admin_email_otp_sessions.sql', import.meta.url),
      new URL('../migrations/009_license_applications.sql', import.meta.url),
      new URL('../migrations/014_remove_product_permission_flag.sql', import.meta.url)
    ]) {
      const sql = readFileSync(migrationPath, 'utf8');
      await pool.query(sql);
      await pool.query(sql);
    }
    const tables = await pool.query(
      "SELECT to_regclass('public.api_rate_limit_buckets') AS rate_limits, to_regclass('public.support_tickets') AS support_tickets, to_regclass('public.customers') AS customers, to_regclass('public.guardian_update_manifests') AS update_manifests, to_regclass('public.guardian_admin_auth_challenges') AS admin_challenges, to_regclass('public.guardian_admin_sessions') AS admin_sessions, to_regclass('public.license_applications') AS license_applications, (SELECT code FROM products WHERE code='guardian-pro' LIMIT 1) AS shared_product, (SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND table_name='products' AND column_name='active') AS product_permission_columns"
    );
    assert.equal(tables.rows[0].rate_limits, 'api_rate_limit_buckets');
    assert.equal(tables.rows[0].support_tickets, 'support_tickets');
    assert.equal(tables.rows[0].customers, 'customers');
    assert.equal(tables.rows[0].update_manifests, 'guardian_update_manifests');
    assert.equal(tables.rows[0].admin_challenges, 'guardian_admin_auth_challenges');
    assert.equal(tables.rows[0].admin_sessions, 'guardian_admin_sessions');
    assert.equal(tables.rows[0].license_applications, 'license_applications');
    assert.equal(tables.rows[0].shared_product, 'guardian-pro');
    assert.equal(Number(tables.rows[0].product_permission_columns), 0);
  });

  test('admin license issuance enforces plan duration and records the selected plan', async () => {
    const valid = await post('/v1/admin/licenses', {
      planCode: 'monthly_30d', validDays: 30, maxDevices: 2
    }, adminHeaders);
    assert.equal(valid.status, 200);
    const issued = await valid.json();
    assert.match(issued.licenseKey, /^GDN-(?:[A-F0-9]{8}-){5}[A-F0-9]{8}$/);
    const event = await pool.query(
      `SELECT metadata FROM license_events WHERE license_id=$1 AND event_type='issued'`,
      [issued.license.id]
    );
    assert.equal(event.rowCount, 1);
    assert.equal(event.rows[0].metadata.planCode, 'monthly_30d');
    assert.equal(event.rows[0].metadata.days, 30);

    const mismatch = await post('/v1/admin/licenses', {
      planCode: 'monthly_30d', validDays: 31, maxDevices: 2
    }, adminHeaders);
    assert.equal(mismatch.status, 400);
    assert.match((await mismatch.json()).error, /기간 설정/);
  });


  test('PRO license application requires a customer request and admin approval before activation', async () => {
    const submitted = await post('/v1/licenses/applications', {
      name: '승인 테스트 고객', email: 'pro-application@example.com',
      orderRef: 'ORDER-QA-001', note: 'PRO 신청 통합 테스트'
    });
    assert.equal(submitted.status, 200);
    const receipt = await submitted.json();
    assert.match(receipt.application.request_ref, /^[0-9a-f-]{36}$/i);
    assert.equal(receipt.application.status, 'pending');
    assert.equal(typeof receipt.accessToken, 'string');
    assert.ok(receipt.accessToken.length >= 40);

    const stored = await pool.query(
      'SELECT id,access_token_hash,status,license_id FROM license_applications WHERE request_ref=$1',
      [receipt.application.request_ref]
    );
    assert.equal(stored.rowCount, 1);
    assert.equal(stored.rows[0].status, 'pending');
    assert.equal(stored.rows[0].license_id, null);
    assert.notEqual(stored.rows[0].access_token_hash, receipt.accessToken);
    assert.equal(stored.rows[0].access_token_hash.length, 64);

    const wrongLookup = await post('/v1/licenses/applications/status', {
      requestRef: receipt.application.request_ref, accessToken: 'z'.repeat(43)
    });
    assert.equal(wrongLookup.status, 404);
    const pending = await post('/v1/licenses/applications/status', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken
    });
    assert.equal(pending.status, 200);
    assert.equal((await pending.json()).application.status, 'pending');

    const unauthenticated = await fetch(`${baseUrl}/v1/admin/licenses/applications`);
    assert.equal(unauthenticated.status, 401);
    const inbox = await fetch(`${baseUrl}/v1/admin/licenses/applications`, { headers: adminHeaders });
    assert.equal(inbox.status, 200);
    const item = (await inbox.json()).applications.find(row => row.request_ref === receipt.application.request_ref);
    assert.ok(item);
    assert.equal(item.status, 'pending');
    assert.equal(Object.hasOwn(item, 'access_token_hash'), false);

    const approved = await post(`/v1/admin/licenses/applications/${item.id}/approve`, {
      planCode: 'annual_365d', maxDevices: 1, adminNote: 'QA 승인'
    }, adminHeaders);
    assert.equal(approved.status, 200);
    const approval = await approved.json();
    assert.equal(approval.application.status, 'approved');
    assert.equal(approval.application.deliveryStatus, 'available');

    const afterApproval = await post('/v1/licenses/applications/status', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken
    });
    assert.equal(afterApproval.status, 200);
    const applicationStatus = await afterApproval.json();
    assert.equal(applicationStatus.application.status, 'approved');
    assert.equal(applicationStatus.application.delivery_status, 'available');
    assert.match(applicationStatus.licenseKey, /^GDN-(?:[A-F0-9]{8}-){5}[A-F0-9]{8}$/);
    const encryptedKey = await pool.query(
      'SELECT license_key_ciphertext,license_key_iv,license_key_tag FROM license_applications WHERE id=$1',
      [item.id]
    );
    assert.equal(encryptedKey.rowCount, 1);
    assert.notEqual(encryptedKey.rows[0].license_key_ciphertext, applicationStatus.licenseKey);
    assert.ok(encryptedKey.rows[0].license_key_iv);
    assert.ok(encryptedKey.rows[0].license_key_tag);

    const duplicateApproval = await post(`/v1/admin/licenses/applications/${item.id}/approve`, {
      planCode: 'annual_365d', maxDevices: 1
    }, adminHeaders);
    assert.equal(duplicateApproval.status, 409);

    const activation = await post('/v1/licenses/activate', {
      licenseKey: applicationStatus.licenseKey, deviceBinding: 'd'.repeat(64), appVersion: 'application-approval-test'
    });
    assert.equal(activation.status, 200);
    assertSignedToken(await activation.json(), approval.license.expires_at);
    // Replaying the same activation is safe and returns a fresh signed token
    // while the application receipt has not acknowledged successful storage.
    const retryActivation = await post('/v1/licenses/activate', {
      licenseKey: applicationStatus.licenseKey, deviceBinding: 'd'.repeat(64), appVersion: 'application-approval-retry'
    });
    assert.equal(retryActivation.status, 200);
    assertSignedToken(await retryActivation.json(), approval.license.expires_at);

    // Activation may commit while its HTTP response is lost. Keep the key
    // recoverable until the app confirms its signed entitlement was persisted.
    const afterActivation = await post('/v1/licenses/applications/status', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken
    });
    const activatedApplication = await afterActivation.json();
    assert.equal(activatedApplication.application.delivery_status, 'available');
    assert.equal(activatedApplication.licenseKey, applicationStatus.licenseKey);
    const stillEncrypted = await pool.query(
      'SELECT license_key_ciphertext,license_key_iv,license_key_tag FROM license_applications WHERE id=$1',
      [item.id]
    );
    assert.ok(stillEncrypted.rows[0].license_key_ciphertext);
    const badAcknowledgement = await post('/v1/licenses/applications/acknowledge', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken,
      licenseRef: approval.license.license_ref, deviceBinding: 'e'.repeat(64)
    });
    assert.equal(badAcknowledgement.status, 404);
    const acknowledged = await post('/v1/licenses/applications/acknowledge', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken,
      licenseRef: approval.license.license_ref, deviceBinding: 'd'.repeat(64)
    });
    assert.equal(acknowledged.status, 200);
    assert.equal((await acknowledged.json()).deliveryStatus, 'delivered');
    const repeatedAcknowledgement = await post('/v1/licenses/applications/acknowledge', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken,
      licenseRef: approval.license.license_ref, deviceBinding: 'd'.repeat(64)
    });
    assert.equal(repeatedAcknowledgement.status, 200);
    assert.equal((await repeatedAcknowledgement.json()).acknowledged, true);
    const afterAcknowledgement = await post('/v1/licenses/applications/status', {
      requestRef: receipt.application.request_ref, accessToken: receipt.accessToken
    });
    const deliveredApplication = await afterAcknowledgement.json();
    assert.equal(deliveredApplication.application.delivery_status, 'delivered');
    assert.equal(Object.hasOwn(deliveredApplication, 'licenseKey'), false);
    const clearedKey = await pool.query(
      'SELECT license_key_ciphertext,license_key_iv,license_key_tag FROM license_applications WHERE id=$1',
      [item.id]
    );
    assert.equal(clearedKey.rows[0].license_key_ciphertext, null);
    assert.equal(clearedKey.rows[0].license_key_iv, null);
    assert.equal(clearedKey.rows[0].license_key_tag, null);

    const rejectedRequest = await post('/v1/licenses/applications', {
      name: '거절 테스트 고객', email: 'pro-rejected@example.com'
    });
    assert.equal(rejectedRequest.status, 200);
    const rejectedReceipt = await rejectedRequest.json();
    const rejectedRow = await pool.query(
      'SELECT id FROM license_applications WHERE request_ref=$1', [rejectedReceipt.application.request_ref]
    );
    const rejected = await post(`/v1/admin/licenses/applications/${rejectedRow.rows[0].id}/reject`, {
      adminNote: '신청 정보 확인 필요'
    }, adminHeaders);
    assert.equal(rejected.status, 200);
    assert.equal((await rejected.json()).application.status, 'rejected');
    const rejectedStatus = await post('/v1/licenses/applications/status', {
      requestRef: rejectedReceipt.application.request_ref, accessToken: rejectedReceipt.accessToken
    });
    assert.equal((await rejectedStatus.json()).application.status, 'rejected');
  });

  test('customers can submit and privately track support tickets while admins reply securely', async () => {
    const submitted = await post('/v1/support/tickets', {
      category: 'suggestion',
      subject: '광고 차단 규칙 제안',
      message: '특정 앱에서 광고 도메인이 계속 노출됩니다. 확인 부탁드립니다.',
      email: 'customer@example.com'
    });
    assert.equal(submitted.status, 200);
    const receipt = await submitted.json();
    assert.match(receipt.ticketRef, /^GDN-[A-F0-9]{12}$/);
    assert.equal(typeof receipt.accessToken, 'string');
    assert.ok(receipt.accessToken.length >= 40);

    const stored = await pool.query(
      'SELECT id,access_token_hash,status FROM support_tickets WHERE ticket_ref=$1',
      [receipt.ticketRef]
    );
    assert.equal(stored.rowCount, 1);
    assert.equal(stored.rows[0].status, 'open');
    assert.notEqual(stored.rows[0].access_token_hash, receipt.accessToken);
    assert.equal(stored.rows[0].access_token_hash.length, 64);

    const unauthorized = await fetch(`${baseUrl}/v1/admin/support/tickets`);
    assert.equal(unauthorized.status, 401);
    const inbox = await fetch(`${baseUrl}/v1/admin/support/tickets`, { headers: adminHeaders });
    assert.equal(inbox.status, 200);
    const tickets = (await inbox.json()).tickets;
    const item = tickets.find(ticket => ticket.ticket_ref === receipt.ticketRef);
    assert.ok(item);
    assert.equal(Object.hasOwn(item, 'access_token_hash'), false);

    const reply = await post(`/v1/admin/support/tickets/${item.id}/reply`, {
      reply: '제보 감사합니다. 필터 규칙을 확인하고 다음 업데이트에 반영하겠습니다.',
      status: 'answered'
    }, adminHeaders);
    assert.equal(reply.status, 200);
    assert.equal((await reply.json()).ticket.status, 'answered');

    const lookup = await post('/v1/support/tickets/lookup', {
      ticketRef: receipt.ticketRef,
      accessToken: receipt.accessToken
    });
    assert.equal(lookup.status, 200);
    const ticket = (await lookup.json()).ticket;
    assert.equal(ticket.status, 'answered');
    assert.match(ticket.admin_reply, /제보 감사합니다/);

    const wrongToken = await post('/v1/support/tickets/lookup', {
      ticketRef: receipt.ticketRef,
      accessToken: 'x'.repeat(43)
    });
    assert.equal(wrongToken.status, 404);
  });

}
