# Guardian Android 1.0 — 단일 상태표

> 기준: 2026-12-01
> 통합 PR #376 HEAD: `9139a01216add4992ec2bc3237038ca686c0f0ec`
> 대상 main: `467c9b02e45b34c82d0f00ebe1787a3624370dcb`
> PR #376은 열려 있으며 아직 main에 병합되지 않았습니다.
> 출시 목표는 직접 배포 Android APK입니다. Google Play 게시·Billing·구독 및 Windows 앱 출시는 1.0 범위에서 제외합니다.

## 1. 상태 판정 규칙

| 상태 | 판정 |
|---|---|
| 완료 | 구현 및 해당 SHA의 관련 검증 증거가 모두 성공 |
| 미완료 | 구현은 있으나 알려진 결함 또는 완료 조건 실패 |
| 미개발 | 요구사항은 있으나 구현이 없음 |
| 개발 | 구현·수정 작업 중 |
| 검증 | 해당 SHA의 테스트·통합 검증 실행 중 |
| 미검증 | 실제 운영·설치·실기기 증거가 아직 없음 |

이미 통과한 검증은 증거로 보존하고 다시 반복하지 않습니다. 새 변경의 영향 범위만 Graphify가 선정한 회귀 범위로 확인합니다.

## 2. 최신 CI 실행

