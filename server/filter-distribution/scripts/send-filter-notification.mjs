import nodemailer from 'nodemailer';

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

export function buildFilterNotification({ status, runUrl, commit, sourceCount, details, timestamp = new Date().toISOString() }) {
  if (!['success', 'failure'].includes(status)) throw new Error('status must be success or failure.');
  const label = status === 'success' ? '성공' : '실패';
  return {
    // Keep the machine-readable delivery contract alongside the rendered email.
    // Remote Neon delivery validates these fields before it sends SMTP mail.
    status,
    runUrl,
    commit,
    sourceCount,
    details,
    timestamp,
    subject: `[Guardian] 필터 업데이트 ${label}`,
    text: [
      `Guardian 필터 업데이트 ${label}`, '',
      `상태: ${label}`, `실행 시각(UTC): ${timestamp}`,
      `대상 필터 수: ${Number.isSafeInteger(sourceCount) ? sourceCount : '확인 불가'}`,
      `커밋: ${commit || '확인 불가'}`, `실행 기록: ${runUrl || '확인 불가'}`, '',
      '상세:',
      String(details || (status === 'success'
        ? '필터 검증 및 게시가 완료되었습니다.'
        : '필터 수집·검증·게시 중 오류가 발생했습니다. 실행 로그를 확인해 주세요.'))
    ].join('\n')
  };
}

function createNotificationTransport({ env, transporterFactory }) {
  const host = env.GUARDIAN_FILTER_SMTP_HOST || env.GUARDIAN_ADMIN_SMTP_HOST;
  const port = Number(env.GUARDIAN_FILTER_SMTP_PORT || env.GUARDIAN_ADMIN_SMTP_PORT || 587);
  const secureText = env.GUARDIAN_FILTER_SMTP_SECURE ?? env.GUARDIAN_ADMIN_SMTP_SECURE ?? 'false';
  const user = env.GUARDIAN_FILTER_SMTP_USER || env.GUARDIAN_ADMIN_SMTP_USER;
  const pass = env.GUARDIAN_FILTER_SMTP_PASS || env.GUARDIAN_ADMIN_SMTP_PASS;
  const from = env.GUARDIAN_FILTER_SMTP_FROM || env.GUARDIAN_ADMIN_SMTP_FROM;
  const to = env.GUARDIAN_FILTER_NOTIFY_EMAIL || env.GUARDIAN_ADMIN_EMAIL;
  if (!host || !Number.isInteger(port) || port < 1 || port > 65535 || !user || !pass || !from || !to) {
    throw new Error('SMTP settings incomplete: configure host, port, user, pass, from and recipient in GitHub Actions secrets/variables.');
  }
  if (!['true', 'false'].includes(secureText)) throw new Error('SMTP secure setting must be true or false.');
  const transporter = transporterFactory({
    host, port, secure: secureText === 'true', auth: { user, pass },
    connectionTimeout: 10000, greetingTimeout: 10000, socketTimeout: 20000,
    tls: { minVersion: 'TLSv1.2' }
  });
  return { transporter, from, to };
}

export async function verifyFilterNotification({ env = process.env, transporterFactory = nodemailer.createTransport }) {
  const { transporter } = createNotificationTransport({ env, transporterFactory });
  try {
    await transporter.verify();
    return { verified: true };
  } finally {
    transporter.close?.();
  }
}

