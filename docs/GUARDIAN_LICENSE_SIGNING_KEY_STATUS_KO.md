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

2026-11-30 GitHub Actions run `46366352115`에서 운영 API `GET /ready`와 `/ready/updates`가 HTTP 200을 반환하고, Neon Function 내부 `validateLicenseSignerKeyPair(PRIVATE_KEY, PUBLIC_KEY)`도 통과했습니다. 그러나 동일 `/ready`의 signerProof를 Android 빌드에 주입된 GitHub repository variable `GUARDIAN_LICENSE_PUBLIC_KEY`로 검증하면 RSA padding 오류가 발생했습니다.

따라서 현재 Neon Function 안의 개인키와 Neon Function 환경 공개키는 서로 일치하지만, 그 공개키 쌍이 Android 빌드에 주입되는 GitHub repository variable과 다릅니다. 이는 단순한 공개키 형식 오류나 서버 미배포가 아니라 **운영 Neon signer keypair와 Android pinned public key의 설정 불일치**입니다.

운영 DB에서 `licenses.expires_at`은 `is_nullable=YES`로 확인됐고, Neon Function `guardianapi` deployment #13은 `completed`입니다. 격리 PostgreSQL 기반 API 테스트는 102개 통과했습니다. 기존 라이선스/활성화 레코드는 읽기 전용 확인만 수행했으며 변경하지 않았습니다.

다음 수정은 기존 운영 개인키를 회전하지 않고, 현재 Neon signer의 공개키를 공개 readiness 응답에 노출해 지문을 대조한 뒤 Android 빌드에 올바른 공개키를 고정하는 방식으로 진행합니다. 공개키만 노출하며 개인키·관리자 토큰·조회 비밀은 읽거나 로그에 남기지 않습니다.

## 완료 판정

- 운영 Neon Function `guardianapi`, deployment #13: completed
- 운영 DB `expires_at` nullable: 확인됨
- API 통합/암호화/PostgreSQL 테스트: 102/102 통과
- 운영 `/ready/updates`: HTTP 200 및 DB·관리자 설정·공유 rate-limit·manifest query·private storage readiness 통과
- 운영 `/ready` signerProof: 생성됨
- Android pinned key와 운영 Neon signer key의 일치: **실패 — 공개키 설정 불일치 확인**
- Android 실기기 라이선스 활성화/갱신: 미완료
- 공개 Dev 업데이트 게시: `guardian-dev-v3976` 성공; Android emulator upgrade/VPN E2E 후속 검증 진행 중

운영 signer proof와 Android pinned key가 일치하고, 실기기 라이선스 활성화/갱신이 통과하기 전에는 라이선스 활성화가 해결되었다고 표시하지 않습니다.
