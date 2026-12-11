# Guardian Cloudflare 관리자 인증 스테이징 설정

이 문서는 Neon 운영 API를 유지하면서 Cloudflare Workers + D1 관리자 인증 경로를 별도 스테이징으로 준비하는 절차입니다.

## 구성

- Worker: `server/cloudflare/src/worker.mjs`
- D1 schema: `server/cloudflare/migrations/0001_initial.sql`
- D1 binding: `DB`
- 관리자 인증: `server/cloudflare/src/admin-auth.mjs`
- 관리자 인증 API:
  - `POST /v1/admin/auth/request-code`
  - `POST /v1/admin/auth/verify-code`
  - `GET /v1/admin/auth/verify`
  - `POST /v1/admin/auth/logout`

## 필수 설정

D1 binding과 migration을 먼저 스테이징 계정에 생성한 다음, 실제 비밀값은 Wrangler secret으로 등록합니다. 비밀값을 `wrangler.toml`, GitHub commit, Android APK에 넣지 않습니다.

- `GUARDIAN_ADMIN_EMAIL`: 허용된 단일 관리자 이메일
- `GUARDIAN_ADMIN_AUTH_SECRET`: 32자 이상 독립 랜덤 비밀값
- `GUARDIAN_EMAIL_API_URL`: HTTPS 이메일 전송 API endpoint
- `GUARDIAN_EMAIL_API_TOKEN`: 이메일 API bearer token
- `GUARDIAN_EMAIL_FROM`: 이메일 provider에서 검증된 발신 주소
- `GUARDIAN_LICENSE_LOOKUP_SECRET`: 기존 Neon 라이선스 키 조회 HMAC pepper와 동일한 값으로 이전할 때만 사용
- `GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64`: 기존 Android entitlement public key와 짝이 맞는 PKCS#8 개인키를 Base64로 인코딩한 값. 아직 현재 Worker route에서 사용하지 않으며, signer parity 구현 후 별도 검증합니다.

예시 명령(실제 ID/비밀값은 계정에 맞춰 입력):

```powershell
cd server/cloudflare
npx wrangler d1 create guardian-license-staging
npx wrangler d1 migrations apply guardian-license-staging --local
npx wrangler secret put GUARDIAN_ADMIN_AUTH_SECRET
npx wrangler secret put GUARDIAN_EMAIL_API_TOKEN
npx wrangler secret put GUARDIAN_LICENSE_LOOKUP_SECRET
npx wrangler secret put GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64
npx wrangler secret put GUARDIAN_ADMIN_EMAIL
npx wrangler secret put GUARDIAN_EMAIL_API_URL
npx wrangler secret put GUARDIAN_EMAIL_FROM
```

D1 생성 결과의 실제 database ID를 `wrangler.toml`의 placeholder 대신 넣고, 그 후 `npx wrangler d1 migrations apply guardian-license-staging --remote`를 수행합니다. Production DB나 기존 Neon 프로젝트에는 실행하지 않습니다.

## 이메일 전송 계약

Workers는 일반적인 SMTP TCP 연결을 사용할 수 없으므로 기존 Gmail SMTP app-password를 그대로 재사용할 수 없습니다. 현재 adapter는 HTTPS endpoint에 다음 JSON을 Bearer 인증으로 POST합니다.

```json
{
  "from": "Guardian <no-reply@verified-domain.example>",
  "to": ["admin@example.com"],
  "subject": "[Guardian] 관리자 로그인 인증 코드",
  "text": "Guardian 관리자 로그인 인증 코드: 123456"
}
```

Resend 호환 endpoint를 사용할 경우 endpoint는 `https://api.resend.com/emails`이며 발신 도메인 검증이 선행되어야 합니다. 다른 이메일 API를 쓰면 동일한 JSON 계약을 제공하는 adapter가 필요합니다.

## 배포 전 승인 게이트

- [ ] Cloudflare 계정 및 staging Worker/D1 소유자 확인
- [ ] D1 migration 원격 적용 및 schema readiness 통과
- [ ] 이메일 API staging 수신 테스트
- [ ] OTP 1회 사용, 만료, 5회 실패 잠금, 재요청 무효화, 세션 만료/로그아웃 테스트
- [ ] 기존 Neon OTP/세션과 Cloudflare OTP/세션 병행 가능성 검증
- [ ] 라이선스 key hashing, RSA signature, activation, renewal, revocation parity 완료
- [ ] Neon → D1 데이터 이행 dry-run, row-count/hash reconciliation 완료
- [ ] R2 private APK/object storage와 signed manifest parity 완료
- [ ] DNS/API endpoint 전환 및 rollback 리허설

이 체크리스트가 완료되기 전에는 Neon 운영 API, Android API URL, DNS, 운영 라이선스 데이터에 전환을 적용하지 않습니다.
