# Guardian Android 1.0 — 단일 상태 관리표

> 기준일: 2026-12-01 (KST)  
> 통합 작업: [PR #376](https://github.com/justinhblee-prog/guardian/pull/376)  
> 통합 브랜치: `integration/guardian-1.0-full-verification-20261201`  
> 출시 방식: Google Play 제외, 직접 배포 APK

## 상태 정의 — 요청된 6개 상태만 사용

| 상태 | 판정 기준 |
|---|---|
| 완료 | 구현되어 있고, 해당 최종 통합 코드에서 요구된 검증 증거까지 확인됨 |
| 미완료 | 구현 또는 통합 과정에서 결함·실패가 확인되어 완료 조건을 충족하지 못함 |
| 미개발 | 요구사항은 있으나 구현이 시작되지 않음 |
| 개발 | 현재 코드 구현·수정·통합 중 |
| 검증 | 구현된 항목을 대상으로 테스트가 실제 실행 중 |
| 미검증 | 구현 흔적은 있으나 현재 기준 커밋에서 유효한 검증 증거가 아직 없음 |

**판정 규칙**
- 여섯 상태는 작업 항목별 현재 상태이며, 개발 완료와 검증 완료를 혼동하지 않습니다.
- `완료`는 같은 최종 통합 SHA에 연결된 검증 증거가 있을 때만 부여합니다.
- 이전 SHA에서 통과한 테스트는 그 SHA의 증거로 보존합니다. 새 코드에 자동 승계하지 않으며, 영향이 없는 테스트는 Graphify 영향 분석으로 제외합니다.
- 실패가 확인되면 `미완료`, 아직 실행 전이면 `미검증`, 실제 수정 중이면 `개발`, 테스트가 실행 중이면 `검증`으로 구분합니다.
- 외부 키·실기기·운영 배포가 필요한 항목은 이를 완료로 추정하지 않습니다.

## 현재 상태 — 통합 브랜치 기준

| 영역 | 작업 항목 | 상태 | 확인된 근거 및 다음 관문 |
|---|---|---|---|
| FREE | 최종 1.0 화면 구조 및 설정 탐색 | 미검증 | 설정 분할 화면·뒤로 가기·개발자 정보 위치·업데이터 상태 표시 수정이 main에 반영된 이력은 확인. PR #376 최종 SHA에서 화면 회귀검증 증거 확인 필요 |
| FREE | VPN·DNS·필터 핵심 보호 | 미검증 | 기존 core E2E에서 TUN, DNS 허용/차단, 사용자 규칙, VPN 복구가 통과한 이력 보존. PR #376 최종 SHA에서 영향 범위만 재검증 |
| FREE | 필터 소스 ID 정규화 | 완료 | main commit [467c9b0](https://github.com/justinhblee-prog/guardian/commit/467c9b02e45b34c82d0f00ebe1787a3624370dcb)에 대소문자 충돌 사전 거부와 소문자 artifact 정규화 및 회귀 테스트 추가. 이 완료는 해당 커밋의 변경 범위에만 적용 |
| FREE | 개발자 업데이트 확인·다운로드·설치 | 미검증 | 앱 내 공개 Dev 채널·APK 검증 로직은 통합됐으나 실제 manifest 게시 후 단말 설치 및 versionCode 상승 증거 필요 |
| LICENSE | 기존 고정 관리자 토큰 인증 | 미완료 | 서버는 GUARDIAN_ADMIN_TOKEN 문자열만 비교하고 앱은 공통 API 토큰 입력을 요구합니다. 사용자가 기대하는 계정 기반 Neon Auth 로그인과 다른 인증 체계입니다. |
| LICENSE | Neon Auth 이메일 로그인·OTP 검증 UI | 미개발 | 현재 앱에 이메일/비밀번호 로그인, 이메일 OTP 검증, 세션 복원 UI가 없습니다. |
| LICENSE | Neon Auth JWT/JWKS·관리자 권한 검증 | 미개발 | API에서 EdDSA/JWKS 서명, issuer/audience/expiry, 사용자 ID, emailVerified, role=admin, banned=false를 검증해야 합니다. |
| LICENSE | 라이선스 발급·활성화·갱신·해제 | 미검증 | API/DB 테스트 및 signer 관련 선행 검증은 존재하나, 최신 통합 코드의 운영 배포와 Android 앱 실사용 왕복 증거 필요 |
| PREMIUM | 로컬 앱 보안 검사 | 개발 | 앱 권한·서명 검사 구현이 통합 대상. 최종 통합 SHA의 에뮬레이터 동작 증거 필요 |
| PREMIUM | 보안 프로필 3종 및 종량제 네트워크 자동 전환 | 미검증 | 구현 및 이전 E2E 통과 이력은 존재. 최신 통합 SHA에서 자동 전환·opt-out·미확인 네트워크 유지 확인 필요 |
| 공통 | Graphify 코드 그래프·영향 분석 job | 완료 | PR #376 HEAD 16e0dda에서 Graphify dependency and change impact analysis 및 Build local-only code knowledge graph job 성공. Graphify-selected regression tests는 별도 queued 상태이므로 해당 테스트 결과는 아직 미검증 |
| 공통 | Android unit·lint·APK 빌드·서명/해시 | 검증 | PR #376 HEAD 16e0dda의 Android build/unit/lint 및 APK 조립 job이 실행 중. 완료 결과 전까지 통과로 판정하지 않음 |
| 공통 | 에뮬레이터 신규 설치·업그레이드·VPN/DNS E2E | 미검증 | 이전 core E2E 성공 이력은 보존. PR #376 HEAD의 runtime 결과는 아직 대기 |
| 공통 | License API·PostgreSQL 통합 검증 | 검증 | PR #376 HEAD에서 backend/API/deployment configuration tests 성공, test-license-api workflow는 실행 중 |
| Production | 운영 서명키 기반 직접 배포 APK | 미완료 | 운영 keystore/secrets와 최종 서명 APK·fingerprint·SHA-256·신규 설치/업그레이드 증거가 아직 확인되지 않음 |
| Production | 공개 Dev manifest 및 앱 내 설치 | 미검증 | 게시 workflow의 실제 공개 게시 후 앱에서 확인·다운로드·설치해야 완료 |
| 기기 수용 | Samsung 및 비삼성 실기기 | 미검증 | 에뮬레이터 결과로 대체 불가. 실기기 설치·VPN/DNS·업데이트·복구 확인 필요 |

## 병렬 실행 순서

1. FREE UI·보호·업데이트, LICENSE/ADMIN, PREMIUM을 독립 트랙으로 개발합니다.
2. 동일 파일/API/DB migration/배포 설정 충돌은 단일 통합 경로에서 해결합니다.
3. 각 변경 전 Graphify로 호출 관계·공유 상태·테스트 영향 범위를 확인합니다.
4. 변경된 통합 SHA에서 정적 검사 → API/DB → Android unit/lint/build → APK 무결성 → 에뮬레이터 설치/업그레이드 → 영향받은 E2E 순으로 진행합니다.
5. Neon 운영 배포와 실제 라이선스 수명주기, 공개 Dev 게시 및 앱 내 설치, 실기기 수용, 운영 서명 APK를 별도 관문으로 닫습니다.
6. 한 관문이 통과하면 증거 SHA·CI run·artifact hash를 기록하고 다음 관문으로 이동합니다. 이미 통과한 무관한 검증은 반복하지 않습니다.

## 범위 및 안전 제한

- Google Play 게시·결제·구독은 사용자가 제외했으므로 Android 1.0 출시 조건에서 제외합니다.
- 직접 배포 APK를 목표로 합니다.
- 운영 개인키/keystore/secret은 출력·추측·회전하지 않습니다.
- 외부 실기기 접근이나 소유자 전용 자격증명이 필요한 단계는 임의로 성공 처리하지 않습니다.
- 최종 1.0은 모든 필수 항목이 `완료`이고, 동일 최종 통합 SHA의 증거가 연결된 경우에만 완료로 판정합니다.


## 관리자 인증 근본 원인 — PR #376 HEAD에서 확인

- 앱의 관리자 화면은 현재 계정 로그인 대신 공통 API 비밀 토큰 입력을 요구합니다. AdminChannelAuthClient.kt는 /v1/admin/auth/verify에 Bearer 토큰을 보내고, GuardianAdminApiClient.kt도 동일한 정적 토큰을 사용합니다.
- 서버 license-api-runtime.mjs의 requireAdmin은 GUARDIAN_ADMIN_TOKEN과 문자열 비교만 수행합니다. Neon Auth JWT/JWKS 검증이나 계정별 역할 확인은 아직 없습니다.
- Neon Auth는 production branch에 이미 provision되어 있습니다. 이메일/비밀번호 로그인은 켜져 있고, 신규 가입은 꺼져 있으며, 이메일 검증이 필수이고 OTP 방식입니다.
- 데이터베이스의 개인정보를 노출하지 않는 집계 확인 결과: 계정 1개, 이메일 검증 완료 0개, role=admin 계정 1개, 차단 계정 0개입니다. 즉 관리자 역할은 이미 존재하지만 이메일 검증이 끝나지 않아 계정 로그인이 통과할 수 없는 상태입니다.
- 따라서 현재 실패는 단순히 사용자가 입력한 숫자/인증코드가 틀린 문제가 아닙니다. 앱과 서버가 정적 토큰 방식에 묶여 있고, 의도한 Neon Auth 계정 로그인 흐름이 아직 구현되지 않은 것이 근본 원인입니다.
- 다음 개발은 (1) Android 이메일/비밀번호 + OTP 확인 + 세션 보존, (2) API의 Neon Auth EdDSA/JWKS 검증과 issuer/audience/expiry 검사, (3) DB에서 활성·검증된 관리자 역할 재확인, (4) 라이선스 발급/회수 및 비공개 업데이트 API의 동일 권한 계약 적용 순서입니다.
- 이메일 검증을 우회하거나 운영 관리자 자격을 임의 변경하지 않습니다. 이메일 검증은 실제 인증 메일/OTP를 통해 완료되어야 합니다.

## PR #376 현재 CI 스냅샷 — commit 16e0dda27c327550470d98ebef14cd98ad8897c2

- 통과: Repository integrity and automation safety, Graphify dependency and change impact analysis, Build local-only code knowledge graph, Backend/API/deployment configuration tests, Mobile feature and regression contract audit, Inventory and gate outstanding 1.0 deliverables, Git CLI/PR baseline.
- 실행 중: Android build/unit/lint, debug APK assembly, License API workflow, Production release configuration, Windows signing-tool validation.
- 대기: Graphify-selected regression tests.
- Fail-closed 1.0 gate는 의도대로 실패했습니다. 당시 inventory는 관리자 계정 인증 blocked, 공개 Dev 게시/앱 설치 미완료, Production 서명 검증 미완료, Android runtime 대기를 보고했습니다. 이 gate 실패를 일반 CI 회귀 실패로 오인하지 않습니다.
