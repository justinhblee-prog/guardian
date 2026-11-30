# Guardian Android 1.0 — 잔여 작업 및 실행 기준

> 갱신: 2026-11-20 (KST)  
> 단일 출시 판정: [Issue #141](https://github.com/justinhblee-prog/guardian/issues/141)  
> 세부 트랙: [#142 Android 보호 엔진](https://github.com/justinhblee-prog/guardian/issues/142) · [#143 필터/라이선스 계약](https://github.com/justinhblee-prog/guardian/issues/143) · [#144 Production 배포](https://github.com/justinhblee-prog/guardian/issues/144)

## 1. 범위 고정

Android 1.0은 Issue #141의 필수 항목만 완료 기준으로 사용합니다. 추가 대시보드, 광범위한 UI 꾸미기, 출시 후 확장 기능을 출시 조건에 계속 추가하지 않습니다. 보안 결함, 데이터 손상, VPN/DNS 보호 및 복구 실패만 예외적으로 필수 범위에 포함합니다.

작업 트랙은 서로 독립적으로 병렬 진행합니다.

| 트랙 | 담당 및 경계 | 완료 증거 |
|---|---|---|
| A. Android 앱/보호 엔진 | 저장소에서 가능한 코드 분석·수정·단위 테스트·lint·에뮬레이터 테스트 | commit, CI 결과, 에뮬레이터 증거 |
| B. 필터 배포/앱 라이선스 계약 | 앱 코드의 검증·갱신 계약은 개발 트랙에서 처리. 운영키·고객 발급 정책·실제 노트북 DB 운영은 사용자와 별도 병행 | 서명/해시/캐시 테스트, 실제 API 연동 증거 |
| C. Production 배포 | release workflow, 버전/서명 검증, 산출물 및 설치 문서 준비 | 운영키 서명 APK/AAB, signer fingerprint, SHA-256, 설치/업그레이드 검증 |
| D. 외부 실기기 수용 | 실제 Android/Samsung 기기 및 사용자의 재현 로그가 필요한 부분 | 실제 기기 버전·오류 로그·VPN/DNS·복구 결과 |

## 2. 현재 확인된 증거와 제한

### Android 보호 엔진
- Main Android workflow는 unit tests, lint, debug APK build, 에뮬레이터 설치/업그레이드 및 VPN/DNS E2E를 수행하도록 구성되어 있습니다.
- PR #205의 테스트 기록에는 앱 제외, DNS 허용/차단, 앱 업데이트 후 VPN 복구, 선택 앱 실행 중 자동 일시중지/재개 및 Home 보호 시작/중지가 포함되어 있습니다.
- PR #205에서 고객지원 UI acceptance가 Settings의 이전 스크롤 위치 때문에 실패한 이력이 있고, head에는 Settings 상단 복귀를 추가한 수정 커밋 `d8b1d0f1f676555163f802a33650eb2be796cdc4`가 포함되어 있습니다. 이 수정 이후 최신 PR head의 CI 성공은 별도 확인되지 않았습니다.
- Samsung 실기기의 `Library file not found` 원인은 미확정입니다. 기존 APK 조사에서는 앱 자체 JNI/native library 누락이 확인되지 않았으나, 실제 단말의 privacy-filtered GuardianProtection stack summary가 있어야 호출자를 특정할 수 있습니다.
- 에뮬레이터 테스트 성공을 Samsung 실기기 수용 완료로 취급하지 않습니다.

### 필터 배포
- `server/filter-distribution/sources.example.json`의 7개 예시 원본은 모두 `redistributionApproved=false`, 승인 참조 빈 값입니다.
- 원본별 재배포 권리 근거를 확인하기 전에는 승인값을 바꾸거나 상용 필터 데이터를 게시하지 않습니다.
- 필터 배포 브랜치 `guardian-filter-data`는 2026-11-20 저장소 branch 검색에서 확인되지 않았습니다.

### License API — 서버 측 검증 완료, 운영 협업은 별도
2026-11-20 사용자가 노트북에서 수행한 결과:
- Docker API 및 PostgreSQL 컨테이너 healthy.
- 로컬 및 Tailscale HTTPS `/ready` HTTP 200, DB 및 signer ready.
- QA 발급 → 기기 활성화 및 signed entitlement → active 조회 → refresh → 기기 해제 → Free 상태 확인 → QA 라이선스 회수 흐름 통과.
- 이 증거는 서버/DB lifecycle 계약 검증입니다. Android 실기기 연결, 결제 webhook, 삼성 실결제 또는 상용 판매는 검증하지 않습니다.
- 이후 운영키 발급/백업, 고객 상품 정책, 관리자 발급 절차, 결제 연동은 Android 코드 작업과 분리해 사용자와 노트북에서 진행합니다. 이미 통과한 서버 lifecycle 테스트를 반복하지 않습니다.

### Production 배포
- Android Gradle 설정은 운영 keystore와 서비스 endpoint/public key 설정이 없으면 Release APK/AAB 조립을 거부하도록 되어 있습니다.
- Production release workflow의 ephemeral signer는 설정 검증용이며 사용자 소유 Production 서명키가 아닙니다.
- 실제 운영 keystore/secrets가 제공되지 않았으므로 Production APK/AAB, signer fingerprint 및 production checksum은 아직 없습니다.
- Debug APK와 임시 서명 검증 APK를 정식 배포 산출물로 취급하지 않습니다.

## 3. Android 1.0 필수 완료 체크

- [ ] 실제 기기에서 VPN 보호 시작/중지 및 서비스/앱 재시작 복구
- [ ] 실제 기기에서 허용 DNS 응답, 차단 DNS 차단, 카운터 일관성
- [ ] 사용자 규칙 저장·화면 회전·앱 재시작 후 보존 및 VPN 적용
- [ ] 필터 다운로드, 서명/해시 검증, 캐시 및 업데이트 실패 시 마지막 정상 캐시 유지
- [ ] 승인된 원본만 Production 필터 배포
- [ ] 앱에서 실제 License API HTTPS 연결, signed entitlement 검증, 기기 등록/갱신/정지
- [ ] 사용자 소유 운영키로 Production Release APK 생성
- [ ] APK package ID, version, signer fingerprint 및 SHA-256 검증
- [ ] 신규 설치/업그레이드 및 핵심 회귀 테스트
- [ ] 한국어 설치·복구·제한사항 문서 최신화

## 4. 병렬 진행 규칙

1. 저장소 접근으로 해결 가능한 코드/문서/CI 작업은 별도 승인 대기 없이 수행합니다.
2. 동일 파일/API 계약 변경은 충돌 방지를 위해 순차 처리하고, 독립 파일 작업은 병렬 처리합니다.
3. 라이선스 고객 운영·운영키 생성은 사용자와 별도 세션/노트북에서 진행하며 Android 코드 트랙을 막지 않습니다.
4. 사용자 기기 로그, 권리자 재배포 승인, 운영 서명키처럼 외부에서만 얻을 수 있는 증거는 외부 blocker로 유지합니다.
5. GitHub Actions billing, runner, usage 설정 변경이나 유료 리소스 사용은 하지 않습니다.
6. 성공 판정에는 commit/CI/실제 산출물/기기/서버 증거를 연결합니다. 확인하지 못한 결과를 완료로 표시하지 않습니다.

## 5. Windows 순서

Android 1.0 출시 필수 조건이 닫힌 뒤 Windows 보호 엔진과 설치 패키지를 진행합니다. Android 출시 차단과 무관한 Windows 작업을 Android 범위에 끌어오지 않습니다.

## 2026-11-20 최신 저장소 확인 — main `ef0d75e7551477e9aa2d3b004d14bf867249302a`

- Git 자동화 관련 workflow: [Guardian Git CLI Automation #8](https://github.com/justinhblee-prog/guardian/actions/runs/44709774724), [Git Consistency Gate #5](https://github.com/justinhblee-prog/guardian/actions/runs/44709774731), [Event-Driven Continuation #923](https://github.com/justinhblee-prog/guardian/actions/runs/44710914353) 모두 성공.
- 최신으로 확인된 Android APK workflow #1621은 성공했지만 head SHA가 `25a5dbaf9ba9baea0c421f2e8d9fec953a156b17`입니다. 현재 main `ef0d75e7` 빌드가 아니므로 현재 main 산출물의 검증으로 간주하지 않습니다. 해당 run의 artifact는 debug APK ZIP ID `14616472344`, final verification ID `14617700552`입니다.
- 현재 main과 PR #205 head의 비교 결과: PR head는 59 commits ahead / 62 commits behind로 diverged. PR을 그대로 병합하면 main의 관리자 고객 검색/고객 연결 발급 흐름이 사라질 위험이 확인되어 PR 대화에 통합 주의사항을 기록했습니다. 고객지원 기능은 main의 고객 관리 기능을 보존하는 방식으로 재통합해야 합니다.
- PR #202는 emulator verification script 충돌, PR #75는 광범위한 브랜치 divergence와 충돌로 미통합 상태입니다. 충돌 브랜치에 force-push하지 않았습니다.
- 운영 차단 항목은 여전히 실기기 Samsung 검증, 필터 원본 재배포 권리 승인 및 배포 브랜치, 사용자 소유 production signing key/secrets, 실제 결제 webhook 검증입니다. Debug APK 성공은 이 항목들을 대체하지 않습니다.
- 다음 CI 판정은 이 문서 변경이 반영된 새 commit SHA에서 Android workflow가 실제로 실행·완료된 뒤 기록합니다.

## 2026-11-20 고객지원·라이선스 운영 통합 (PR #220)
- 기존 PR #205는 현재 main보다 72개 커밋 뒤처진 상태여서 직접 병합하지 않았다. 최신 main에서 새 통합 브랜치를 만들고 고객 디렉터리/고객 연결 라이선스 기능을 보존한 채 지원센터 변경을 재적용했다.
- Android Settings 고객지원 FAQ, 문의 접수, 접수번호+비밀코드 기반 답변 조회 UI를 추가했다. 문의 내용과 선택 이메일만 서버로 전송하며 진단정보는 자동 첨부하지 않는다.
- License API에 문의 생성/비밀 조회/관리자 목록·답변 API, 임의 비밀코드의 SHA-256 저장, 공통 IP rate-limit bucket을 추가했다.
- 기존 DB 업그레이드 스크립트는 002 rate-limit, 003 support-ticket, 004 customer migration을 순서대로 적용하고 사전 백업 및 /ready 확인을 수행하도록 구성했다.
- 라이선스 7/30/90/365일 프리셋과 서버측 기간 일치 검증, 발급 감사 metadata를 통합했다. Lifetime은 계속 미지원이다.
- PR #220 License API Node/PostgreSQL 통합, Docker 설정, PowerShell 파서 검증과 Git consistency gate는 통과했다. Android 에뮬레이터/지원 UI 및 secrets 없는 Production Release 검증은 별도 CI 완료 전까지 미확정이다.
- 실제 노트북 DB migration, 운영 서버 배포, 실사용자 이메일 발송, 실기기 지원 UI 검증은 수행하지 않았다.


## 2026-11-21 Android 진단 개선 및 최신 main 검증

- PR #226/#227을 main에 반영했습니다. PR #227 merge commit: `bd2668928ea6985e0ce710fc5d230be39682f371`. 긴 wrapper 예외가 진단 프레임 예산을 독점하지 않도록 cause chain별로 제한된 stack frame을 배분하며, 긴 wrapper 뒤의 `FileNotFoundException` 등 root cause frame이 보존되는 회귀 테스트를 추가했습니다.
- PR #227 CI run [44785653107](https://github.com/justinhblee-prog/guardian/actions/runs/44785653107): Android unit tests, lint, APK assembly/evidence, backend/API, repository integrity 및 engineering verification 성공.
- main Engineering Orchestrator [44786165634](https://github.com/justinhblee-prog/guardian/actions/runs/44786165634): 성공. Android unit/build/lint, backend/API/deployment, repository integrity 및 aggregate decision 통과.
- main Android APK workflow [44786165624](https://github.com/justinhblee-prog/guardian/actions/runs/44786165624): 최신 main SHA `bd266892...`에서 실행 중. 마지막 확인 시 unit tests 성공, lint 및 이전 dev APK 업그레이드 fixture 진행 중이며, 이 run의 최종 APK/emulator 결과는 아직 미확정.
- 별도 Android run [44785000260](https://github.com/justinhblee-prog/guardian/actions/runs/44785000260)은 완료 success이며 emulator install/launch 및 VPN DNS E2E 성공. 단, head SHA는 `bdb63e201f1e7aa0cc92a322e93c4c206e21f816`로 현재 main SHA와 다르므로 최신 main 검증으로 대체하지 않습니다.
- main 개발 APK `0.7.34-dev` (versionCode 47)은 별도 artifact에서 다운로드 및 SHA-256 검증 후 사용자에게 전달했습니다. 이는 debug/dev 서명 APK이며 Production release가 아닙니다.
- 실기기 Samsung `Library file not found`는 여전히 미확정입니다. 새 진단은 실제 단말에서 발생한 root cause frame을 보존하기 위한 개선이며, 단말 로그 없이 원인을 해결했다고 주장하지 않습니다.


## 2026-11-30 업데이트 — Lifetime/Neon 운영 스키마 및 Android 검증

- PR #362 브랜치 `feat/guardian-lifetime-license-admin-app-20261130`의 최신 기능은 관리자 Android 화면의 영구 상품(기간 0일), 서버의 `expires_at=NULL`, 짧은 서명 토큰 갱신 및 만료 상태 표시를 포함합니다. 이 문서의 2026-11-20 섹션에 적힌 “Lifetime은 계속 미지원”은 당시 상태이며 현재 구현에는 해당하지 않습니다.
- Guardian License API run `46297183269`에서 격리 PostgreSQL 기반 테스트 102/102 통과, skip 0. `perpetual license can activate, refresh, and report active without an expiry date` 통합 테스트도 통과했습니다.
- Neon 운영 DB는 읽기 전용으로 확인했으며 `licenses.expires_at`은 아직 `NOT NULL`이고 Google Play 구매/RTDN 테이블이 없습니다. 따라서 운영 Lifetime/Google Play 발급은 migration `007_google_play_billing.sql` 및 `008_perpetual_licenses.sql` 적용 전까지 차단 상태입니다. 운영 DB에는 아직 migration이나 데이터 변경을 하지 않았습니다.
- 보호된 main 전용 수동 Neon 배포 workflow에 migration 002~008 적용 및 `is_nullable=YES` 검증을 추가했습니다. PR #362가 Draft인 동안에는 운영 migration/Function 배포/토큰 교체를 수행하지 않습니다.
- Android APK `0.7.66-dev` (versionCode 79)는 build/unit tests/lint/package/signature/filter asset checks를 통과했고 artifact ZIP을 독립적으로 해시 검증했습니다. API 35 에뮬레이터 설치·실행, VPN/DNS E2E 및 responsive UI 결과는 Android APK workflow `46297183081`의 최종 완료 후 기록합니다. Debug APK는 Production release 또는 실기기 수용 완료가 아닙니다.
- Production DB migration, live `/ready`/signer proof, 실기기 Samsung `Library file not found`, 운영 서명키 APK/AAB, 필터 재배포 권리 승인 및 결제 실거래는 별도 완료 조건입니다.


## 2026-11-30 추가 검증 — PR #362 / Android runtime run 46391860357

- 커밋 `3a8cb81d97b393ce15af37551890551fb62efc09`, PR #362 Draft 상태에서 Android workflow 전체가 success로 종료됐다. 빌드/unit/lint와 API 35 에뮬레이터 설치·업그레이드·실행·VPN/DNS E2E가 모두 통과했다.
- 런타임 로그에서 확인: 기존 Dev APK versionCode 3976에서 후보 APK 4010으로 in-place 설치, VPN 자동 복구, 허용 DNS 응답, 광고 도메인 차단, PubMatic 차단 카운트, foreground 앱 진입/복귀 시 VPN 일시중지·재개, Home 보호 시작/중지, 기기 재부팅 후 VPN 복구, 필터 프로필 전환/캐시 갱신, 앱 제외 저장/적용, 화면 회전 후 규칙 보존, tablet rail 및 compact bottom navigation.
- 이 결과는 API 35 에뮬레이터 기준이다. Samsung 실기기에서 보고된 `Library file not found`는 별도 실기기 로그가 없어 해결 완료로 판정하지 않는다.
- 검증 APK: `0.7.67-dev`, versionCode `4010`, package `com.guardian.adblock`, APK SHA-256 `5efe22c66ed22cd9eebaf701f3e488a671bef12e8dddd1f23b3c72236a744600`, APK signing certificate SHA-256 `edaeecc9e4a27e64f07d92643fb85140725083abed553f912a0dee0387fbd82c`. Artifact ZIP SHA-256 `622c8ceef52f7587396c9f471219dfbb797c6d4c6341dc05b39e406a7a9b39bf`. APK는 Debug 서명본이며 Production 배포본이 아니다.
- 이전 Dev APK에서 후보 APK로 업그레이드하는 에뮬레이터 테스트는 통과했다. 다만 현재 후보의 versionName이 이전 APK와 동일하게 `0.7.67-dev`이고 versionCode만 3976→4010으로 증가하므로, 다음 버전 작업에서는 사용자에게 보이는 버전 문자열도 올려야 한다.
- 인앱 업데이트 게시 job 두 개는 PR 이벤트 및 main 전용 게시 조건 때문에 skipped였다. 운영 `guardian_update_manifests`는 0건이므로 운영 업데이트 피드 게시/앱 내 업데이트 검색은 여전히 미완료다. PR #362는 Draft/미병합 상태를 유지한다.
- 운영 DB 읽기 전용 집계: licenses 1건, perpetual(`expires_at IS NULL`) 0건. 영구 라이선스 코드와 격리 PostgreSQL 테스트는 있으나 운영 영구 발급·활성화 E2E는 없다.
- Production signer 공개키 불일치는 여전히 해결되지 않았다. 기존 운영키 회전이나 운영 비밀값 변경은 하지 않았다. 실제 Samsung 실기기, 운영 signer 검증, 인앱 업데이트 게시, 실제 PRO/Lifetime 발급·활성화, 운영 서명 Release APK/AAB는 Android 1.0 출시 차단 항목으로 유지한다.


## 2026-11-30 추가 검증 — PR #362 / Dev 0.7.68 및 운영 차단 원인 재확인

- PR #362 브랜치 최신 커밋은 `062b3e6376b0ee98c4c093782cdf89b0a86b338d`이며 Draft/open 상태, 미병합이다.
- Android APK workflow [46404510820](https://github.com/justinhblee-prog/guardian/actions/runs/46404510820)에서 단위 테스트, lint, 공유 DNS 필터 파일, 패키지 식별, Dev 서명 인증서 검증 및 APK/source ZIP 패키징이 통과했다. 현재 APK는 `0.7.68-dev`, versionCode `4023`, package `com.guardian.adblock`, APK SHA-256 `6ac25796c99bc1b56edafda79aed2f0e55bc477d23b586f5f4f3cfde7b66ff49`, 서명 인증서 SHA-256 `edaeecc9e4a27e64f07d92643fb85140725083abed553f912a0dee0387fbd82c`. Source ZIP `Guardian-AdBlock-Source-0.7.68-dev.zip` SHA-256 `23aa81d9a4e851a945c965a661ac4953ba29cb913a833c71b860c2a6da074af6`; ZIP 무결성 검사도 통과했다.
- 이전 후보 `0.7.67-dev` / versionCode `4013`의 Android API 35 emulator runtime job은 [46398994235](https://github.com/justinhblee-prog/guardian/actions/runs/46398994235)에서 success로 완료됐고, 최종 검증 보고서에 VPN/DNS E2E `success`가 기록됐다. 로그상 실제 UI에서 VPN 권한 승인 및 시작, 허용 DNS 전달, 광고/사용자 규칙 차단, PubMatic 차단 카운트, in-place APK 업그레이드 후 VPN 자동 복구, Premium 프로필 전환, 앱 제외 저장/적용, 화면 회전 상태 보존, foreground 앱 전환 시 VPN pause/resume, 기기 재부팅 후 VPN 자동 복구, FAQ/지원 UI 및 adaptive navigation이 통과했다. 이 결과는 API 35 에뮬레이터 기준이며 Samsung 실기기 수용 검증은 아니다.
- 현재 `0.7.68-dev` APK의 후속 에뮬레이터 런타임 job은 같은 run의 별도 job `141801809386`에서 진행 중이며, 완료 전에는 이 버전의 VPN/DNS E2E 성공으로 기록하지 않는다.
- License API run [46404509603](https://github.com/justinhblee-prog/guardian/actions/runs/46404509603)은 106/106 tests 통과, fail 0이다. 영구 라이선스 상품 검증, 만료일 없는 영구 라이선스의 발급/활성화/상태 조회/토큰 갱신, 관리자 목록에서 만료 예정 라이선스 뒤에 영구 라이선스를 정렬하는 회귀 테스트, 생성된 관리자 asset bundle 일치 검증이 포함된다.
- Production Release validation run [46404509468](https://github.com/justinhblee-prog/guardian/actions/runs/46404509468)은 success다. 실제 운영 서명키가 없는 경우 Release APK 및 Direct APK 빌드가 `GUARDIAN_RELEASE_STORE_FILE` 등 서명 설정 누락으로 실패하는 것을 별도 임시 필터 키/URL로 검증했고, 임시 인증서로 만든 Direct APK·Play APK·AAB의 서명 및 공유 DNS 필터 자산 검증은 통과했다. 임시 인증서 산출물은 운영 배포본이 아니며 업로드하지 않았다. 실제 `production-release` job은 workflow_dispatch 전용이므로 이 PR 검증에서는 skipped다.
- 업데이트 API의 읽기 전용 readiness는 통과하지만, 이 PR run에서 private/public 업데이트 게시 job은 main 전용 조건 때문에 skipped다. 운영 DB 읽기 전용 집계는 `guardian_update_manifests=0`, `licenses=1`, `expires_at IS NULL=0`이다. 따라서 앱 내에서 검색 가능한 운영 업데이트가 없고 운영 Lifetime 발급 건도 없다.
- 라이선스 서명키 불일치는 아직 해결되지 않았다. 현재 운영 `/ready` 응답에는 `signerPublicKey`와 `signerFingerprint`가 없어, workflow가 명시적으로 `Live Neon readiness does not expose its public signer key for safe reconciliation`로 실패한다. 공개 RSA 서명 proof 6개는 artifact로 보존했으나 개인키 접근이나 운영 키 교체는 하지 않았다. 이 상태에서는 운영 PRO 토큰 서명 검증을 통과했다고 주장할 수 없다.
- 삼성 실기기 `Library file not found`, 운영 signer 공개키 메타데이터 배포/대조, 운영 update manifest 게시, 실제 PRO/Lifetime 발급·활성화, 운영 서명 Release APK/AAB는 여전히 출시 차단 항목이다. PR #362는 사용자 지시대로 Draft/미병합 상태를 유지한다.
