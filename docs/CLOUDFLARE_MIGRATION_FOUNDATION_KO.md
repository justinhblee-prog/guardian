# Guardian Cloudflare 이전 설계 및 호환성 기준

> 상태: 설계/기반 단계. 운영 Neon, 앱 API URL, DNS, 라이선스 데이터는 변경하지 않는다.
> 기준 저장소: `server/license-api` on main at 2026-12-11.

## 1. 목표 아키텍처

| 책임 | 현재 운영 | Cloudflare 목표 | 이전 원칙 |
|---|---|---|---|
| API 실행 | Neon Functions / Node.js 24 | Cloudflare Workers | 기존 HTTP 계약 유지 |
| 관계형 데이터 | Neon PostgreSQL | D1 (SQLite) | 별도 schema + 명시적 데이터 검증 |
| 업데이트 바이너리 | 비공개 object bucket | R2 private bucket | signed URL/권한 검사 유지 |
| 관리자 UI | API 내 `/admin` assets | Pages | UI/API 인증 경계 유지 |
| 관리자 OTP | Neon Managed Auth + Guardian session | 독립 Auth provider 또는 검증된 Workers OTP | 단순 세션 쿠키 이전 금지 |
| 메일 | Nodemailer SMTP | HTTPS 이메일 API provider | SMTP TCP 소켓 의존 제거 |
| RSA entitlement | Node `crypto` RSA-SHA256 | Web Crypto RSA PKCS#1 v1.5 SHA-256 | Android와 byte-for-byte 호환 벡터 필수 |
| CI 배포 | GitHub Actions + Neon OIDC | GitHub Actions + Cloudflare API token | 최소 권한, staging/prod 분리 |

Cloudflare 무료 플랜 사용량/제한은 실제 계정 요금표와 현재 정책을 배포 직전에 다시 확인한다. 본 문서는 무료 한도나 무중단 SLA를 보장하지 않는다.

## 2. 현재 코드 결합점 (실제 소스 조사)

- `src/license-api-runtime.mjs`: 핵심 HTTP 라우팅과 업무 규칙. `pg`, Neon JWT/JWKS, Nodemailer, Node crypto, 파일시스템, object URL signer를 직접 가져온다.
- `src/fetch-adapter.mjs`: Fetch Request를 Node request/response 형태로 변환한다. 현재 `node:buffer` 사용.
- `src/license-core.mjs`: 키 scrypt/HMAC 해시, RSA entitlement 발급, 공개키 지문, 난수 생성.
- `src/neon-admin-auth.mjs`: Neon JWKS/issuer 기반 관리자 JWT 검증.
- `src/rate-limit.mjs`: PostgreSQL 공유 rate-limit 경로.
- `src/update-storage.mjs`: 현재 업데이트 오브젝트 스토리지 서명 URL.
- `scripts/smtp-sender.mjs`: SMTP 메일 발송.
- `functions/guardianapi/index.mjs`, `neon.ts`: Neon Functions 진입점과 런타임 환경변수.
- 의존성: `pg`, `@neon/functions`, `nodemailer`. Workers 진입점에서 이 런타임을 그대로 import하는 것은 이전 완료가 아니다.

## 3. D1 스키마 이전 매핑

PostgreSQL `schema.sql` 및 migrations 002~013을 기준으로 다음 테이블을 보존한다.

| 기존 테이블 | D1 이전 설계 | 주의 사항 |
|---|---|---|
| products | products | code UNIQUE, entitlement CHECK 유지 |
| customers | customers | 이메일 대소문자 무시 UNIQUE 인덱스 유지 |
| licenses | licenses | UUID 문자열, nullable expires_at=영구, status/max_devices CHECK |
| activations | activations | (license_id, device_binding) UNIQUE |
| license_events | license_events | bigserial → INTEGER PRIMARY KEY AUTOINCREMENT, metadata JSON text |
| api_rate_limit_buckets | Durable Object 우선 검토 또는 D1 원자 UPDATE | D1 전역 카운터의 경쟁/정확도 검증 전 공개 금지 |
| support_tickets | support_tickets | ticket_ref UNIQUE, access token hash만 저장 |
| guardian_admin_auth_challenges | admin_auth_challenges | 10분 TTL, 5회 시도, OTP 1회 사용 |
| guardian_admin_sessions | admin_sessions | 해시 토큰만 저장, 8시간 만료, 즉시 폐기 |
| license_applications | license_applications | 상태별 CHECK, 암호화된 키 전달 lifecycle |
| private update metadata (migrations 006, 012, 013) | update_manifests / update_objects | FREE/PAID × DEV/BETA/STABLE 정책과 비공개 채널 접근을 그대로 보존 |