| 기능 | 최신 실행 | 현재 상태 |
|---|---|---|
| Android build / unit / lint / APK | [#46673221672](https://github.com/justinhblee-prog/guardian/actions/runs/46673221672) | 대기 |
| License API / Neon Auth JWT | [#46673221732](https://github.com/justinhblee-prog/guardian/actions/runs/46673221732) | 대기 |
| Graphify code graph / impact analysis | [#46673221676](https://github.com/justinhblee-prog/guardian/actions/runs/46673221676) | 대기 |
| Engineering Orchestrator | [#46673222048](https://github.com/justinhblee-prog/guardian/actions/runs/46673222048) | 대기 |
| 1.0 remaining-work gate | [#46673222139](https://github.com/justinhblee-prog/guardian/actions/runs/46673222139) | 대기 |
| Signed filter distribution | [#46673221696](https://github.com/justinhblee-prog/guardian/actions/runs/46673221696) | 대기 |
| Production release validation | [#46673222125](https://github.com/justinhblee-prog/guardian/actions/runs/46673222125) | 대기 |

직전 Android 실행 [#46671142980](https://github.com/justinhblee-prog/guardian/actions/runs/46671142980)은 Android unit tests, lint, 개발 서명 검증, APK 생성까지 통과했습니다. Emulator runtime job은 완료되지 않아 통과로 판정하지 않습니다. 직전 License API 실행 [#46672049170](https://github.com/justinhblee-prog/guardian/actions/runs/46672049170)은 Neon Auth JWT 검증을 포함한 API 테스트에 성공했습니다. 현재 HEAD에는 Magic Link 로그인 UI와 세션 쿠키 갱신 변경이 포함되어 최신 CI를 다시 실행 중입니다.

## 3. 기능별 1.0 상태

| 영역 | 작업 | 상태 | 근거 / 남은 완료 조건 |
|---|---|---|---|
| UI | 홈·하단 5개 메뉴·설정·뒤로 가기·정보 배치 | 검증 | 기존 UI 수정 커밋 및 이전 emulator 세부 시나리오 통과 기록 보존. 최신 runtime 최종 확인 대기 |
| FREE | VPN 터널·허용 DNS·차단 DNS | 검증 | 이전 emulator에서 터널, 정상 DNS, 광고 도메인 차단 통과. 최신 통합 runtime 대기 |
| FREE | 앱 제외 검색·저장·VPN 재구성 | 검증 | 이전 emulator에서 앱 인벤토리·검색·제외 저장 및 VPN 재구성 통과. 최신 runtime 대기 |
| FREE | 업데이트·재부팅 후 VPN 복구 | 검증 | 이전 세부 복구 시나리오 통과. 최신 통합 runtime 대기 |
| FREE | 필터 ID 정규화·대소문자 충돌 방지 | 완료 | main의 [467c9b0](https://github.com/justinhblee-prog/guardian/commit/467c9b02e45b34c82d0f00ebe1787a3624370dcb)을 통합 브랜치에 동기화. 필터 배포 CI 재검증 대기 |
| FREE | 필터 캐시·강제 갱신 변경분 | 검증 | Android 코드·unit/lint 반영. 필터 distribution 및 runtime 회귀검증 대기 |
| LICENSE | 계정 기반 Neon Auth Magic Link 로그인 | 검증 | 앱의 링크 발송·링크 검증·JWT 취득 구현. 운영 Magic Link 플러그인 활성화 완료. 최신 Android/API CI 및 실계정 왕복 대기 |
| LICENSE | 관리자 역할·이메일 인증·정지 상태 검증 | 검증 | 서버가 JWT 서명/JWKS, issuer, audience, 만료, UUID subject 확인 후 DB의 admin role·emailVerified·banned 상태를 매 요청 확인. 최신 API CI 대기 |
| LICENSE | 공통 관리자 세션·비공개 업데이트 채널 | 검증 | 세션 쿠키/JWT를 Android Keystore AES-GCM으로 저장하고 각 관리자 API 요청 전에 JWT 갱신. 최신 Android CI 대기 |
| LICENSE | 앱 내 라이선스 발급·목록·정지 UI/API | 검증 | 관리자 API client 및 화면 구현, Magic Link 세션과 연결. 실제 운영 계정으로 발급·정지 왕복 대기 |
| LICENSE | 기간형·영구 라이선스 DB/API lifecycle | 완료 | 직전 License API/PostgreSQL 테스트 성공. 기간형·영구 entitlement, 활성화·조회·갱신 테스트 통과 |
| LICENSE | RSA signer / Android 공개키 정합성 | 완료 | 직전 APK workflow의 live signer readiness 및 public-key proof 통과 |
| LICENSE | 최신 API 운영 Neon 배포 | 미검증 | 운영 배포는 main의 보호된 배포 절차에서 수행해야 함 |
| LICENSE | 실제 앱의 운영 라이선스 발급·활성화·갱신·해제 | 미검증 | 격리 테스트는 통과했으나 실제 앱/운영 API 전체 lifecycle 증거가 없음 |
| PREMIUM | 로컬 앱 권한·서명 점검 | 검증 | Scanner 및 unit tests 구현. 최신 Android/runtime 검증 대기 |
| PREMIUM | 네트워크 보안 프로필 자동 전환·옵트아웃 | 검증 | 구현 및 unit tests 통과 기록 보존. 최신 Android/runtime 검증 대기 |
| UPDATE | 개발 APK 버전·서명·SHA·manifest 생성 | 검증 | 직전 개발 APK build 검사 통과. 최신 HEAD에서 재확인 중 |
| UPDATE | 공개 Dev 게시·앱 내 확인·다운로드·설치 | 미검증 | PR에서는 publish가 의도적으로 skipped. main 게시 후 앱 내 설치/업그레이드 확인 필요 |
| UPDATE | Beta/비공개 Dev 게시·설치 | 미검증 | 공통 관리자 세션 연결은 구현. 실계정 인증 및 비공개 게시/설치 증거 필요 |
| GRAPHIFY | 코드 그래프·영향 분석·회귀 범위 선정 | 검증 | CI workflow에 그래프 생성, 변경 영향 분석, 선택 회귀 테스트 통합. 최신 HEAD 실행 대기 |
| RELEASE | 운영 서명 secret 존재 확인 | 완료 | CI inventory에서 필요한 운영 signing secrets 존재 확인. secret 값은 조회·출력하지 않음 |
| RELEASE | 운영 서명 APK·fingerprint·설치/업그레이드 | 미검증 | production release validation은 별도 보호된 release 절차. 실제 signed APK 산출물 검증 필요 |
| DEVICE | Samsung 및 비삼성 실기기 | 미검증 | Emulator는 실기기 대체 불가. Galaxy Z Fold7 및 일반 Android 실기기에서 VPN/DNS·업데이트·복구 확인 필요 |

## 4. 관리자 인증 — 실제 운영 구성과 구현

- 운영 Neon Auth에는 기존 관리자 계정이 존재하고 `admin` 역할이 설정되어 있습니다. 계정은 이메일 미인증 상태였고 credential password가 설정되어 있지 않았습니다. 따라서 사용자가 고정 토큰을 생성하거나 전달받는 절차 대신 Magic Link 로그인을 채택했습니다.
- 운영 Neon Auth Magic Link 플러그인을 활성화했습니다: `enabled=true`, `disable_sign_up=true`, 만료 10분. 신규 가입은 차단되어 있습니다. 이메일 발송은 이미 설정된 Neon shared email provider를 사용합니다.
- 앱은 관리자 이메일로 Magic Link를 요청하고, 이메일에서 링크 전체 URL을 복사해 앱에 붙여넣도록 구현했습니다. 링크를 먼저 브라우저에서 열면 일회용 링크가 소비될 수 있으므로 앱에 먼저 붙여넣어야 합니다.
- 앱은 Magic Link를 서버에 검증시켜 세션 쿠키를 받고, `/token`에서 JWT를 가져옵니다. 쿠키/JWT는 Android Keystore AES-GCM으로 저장하고 관리자 요청 전 JWT를 갱신합니다.
- 서버는 Ed25519 JWT 서명과 JWKS, issuer, audience, exp, subject를 확인한 뒤 DB에서 현재 관리자 역할·이메일 인증·정지 여부를 재확인합니다. 기존 `GUARDIAN_ADMIN_TOKEN` 방식은 마이그레이션 호환용으로 유지하되 신규 Android 로그인에서 요구하지 않습니다.
- 실제 이메일 수신·링크 검증·운영 관리자 권한 확인·앱 내 라이선스 발급은 아직 실행하지 않았습니다. 이 왕복 검증이 통과해야 관리자 인증을 완료 처리합니다.

## 5. 이전 Emulator 실패 기록

[이전 Android runtime run #46450631700](https://github.com/justinhblee-prog/guardian/actions/runs/46450631700)은 전체 실패입니다. 통과한 세부 시나리오(VPN/DNS, 앱 제외, 일부 Premium 동작, 업데이트 후 VPN 복구 등)는 개별 통과 기록으로 보존합니다. 최종 Stable 업데이트 확인과 이후 종료 확인 흐름에서 실패했으므로 전체 E2E 성공으로 기록하지 않습니다. 진단 artifact에서 실제 화면이 FAQ AlertDialog에 남아 있음을 확인했습니다. 원인은 앱의 종료 UI가 아니라 테스트 helper가 `dismiss` 명령을 지원하지 않아 FAQ의 `닫기` 버튼을 누르지 못한 것입니다. `android_navigation_compat.py dismiss`를 구현하고 AlertDialog button1 우선 선택 단위 테스트 3개를 추가했습니다. 최신 runtime에서 이 테스트 수정 후 종료 확인 흐름을 재검증합니다.

## 6. 남은 1.0 출시 관문

1. 최신 HEAD Android/API/Graphify/filter CI 완료 및 실패 항목만 수정
2. Emulator runtime에서 앱 설치·VPN/DNS·UI·업데이트·재부팅 복구 완료
3. 운영 계정으로 Magic Link 수신 → 앱 내 검증 → 관리자 권한 확인 → 테스트 라이선스 발급/정지 왕복 완료
4. 최신 API를 운영 Neon에 배포하고 `/ready`, signer proof 확인
5. main에서 공개 Dev APK/manifest 게시 후 앱 내 업데이트 확인·다운로드·설치·업그레이드 확인
6. 운영 keystore로 직접 배포 APK를 만들고 fingerprint, versionCode, SHA-256, 신규 설치 및 인플레이스 업그레이드 확인
7. Samsung 및 비삼성 실기기에서 VPN/DNS와 복구 확인

Google Play, Play Billing, 구독·스토어 게시 및 Windows 앱 출시는 이 Android 1.0 완료 관문에 포함하지 않습니다.

## 7. 근거 링크

- 통합 PR: https://github.com/justinhblee-prog/guardian/pull/376
- License issuance contract: https://github.com/justinhblee-prog/guardian/blob/integration/guardian-1.0-full-verification-20261201/server/license-api/LICENSE_ISSUANCE_KO.md
- Graphify workflow: https://github.com/justinhblee-prog/guardian/blob/integration/guardian-1.0-full-verification-20261201/.github/workflows/graphify-code-graph.yml
- Remaining work workflow: https://github.com/justinhblee-prog/guardian/blob/integration/guardian-1.0-full-verification-20261201/.github/workflows/guardian-1.0-remaining-work.yml
