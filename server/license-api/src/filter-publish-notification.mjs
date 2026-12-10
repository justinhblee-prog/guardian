const EMAIL_PATTERN = /^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/;
const RUN_URL_PATTERN = /^https:\\/\\/github\\.com\\/justinhblee-prog\\/guardian\\/actions\\/runs\\/[0-9]+$/;
const COMMIT_PATTERN = /^[a-f0-9]{40}$/i;

export async function sendFilterPublishNotification({ environment, mailer, adminEmail, payload }) {
  const host = environment.GUARDIAN_ADMIN_SMTP_HOST;
  const port = Number(environment.GUARDIAN_ADMIN_SMTP_PORT || 587);
  const user = environment.GUARDIAN_ADMIN_SMTP_USER;
  const pass = environment.GUARDIAN_ADMIN_SMTP_PASS;
  const from = environment.GUARDIAN_ADMIN_SMTP_FROM || user;
  const to = String(adminEmail || environment.GUARDIAN_ADMIN_EMAIL || '').trim().toLowerCase();
  if (!host || !Number.isInteger(port) || port < 1 || port > 65535 || !user || !pass ||
      !from || !EMAIL_PATTERN.test(to)) {
    throw Object.assign(new Error('filter_notification_smtp_not_configured'), { status: 503 });
  }
  const secure = String(environment.GUARDIAN_ADMIN_SMTP_SECURE || '').toLowerCase() === 'true' || port === 465;
  const transport = mailer.createTransport({
    host, port, secure, auth: { user, pass },
    connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 10000,
    tls: { minVersion: 'TLSv1.2' }
  });
  try {
    if (payload?.status === 'verify') {
      await transport.verify();
      return { verified: true };
    }
    const status = payload?.status;
    if (!['success', 'failure'].includes(status)) {
      throw Object.assign(new Error('filter_notification_status_invalid'), { status: 400 });
    }
    const runUrl = String(payload.runUrl || '');
    const commit = String(payload.commit || '');
    const sourceCount = Number(payload.sourceCount);
    const details = String(payload.details || '').slice(0, 1500);
    if (!RUN_URL_PATTERN.test(runUrl) || !COMMIT_PATTERN.test(commit) ||
        !Number.isSafeInteger(sourceCount) || sourceCount < 0 || sourceCount > 1000) {
      throw Object.assign(new Error('filter_notification_payload_invalid'), { status: 400 });
    }
    const label = status === 'success' ? '성공' : '실패';
    const message = [
      `Guardian 필터 업데이트 ${label}`, '',
      `상태: ${label}`,
      `대상 필터 수: ${sourceCount}`,
      `커밋: ${commit}`,
      `실행 기록: ${runUrl}`, '',
      '상세:', details || (status === 'success'
        ? '서명 검증을 통과한 Guardian 필터 업데이트가 공개 배포 저장소에 게시되었습니다.'
        : '필터 자동 업데이트 작업이 실패했습니다. GitHub Actions 실행 기록을 확인해 주세요.')
    ].join('\\n');
    const result = await transport.sendMail({
      from, to,
      subject: `[Guardian] 필터 업데이트 ${label}`,
      text: message
    });
    if (!Array.isArray(result?.accepted) || !result.accepted.length) {
      throw new Error('filter_notification_recipient_not_accepted');
    }
    return { sent: true, acceptedCount: result.accepted.length, messageId: result.messageId || null };
  } finally {
    transport.close?.();
  }
}