SQLite/D1 차이:
- `timestamptz`는 UTC epoch milliseconds INTEGER로 표준화한다. API 경계에서는 ISO-8601 문자열로 직렬화한다.
- `uuid`는 canonical UUID TEXT로 저장한다. 생성은 `crypto.randomUUID()`를 사용한다.
- `jsonb`는 JSON TEXT로 저장하며 쓰기 전 구조 검증을 수행한다.
- PostgreSQL partial index / CHECK / UNIQUE는 D1 지원 문법과 실제 migration 실행으로 검증한다.
- `now()`, interval, `RETURNING`, `ON CONFLICT` 사용은 D1 호환 SQL로 명시적으로 치환하고 테스트한다.
- `gen_random_uuid()`, pgcrypto, `::uuid`, `::int`, `lower()`의 사용/동작을 SQLite 방식으로 바꾼다.
- 기존 PostgreSQL SQL을 문자열 치환해 자동 변환하는 방식은 금지한다.

## 4. 원자성 및 동시성 보장

라이선스 활성화는 다음 invariant를 유지해야 한다.
1. 동일 라이선스+기기 바인딩 재요청은 동일 activation으로 멱등 처리.
2. 활성 기기 수는 언제나 max_devices 이하.
3. 두 개의 마지막 슬롯 경쟁 요청 중 최대 하나만 성공.
4. revoke/expiry 상태의 라이선스는 새 활성화와 refresh를 거부.
5. 관리자 기기 해제와 동시 refresh가 발생해도 해제된 activation이 다시 살아나지 않음.
6. 라이선스 재발급/기존 키 폐기/감사 이벤트는 부분 성공하지 않음.

D1은 PostgreSQL의 `SELECT ... FOR UPDATE`와 동일한 잠금 문법/격리 의미를 제공한다고 가정하지 않는다. 조건부 단일 UPDATE, D1 batch transaction, unique constraint, 필요한 경우 Durable Object 단일 writer를 조합하고 Workers 경쟁 테스트로 입증한다. 검증 전에는 production traffic을 받지 않는다.

## 5. 인증·메일·암호화

### 관리자 인증
- 현재 Neon Auth의 JWT 서명/JWKS, issuer, 이메일 검증, role=admin, banned 상태 검증을 유지하거나 동등한 외부 Auth provider로 대체한다.
- OTP를 직접 구현하는 경우: 관리자 이메일 allowlist, OTP HMAC, 10분 만료, 5회 시도, 최신 challenge만 유효, 재사용 차단, 8시간 HttpOnly/Secure/SameSite=Strict 세션, 서버 측 세션 해시 저장, logout 즉시 폐기, CSRF 방어를 모두 만족해야 한다.
- Cloudflare Access는 관리자 웹 접근의 추가 방어로 사용할 수 있지만 Android 앱의 라이선스 API 관리자 인증을 단독으로 대체하지 않는다.
- 공개 가입을 허용하지 않는다. 사용자 역할을 클라이언트 입력으로 받지 않는다.

### 메일
- Workers에서 SMTP TCP/Nodemailer 사용을 전제하지 않는다.
- HTTPS 기반 이메일 provider를 adapter로 추상화한다. provider는 관리자 OTP, 키 재전송, 지원 답변에 대해 delivery ID와 실패 상태를 반환해야 한다.
- API 비밀값은 Worker secret. 메일 본문/OTP/라이선스 원문은 로그에 기록하지 않는다.

### RSA entitlement
- Web Crypto `RSASSA-PKCS1-v1_5` + SHA-256으로 앱 검증기가 기대하는 동일한 UTF-8 `key=value` payload를 서명한다.
- Android 공개키로 검증하는 고정 fixture를 두고 Node signer와 Workers signer의 signature verification 결과를 교차 확인한다.
- RSA 개인키는 Worker secret에만 저장하고, 공개키/지문만 배포한다.
- 영구 라이선스 sentinel, license expiry, 24시간 이하 token expiry, deviceBinding 및 product claim을 그대로 유지한다.

## 6. Object storage 및 업데이트 배포

