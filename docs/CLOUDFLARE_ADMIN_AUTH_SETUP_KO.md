# Guardian Cloudflare 관리자 인증 스테이징 설정

이 문서는 Neon 운영 API를 유지하면서 Cloudflare Workers + D1 관리자 인증 경로를 별도 스테이징으로 준비하는 절차입니다.

## 구성

- Worker: `server/cloudflare/src/worker.mjs`
- D1 license lifecycle: `server/cloudflare/src/d1-license-service.mjs` + `d1-license-repository.mjs`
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
- `GUARDIAN_LICENSE_DELIVERY_SECRET`: 라이선스 키 AES-256-GCM 보관용 독립 랜덤 비밀값(32자 이상). Neon lookup pepper와 재사용하지 않습니다.
- `GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64`: 기존 Android entitlement public key와 짝이 맞는 RSA PKCS#8 DER 개인키를 Base64로 인코딩한 값. Worker Web Crypto signer가 사용하며, 절대로 일반 환경변수·wrangler.toml·로그에 평문으로 기록하지 않습니다.

예시 명령(실제 ID/비밀값은 계정에 맞춰 입력):

```powershell
cd server/cloudflare
npx wrangler d1 create guardian-license-staging
npx wrangler d1 migrations apply guardian-license-staging --local
npx wrangler secret put GUARDIAN_ADMIN_AUTH_SECRET
npx wrangler secret put GUARDIAN_EMAIL_API_TOKEN
npx wrangler secret put GUARDIAN_LICENSE_LOOKUP_SECRET
npx wrangler secret put GUARDIAN_LICENSE_DELIVERY_SECRET
npx wrangler secret put GUARDIAN_LICENSE_PRIVATE_KEY_PKCS8_B64
npx wrangler secret put GUARDIAN_ADMIN_EMAIL
npx wrangler secret put GUARDIAN_EMAIL_API_URL
npx wrangler secret put GUARDIAN_EMAIL_FROM
```

D1 생성 결과의 실제 database ID를 `wrangler.toml`의 placeholder 대신 넣고, 그 후 `npx wrangler d1 migrations apply guardian-license-staging --remote`를 수행합니다. Production DB나 기존 Neon 프로젝트에는 실행하지 않습니다.

## 현재 D1 라이선스 API 범위

코드에 추가된 스테이징 전용 경로입니다.

- 관리자 발급: `POST /v1/admin/licenses` (인증 세션 필요, 키는 발급 응답에서 1회 반환)
- 관리자 목록: `GET /v1/admin/licenses` (인증 세션 필요)
- 관리자 이메일 재전송: `POST /v1/admin/licenses/{licenseId}/resend-email` (인증 세션 필요)
- 관리자 폐기: `POST /v1/admin/licenses/{licenseId}/revoke` (인증 세션 필요)
- 사용자 활성화: `POST /v1/licenses/activate`
- 사용자 갱신: `POST /v1/licenses/refresh`
- 사용자 비활성화: `POST /v1/licenses/deactivate`
- 공개키 진단: `GET /v1/diagnostics/license-key`

라이선스 키는 기존 Neon과 동일한 scrypt(64-byte derived key) + HMAC-SHA256 lookup 형식으로 저장하며, Workers의 Node.js crypto 호환 런타임을 사용합니다. entitlement는 Android와 동일한 RSA-SHA256 payload로 서명합니다. API rate limit은 Cloudflare가 제공하는 `CF-Connecting-IP`와 D1 bucket으로 적용합니다.

발급 키는 D1에 AES-256-GCM 암호문·IV·인증 태그로 보관하며 `GUARDIAN_LICENSE_DELIVERY_SECRET`으로 복호화합니다. 평문 키는 저장하지 않습니다. 고객 이메일이 포함된 발급은 HTTPS provider로 자동 발송을 시도하고, 실패 시 관리자 응답에 `emailStatus=failed`를 표시하며 재전송 경로를 제공합니다. 관리자 목록에는 발송 상태와 마지막 발송 시각이 표시됩니다. 재전송은 `email_sent` 감사 이벤트를 남깁니다.\n\n아직 기존 Neon과 동등하지 않은 항목: 키 재발급, 라이선스 신청 승인/거절, 감사 이벤트 전체 조회, 고객 검색, D1 마이그레이션·조정, 업데이트 manifest/R2 저장·서명·배포. 이 항목을 지원한다고 표시하거나 운영 API 전환을 하지 않습니다.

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

## 서명키 진단 및 호환성

- 공개키 진단: `GET /v1/diagnostics/license-key` (공개 endpoint). 응답은 `algorithm=RSA-SHA256`, SPKI DER Base64 공개키, SHA-256 fingerprint만 포함하며 개인키는 반환하지 않습니다.
- entitlement 서명은 Web Crypto `RSASSA-PKCS1-v1_5` + SHA-256을 사용합니다. 기존 Android 검증기가 기대하는 UTF-8 `key=value` payload, 24시간 이하 토큰 TTL, 영구 라이선스 sentinel(`253402300799`)을 유지합니다.
- 스테이징 배포 전 `/v1/diagnostics/license-key` fingerprint를 Android 앱에 고정된 공개키 fingerprint와 대조하고, 실제 발급 토큰을 Android 검증기에서 검증해야 합니다. CI의 Node 교차 검증은 실기기 검증을 대체하지 않습니다.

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
