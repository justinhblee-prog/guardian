# Guardian Android 1.0 — 증거 기반 단일 상태표

> 기준: 2026-12-01, 현재 통합 PR #376 HEAD `35d024be770568fdba173d2b72248d44e2385503`
> 기준 main: `467c9b02e45b34c82d0f00ebe1787a3624370dcb`
> PR #376은 열려 있으며 아직 main에 병합되지 않았습니다.
> Google Play 게시·결제·구독은 사용자 결정에 따라 1.0 범위에서 제외합니다. 출시 목표는 직접 배포 APK입니다.

## 1. 상태 판정 규칙

| 상태 | 판정 기준 |
|---|---|
| 완료 | 해당 작업 범위가 구현되어 있고, 명시한 SHA에서 관련 검증 증거가 성공함 |
| 미완료 | 구현은 있으나 알려진 사용자 영향 결함 또는 완료 조건 실패가 확인됨 |
| 미개발 | 요구사항은 있으나 구현이 없음 |
| 개발 | 현재 코드 수정·구현 중 |
| 검증 | 현재 SHA에 대해 테스트가 실행 중이거나 통합 검증 중 |
| 미검증 | 필요한 증거가 없거나, 해당 작업의 실제 운영·실기기 검증이 수행되지 않음 |

상태는 전체 제품에 한 번만 붙이지 않고, 기능 범위를 나눠 각각 부여합니다. 과거 SHA에서 통과한 검증은 해당 SHA의 증거로 보존하되, 새 코드의 검증 완료로 자동 승계하지 않습니다.

## 2. 현재 통합 HEAD의 CI 증거