- R2 bucket은 private로 생성한다. 공개 읽기 버킷으로 바꾸지 않는다.
- 업로드/다운로드는 짧은 만료의 서명 URL 또는 인증된 Worker proxy로 제한한다.
- 업로드 후 Worker가 객체를 다시 읽어 SHA-256, 길이, APK 패키지/서명 인증서 메타데이터를 검증한 뒤 manifest를 게시한다.
- FREE/PAID는 제품 트랙 두 개이며 DEV/BETA/STABLE은 배포 채널 세 개다. 조합을 별도 제품 6개로 만들지 않는다.
- DEV는 관리자 전용. BETA/STABLE 공개 범위는 현재 main 정책을 유지한다.
- 필터 원본의 Cloudflare 캐시/저장소 이전은 각 원본의 재배포 권한 확인을 대체하지 않는다. 승인 없는 source는 fail-closed.

## 7. CI/CD와 환경 경계

권장 디렉터리(후속 구현):
```
server/cloudflare/
  wrangler.toml
  src/worker.mjs
  src/repositories/d1-*.mjs
  src/providers/email-http.mjs
  src/providers/r2-update-storage.mjs
  migrations/0001_initial.sql
  test/
```

- `wrangler dev` + Miniflare/Vitest Workers pool로 unit/integration 테스트.
- D1 migrations는 개발/스테이징/운영 별도 DB에 적용. 운영 migration은 승인된 수동 workflow로 제한.
- GitHub Actions Cloudflare API token은 Workers Scripts, D1, R2, Pages에 필요한 최소 scope만 부여한다. 계정 전체 관리자 토큰 금지.
- Preview deployment는 production secrets/DB/R2를 절대 공유하지 않는다.
- 배포 후 `/health`와 `/ready`, API contract, OTP, license lifecycle, signed entitlement, update access, R2 object hash를 검증한다.
- 실패 시 Neon API와 기존 DNS/API URL을 유지한다. Cloudflare 배포만으로 앱 URL을 변경하지 않는다.

## 8. 데이터 이전과 cutover 기준

1. D1 schema/migrations를 빈 DB에서 반복 실행해 검증.
2. Neon staging fixture를 D1로 변환하고 row count, key identifiers, normalized field hash 비교.
3. 기간형/영구/만료/정지/폐기 라이선스, 다중 기기, support ticket, application delivery, audit events 검증.
4. 쓰기 동결 또는 이중 쓰기 전략을 설계하기 전 운영 데이터 복사 금지.
5. D1 스테이징에서 관리자 OTP부터 license issue/resend/activate/refresh/deactivate/revoke까지 E2E.
6. 앱이 사용하는 API 응답과 서명 payload를 실제 Android 설치본으로 검증.
7. rollback 리허설 후 별도 소유자 승인으로만 DNS/API URL cutover.
8. rollback 기간 동안 Neon 데이터와 API를 보존. Cloudflare가 단독 authoritative가 되기 전까지 Neon을 종료하지 않는다.

## 9. 이슈별 구현 체크리스트

- [ ] Workers runtime entrypoint와 안전한 fail-closed readiness
- [ ] D1 schema 및 migration 001, schema smoke test
- [ ] D1 repository adapters (license/customer/activation/events/support/applications/auth/update)
- [ ] Atomic activation / concurrency stress tests
- [ ] Workers Web Crypto RSA compatibility fixtures
- [ ] Admin Auth strategy + OTP/session security tests
- [ ] HTTPS email provider adapter + delivery tests
- [ ] R2 private upload/download adapter + checksum tests
- [ ] Pages admin deployment and auth integration
- [ ] GitHub Actions preview/staging deploy, migration, readiness, rollback
- [ ] Neon→D1 fixture parity and full staging E2E
- [ ] Real Android device verification and owner-approved cutover

## 10. 중단 조건

아래 항목이 충족되지 않으면 이전/운영 전환을 완료로 표시하지 않는다.
- Cloudflare 계정/zone/account ID 및 최소 권한 API token 연결
- D1 경쟁 요청에서 max device invariant 통과
- 실제 관리자 OTP 수신/인증 및 session revoke 통과
- 실기기에서 활성 entitlement RSA 검증 및 갱신 통과
- FREE/PAID update authorization 및 private R2 object access 통과
- Neon/D1 데이터 일치와 rollback 증거
- 필터 원본 재배포 권리 별도 승인
