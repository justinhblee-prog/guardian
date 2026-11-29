# Guardian PRO 라이선스 서명키 운영 상태

기준일: 2026-11-30 UTC

## 현재 키 체계

- 서명 알고리즘: RSA-SHA256
- 요구 공개키 강도: RSA 2048-bit 이상
- Android 앱의 검증 공개키는 저장소 기본값으로 하드코딩하지 않으며, 빌드 시 GUARDIAN_LICENSE_PUBLIC_KEY repository variable로 주입합니다.
- 현재 배포 게이트가 요구하는 Android 공개키 SHA-256 지문: 626af64e80f01b925122945c4cc2c1f401553c452b7d37f6fcf37fdbb4b3b9ba
- Neon Function 환경에는 GUARDIAN_LICENSE_PRIVATE_KEY, GUARDIAN_LICENSE_PUBLIC_KEY, GUARDIAN_LICENSE_LOOKUP_SECRET, GUARDIAN_ADMIN_TOKEN이 설정된 것으로 Function 메타데이터에서 확인됩니다. 실제 비밀값은 읽거나 문서화하지 않습니다.
- 현재 운영 Neon Function: guardianapi, deployment #11, Node.js 24, 상태 completed, 2026-11-29 16:37 UTC 배포
- Function URL: https://br-shiny-mountain-bi4ia7g2-guardianapi.compute.c-5.ap-southeast-1.aws.neon.tech

개인키, 관리자 토큰, 조회용 비밀값은 저장소, APK, 소스 ZIP, 일반 로그에 포함하지 않습니다. 앱에는 공개키만 포함합니다. 기존 라이선스와 기기 활성화 데이터를 보존하며 키 회전이나 데이터 삭제를 하지 않습니다.

## 확인된 라이선스 서명 오류의 실제 원인

Android 앱의 LicenseSignerProofVerifier.kt는 라이선스 발급·활성화 전에 운영 API의 GET /ready 응답에서 다음 형식의 새 증명을 요구합니다.

- payload: guardian-license-signer-proof-v1
- issuedAt=<현재 epoch 초>
- nonce=<43자 base64url 난수>
- 실제 운영 RSA 개인키로 생성한 RSA-SHA256 signature

2026-11-29 19:54 UTC에 실행한 GitHub Actions run [46303437606](https://github.com/justinhblee-prog/guardian/actions/runs/46303437606)에서 운영 API의 /ready가 HTTP 200 및 signer=ready를 반환했지만 signerProof 필드가 없음을 확인했습니다. 따라서 앱의 공개키 지문 일치 여부만으로는 충분하지 않으며, 현재 운영 Function은 Android가 요구하는 새 서명 증명 계약을 제공하지 않습니다. 이는 사용자에게 보고된 라이선스 서버 서명 검증 실패와 일치하는 운영 배포 불일치입니다.

저장소의 최신 server/license-api/src/license-api-runtime.mjs는 signerProof를 생성하도록 수정되어 있고, 배포 스크립트도 실제 배포 후 /ready의 서명 증명을 검증하도록 구성되어 있습니다. 다만 운영 Function #11은 이 코드로 아직 갱신되지 않았습니다.

## 운영 DB 및 배포 게이트

- PR #362: [Guardian lifetime license admin app](https://github.com/justinhblee-prog/guardian/pull/362)
- 현재 상태: Draft
- 운영 DB 읽기 전용 확인: licenses.expires_at이 아직 NOT NULL; Lifetime 발급에 필요한 NULL 만료일 migration 008 미적용
- migration 007/008 및 signer proof 서버 코드의 실제 운영 반영: 미완료
- PR #362가 Draft인 동안 운영 DB migration, Neon Function 배포, 관리자 토큰 교체, 개인키 회전은 수행하지 않습니다.

PR이 Draft가 아닌 상태가 되고 보호된 수동 배포가 허용되면 다음 순서로 처리해야 합니다.

1. 운영 DB 백업 및 기존 라이선스/활성화 데이터 보존 확인
2. migration 002~008을 멱등 적용
3. licenses.expires_at의 is_nullable=YES 및 Google Play 관련 테이블 확인
4. Neon Function guardianapi 배포
5. /health, /ready/updates, /ready의 실제 HTTP 응답 확인
6. /ready의 fresh signerProof를 Android 공개키 지문과 대조하고 RSA-SHA256으로 독립 검증
7. 기존 Pro 라이선스를 포함한 실제 활성화·갱신·정지 흐름을 기존 기기 슬롯을 보존한 상태로 검증

## 완료 판정

- 저장소의 signer proof 구현 및 테스트: 구현됨
- 격리 PostgreSQL에서 migrations 002~008 및 Lifetime API 통합 테스트: 통과
- 운영 Neon Function 환경에 signer key 관련 변수 존재: 메타데이터 확인
- 운영 /ready의 signerProof 제공: 실패 — 현재 배포 #11에서 필드 누락
- 운영 migration 008 및 expires_at nullable 검증: 미완료
- Android 실기기 라이선스 활성화/갱신: 미완료

운영 /ready 서명 증명, migration 및 Android 실기기 E2E가 모두 통과하기 전에는 라이선스 활성화가 해결되었다거나 영구 라이선스 운영이 준비되었다고 표시하지 않습니다.