export async function sendFilterNotificationViaApi({ env = process.env, payload, fetchImpl = globalThis.fetch }) {
  const endpoint = String(env.GUARDIAN_FILTER_NOTIFICATION_API_URL || '').trim();
  const requestUrl = String(env.ACTIONS_ID_TOKEN_REQUEST_URL || '').trim();
  const requestToken = String(env.ACTIONS_ID_TOKEN_REQUEST_TOKEN || '').trim();
  if (!endpoint.startsWith('https://') || !requestUrl.startsWith('https://') || !requestToken) {
    throw new Error('GitHub OIDC notification configuration is incomplete.');
  }
  const tokenUrl = new URL(requestUrl);
  tokenUrl.searchParams.set('audience', 'guardian-filter-publish');
  const tokenResponse = await fetchImpl(tokenUrl, {
    headers: { authorization: 'Bearer ' + requestToken, accept: 'application/json' },
    signal: AbortSignal.timeout(10000)
  });
  if (!tokenResponse.ok) throw new Error('GitHub OIDC token request failed: HTTP ' + tokenResponse.status);
  const tokenBody = await tokenResponse.json();
  if (typeof tokenBody.value !== 'string' || !tokenBody.value) throw new Error('GitHub OIDC token response was invalid.');
  const response = await fetchImpl(endpoint, {
    method: 'POST',
    headers: {
      authorization: 'Bearer ' + tokenBody.value,
      'content-type': 'application/json',
      accept: 'application/json'
    },
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(15000)
  });
  const result = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error('Neon filter notification failed: HTTP ' + response.status + ' (' + String(result.error || 'unknown_error') + ').');
  if (payload.status === 'verify' ? result.verified !== true : result.sent !== true) {
    throw new Error('Neon filter notification returned an unexpected response.');
  }
  return result;
}

export async function sendFilterNotification({ env = process.env, transporterFactory = nodemailer.createTransport, payload, sleepImpl = sleep }) {
  const { transporter, from, to } = createNotificationTransport({ env, transporterFactory });
  let lastError;
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    try {
      const result = await transporter.sendMail({ from, to, subject: payload.subject, text: payload.text });
      if (!Array.isArray(result?.accepted) || result.accepted.length === 0) {
        throw new Error('SMTP server did not accept recipient.');
      }
      return { accepted: result.accepted, messageId: result.messageId || null, attempts: attempt };
    } catch (error) {
      lastError = error;
      if (attempt < 3) await sleepImpl(attempt * 1000);
    }
  }
  throw new Error(`SMTP notification failed after 3 attempts: ${lastError?.message || 'unknown error'}`);
}

if (process.argv[1] && import.meta.url === new URL(`file://${process.argv[1]}`).href) {
  const command = process.argv[2];
  if (command === 'verify-remote') {
    const result = await sendFilterNotificationViaApi({ payload: { status: 'verify' } });
    process.stdout.write(JSON.stringify(result) + '\n');
  } else if (['success-remote', 'failure-remote'].includes(command)) {
    const status = command === 'success-remote' ? 'success' : 'failure';
    const payload = buildFilterNotification({
      status,
      runUrl: process.env.GITHUB_SERVER_URL && process.env.GITHUB_REPOSITORY && process.env.GITHUB_RUN_ID
        ? `${process.env.GITHUB_SERVER_URL}/${process.env.GITHUB_REPOSITORY}/actions/runs/${process.env.GITHUB_RUN_ID}` : '',
      commit: process.env.GITHUB_SHA,
      sourceCount: Number(process.env.GUARDIAN_FILTER_SOURCE_COUNT),
      details: process.env.GUARDIAN_FILTER_NOTIFICATION_DETAILS
    });
    const result = await sendFilterNotificationViaApi({ payload });
    process.stdout.write(JSON.stringify({ status, ...result }) + '\n');
  } else if (command === 'verify') {
    const result = await verifyFilterNotification({});
    process.stdout.write(JSON.stringify(result) + '\n');
  } else {
    const status = command;
    const payload = buildFilterNotification({
      status,
      runUrl: process.env.GITHUB_SERVER_URL && process.env.GITHUB_REPOSITORY && process.env.GITHUB_RUN_ID
        ? `${process.env.GITHUB_SERVER_URL}/${process.env.GITHUB_REPOSITORY}/actions/runs/${process.env.GITHUB_RUN_ID}` : '',
      commit: process.env.GITHUB_SHA,
      sourceCount: Number(process.env.GUARDIAN_FILTER_SOURCE_COUNT),
      details: process.env.GUARDIAN_FILTER_NOTIFICATION_DETAILS
    });
    const result = await sendFilterNotification({ payload });
    process.stdout.write(JSON.stringify({ status, ...result }) + '\n');
  }
}