| 작업 | 결과 | 증거 |
|---|---|---|
| Repository integrity and automation safety | 검증 | [Engineering Orchestrator #46670332335](https://github.com/justinhblee-prog/guardian/actions/runs/46670332335), 현재 실행 중 |
| Mobile feature and regression contract audit | 검증 | 동일 run, 현재 실행 결과 대기 |
| Android build / unit tests / lint | 검증 | 동일 run, 현재 실행 결과 대기 |
| Backend / API / deployment configuration tests | 검증 | 동일 run, 현재 실행 결과 대기 |
| Graphify dependency impact analysis / selected regressions | 검증 | 동일 run, 현재 실행 결과 대기 |
| Graphify local code knowledge graph | 검증 | [Graphify #46670332397](https://github.com/justinhblee-prog/guardian/actions/runs/46670332397), 현재 실행 중 |
| License API / PostgreSQL / Neon Auth JWT tests | 검증 | [License API #46670332436](https://github.com/justinhblee-prog/guardian/actions/runs/46670332436), 현재 실행 중 |
| Android APK assemble / package / version / signer / SHA / manifest checks | 검증 | [Android APK #46670332388](https://github.com/justinhblee-prog/guardian/actions/runs/46670332388), 현재 실행 중 |
| Android emulator install / launch / VPN / DNS / UI runtime | 미검증 | APK build 후 실행 예정. 이전 run은 Settings 뒤로가기 후 종료 확인창 단계에서 실패 |
| Public Dev publish from this PR | 미검증 | PR 이벤트이므로 게시 job이 의도적으로 skipped |
| Private Dev publish from this PR | 미검증 | PR 이벤트이므로 게시 job이 의도적으로 skipped |
| Production signed APK build | 미검증 | production-release run은 별도 보호된 수동 실행·서명 산출물 검증 필요 |

### 현재 APK 빌드 증거

- 버전: `0.7.68-dev`, versionCode `4329`
- 이전 공개 Dev 기준: `0.7.67-dev`, versionCode `3976`
- APK 서명: 고정 개발 서명 인증서 fingerprint `edaeecc9e4a27e64f07d92643fb85140725083abed553f912a0dee0387fbd82c`
- Artifact: [guardian-android-debug.zip #15492759194](https://github.com/justinhblee-prog/guardian/actions/runs/46659883073/artifacts/15492759194)
- Artifact ZIP SHA-256: `0a617f5ca1a30f948a48128ca40c1a0632d2cc6086851bd242f388400a04626e`
- 이는 개발/검증 APK입니다. Production keystore로 서명한 정식 APK가 아닙니다.

## 3. 6단계 상태표 — 기능별 실제 판정

| 영역 | 작업 | 상태 | 근거 및 남은 완료 조건 |
|---|---|---|---|
| UI | 홈·하단 5개 메뉴·설정 탐색·뒤로 가기·정보 위치 | 검증 | main 커밋 `2c47e64`, `2193c8a`, `d4bb149`, `40c1a85`에서 화면 수정. 이전 runtime run에서 하단 메뉴·설정·업데이트 패널 등은 통과. 현재 HEAD runtime 결과 대기 |
| FREE | VPN 터널 시작/중지·허용 DNS·차단 DNS | 검증 | 이전 runtime run에서 터널 활성, example.com 허용, doubleclick 및 사용자 규칙 차단 통과. 현재 HEAD에서도 runtime job 진행 중 |
| FREE | 앱 제외 검색·저장·VPN 재구성 | 검증 | 이전 runtime run에서 241개 앱 인벤토리, 검색, 제외 활성/비활성 및 VPN 재구성 통과. 현재 HEAD 최종 runtime 확인 대기 |
| FREE | 업데이트 후 VPN 복구·재부팅 복구 | 검증 | 이전 runtime run에서 인플레이스 업데이트 복구 및 재부팅 후 VPN/DNS 복구 통과. 새 통합 HEAD의 재확인 대기 |
| FREE | 필터 ID 정규화 및 대소문자 충돌 거부 | 완료 | main commit [467c9b0](https://github.com/justinhblee-prog/guardian/commit/467c9b02e45b34c82d0f00ebe1787a3624370dcb), 현재 HEAD Android unit/lint 성공 |
| FREE | 필터 캐시 삭제·강제 갱신 변경분 | 검증 | PR #376에서 FilterListManager 및 FilterUpdateWorker 변경, unit/lint 성공. 새 runtime/E2E 최종 결과 대기 |
| LICENSE | 기존 고정 관리자 토큰 호환 및 공통 관리자 세션 | 검증 | 기존 토큰 경로는 마이그레이션 호환으로 유지. 새 기본 UI는 이메일 OTP 계정 인증으로 전환했으며, 기존 업데이트 채널과 라이선스 관리가 동일한 암호화 세션을 사용하도록 연결. 최신 Android CI 및 운영 왕복 검증 대기 |
| LICENSE | 계정 기반 Neon Auth Magic Link 로그인·세션 갱신·관리자 역할 검증 | 개발 | PR #376에 Magic Link 발송/검증, JWT 획득·JWKS/iss/aud/exp 서명 검증, DB의 활성·이메일 인증 관리자 역할 확인, Keystore 세션 저장·갱신을 구현. 최신 CI 및 실제 계정 왕복 검증 대기 |
| LICENSE | 앱 내 고객/라이선스 발급·목록·정지 UI/API | 검증 | GuardianAdminApiClient 및 MainActivity 관리자 화면. 계정 기반 인증 세션과 API 토큰 갱신을 연결했으며, 실제 운영 관리자 인증을 통한 발급·정지 왕복 검증 대기 |
| LICENSE | 기간형·영구 라이선스 DB/API lifecycle | 완료 | 현재 HEAD API/PostgreSQL workflow 성공. 테스트 코드에서 기간형/영구 발급, 활성화, 상태 조회, 갱신 및 expires_at NULL 확인 |
| LICENSE | 운영 RSA signer와 Android 공개키 일치 | 완료 | 현재 APK job의 live PRO signer readiness 및 proof 검증 단계 성공. 고정 지문 `8333fed0b3edb0fb910d29c076bea13ca2f6f7c8fc3dd82de24ec7a00dfdb3c3` |
| LICENSE | 현재 통합 API를 운영 Neon에 배포 | 미검증 | 운영 배포 workflow는 main 수동 실행 전용. PR 검증에서 production Neon 배포는 실행하지 않았음 |
| LICENSE | Android 앱에서 운영 발급·활성화·갱신·해제 왕복 | 미검증 | 격리된 PostgreSQL/API 테스트는 성공했으나 실제 앱과 운영 관리자 자격으로 전체 lifecycle을 확인한 증거는 없음 |
| PREMIUM | 로컬 설치 앱 권한·서명 점검 | 검증 | Scanner 구현과 단위 테스트가 현재 HEAD CI에서 통과. 이전 emulator run에서 점검 UI 진입 및 비백신 범위 안내 통과. 현재 HEAD runtime 최종 결과 대기 |
| PREMIUM | 네트워크별 보안 프로필 자동 전환·옵트아웃 | 검증 | 구현 및 unit tests 성공. 이전 emulator run에서 metered/unmetered 전환, 캐시 갱신, 기본 보안필터 유지, 옵트아웃 통과. 현재 HEAD runtime 최종 결과 대기 |
| UPDATE | 공개 Dev APK 버전·서명·SHA·manifest 생성 및 일치 | 완료 | 현재 HEAD APK job에서 `0.7.68-dev` / 4329, APK identity/signature/SHA 및 manifest 일치 검사 성공 |
| UPDATE | 공개 Dev 게시 및 앱 내 다운로드·설치 | 미검증 | PR에서는 게시 job이 skipped. 이전 runtime run에서 마지막 Stable 확인이 실패해 전체 runtime job 실패한 기록이 있음. 현재 HEAD runtime이 끝나야 최종 확인 가능 |
| UPDATE | 관리자 전용 Beta/비공개 Dev 채널 | 미검증 | 기능 및 공통 관리자 토큰 연결은 구현. 실제 관리자 인증과 비공개 게시/앱 설치 검증 미완료 |
| GRAPHIFY | 코드 그래프·변경 영향 분석·회귀 범위 선정 | 완료 | 현재 HEAD에서 Graphify graph, dependency impact, selected regression tests 모두 성공 |
| RELEASE | 운영 keystore secrets 존재 확인 | 완료 | 현재 inventory에서 네 가지 release keystore secret이 존재하는 것으로 확인. 값 자체는 조회·출력하지 않음 |
| RELEASE | 운영 서명 APK 생성·fingerprint·신규 설치/업그레이드 | 미검증 | release configuration validation 성공, 실제 production-release job은 PR에서 skipped. 운영 서명 산출물 증거 없음 |
| DEVICE | Samsung 및 비삼성 실기기 수용 | 미검증 | CI emulator는 실기기 대체 불가. Samsung 및 일반 Android 실기기에서 VPN/DNS·업데이트·복구 확인 필요 |

## 4. 관리자 인증에 대한 정정 — 근본 원인과 범위

- 현재 서버 `license-api-runtime.mjs`의 `requireAdmin`은 Authorization Bearer 값과 서버 `GUARDIAN_ADMIN_TOKEN`을 비교합니다.
- Android `AdminChannelAuthClient`는 `/v1/admin/auth/verify`에 Bearer 토큰을 보내고, `GuardianAdminSessionStore`는 토큰을 Android Keystore AES-GCM으로 암호화해 저장합니다.
- `MainActivity` 관리자 화면과 비공개 업데이트 채널은 동일한 공통 관리자 토큰을 사용하도록 구현되어 있습니다.
- 현재 구현은 계정 기반 Neon Auth가 아닙니다. 따라서 앞서 Neon Auth 계정의 이메일 검증 상태를 현재 토큰 불일치의 직접 원인이라고 설명한 것은 근거가 부족한 잘못된 결론입니다. 해당 설명은 철회합니다.
- 다만 프로젝트의 `LICENSE_ISSUANCE_KO.md`는 계정 기반 로그인/세션을 1.0 미완료로 명시합니다. 따라서 기존 고정 토큰 인증의 사용자 보고 문제와 계정 기반 인증 미개발은 별개의 항목으로 관리해야 합니다.
- 서버 secret 원문은 접근하거나 출력하지 않았습니다. 실제 입력 토큰과 운영 secret의 일치 여부는 운영 인증 왕복 테스트 없이 확정할 수 없습니다.

## 5. 이전 emulator run의 실제 결과 — 통과와 실패를 분리

- [Android runtime run #46450631700](https://github.com/justinhblee-prog/guardian/actions/runs/46450631700)은 전체적으로 실패했습니다. 따라서 이 run 전체를 성공으로 기록하지 않습니다.
- 다만 로그에서 다음 세부 시나리오는 통과했습니다: 앱 실행 및 메뉴 탐색, 앱 제외 검색/저장, VPN 터널, 허용 DNS와 광고 도메인 차단, 업데이트 후 VPN 복구, PubMatic 차단, Premium 네트워크 자동 전환 및 옵트아웃, 권한/서명 점검 화면, 회전 후 사용자 규칙 보존, 설정/업데이트 UI, 전경 앱 자동 일시중지·재개, 재부팅 후 VPN 복구.
- 최종 실패 지점은 재부팅 후 Stable 업데이트 확인이 유효한 최신 버전 응답 또는 복구 가능한 네트워크 시간 초과 상태에 도달하지 못한 것이었습니다. 따라서 보호 엔진이 전부 실패한 것도 아니고, 전체 앱 E2E가 통과한 것도 아닙니다.
- 이 실패를 수정한 후속 코드가 PR #376에 포함되어 있으며, 현재 HEAD runtime run `46659883073`은 별도로 실행 중입니다.

## 6. 1.0 completion gate가 실패한 이유

[Remaining Work run #46659882939](https://github.com/justinhblee-prog/guardian/actions/runs/46659882939)의 fail-closed gate 로그는 다음을 기록했습니다.

- 관리자 계정 인증: `blocked` — 현재 코드에서 계정 기반 Neon Auth JWT/JWKS 검증이 구현되지 않았기 때문입니다. 기존 Bearer 인증 코드 자체가 없다는 뜻은 아닙니다.
- 공개 Dev: 기존 공개 release는 있으나 현재 통합 HEAD의 APK/manifest는 main 게시 전입니다.
- Production signing: 네 가지 운영 keystore secret 존재, 수동 production signed build 및 fingerprint 검증은 아직 미실행.
- Android runtime: inventory 시점에 대기 중이었습니다. 이후 현재 HEAD의 build/unit/lint/Graphify/API jobs는 성공했으며 emulator runtime은 별도 진행 중입니다.
- License API, Engineering, Graphify가 inventory 순간 `in_progress`로 기록된 것은 병렬 workflow가 완료되기 전에 상태를 조회했기 때문입니다. 이후 해당 workflow들은 성공했습니다. 따라서 inventory 시점의 `in_progress`를 최종 실패로 취급하지 않습니다.

## 7. 출시 범위와 남은 관문

1. 현재 HEAD emulator runtime을 끝내고, 실패하면 마지막 실패 단계만 수정합니다.
2. 관리자 인증은 기존 공통 토큰 입력/검증 실패를 재현해 401·403·503을 구분하고, 계정 기반 인증 요구사항과 통합 계약을 구현합니다. 두 방식을 같은 기능으로 취급하지 않습니다.
3. 현재 통합 API 변경을 main에 안전하게 통합한 뒤, 보호된 수동 Neon deploy를 실행하고 `/ready` 및 signer proof를 확인합니다.
4. 앱에서 운영 관리자 인증, 테스트 라이선스 발급, 고객 앱 활성화·상태·갱신·해제를 왕복 검증합니다.
5. 현재 통합 버전의 공개 Dev APK/manifest를 main에서 게시하고 앱 내 확인·다운로드·서명 검증·설치까지 확인합니다.
6. 운영 keystore로 직접 배포 APK를 만들고 fingerprint, versionCode, SHA-256, 신규 설치와 인플레이스 업그레이드를 검증합니다.
7. Samsung 및 비삼성 실기기에서 VPN/DNS, 앱 업데이트, 재부팅 복구를 확인합니다.

Google Play, Play Billing, 구독·스토어 게시, Windows 앱은 이번 Android 1.0 출시 완료 게이트에 포함하지 않습니다.

## 8. 근거 링크

- 통합 PR: https://github.com/justinhblee-prog/guardian/pull/376
- 상태 관리 문서: https://github.com/justinhblee-prog/guardian/blob/integration/guardian-1.0-full-verification-20261201/docs/GUARDIAN_1_0_STATUS_KO.md
- License issuance contract: https://github.com/justinhblee-prog/guardian/blob/integration/guardian-1.0-full-verification-20261201/server/license-api/LICENSE_ISSUANCE_KO.md
- Android parallel workflow: https://github.com/justinhblee-prog/guardian/blob/main/docs/GUARDIAN_PARALLEL_WORKFLOW_KO.md
- Remaining work workflow: https://github.com/justinhblee-prog/guardian/blob/integration/guardian-1.0-full-verification-20261201/.github/workflows/guardian-1.0-remaining-work.yml
