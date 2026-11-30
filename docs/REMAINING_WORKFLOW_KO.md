# Guardian Android 1.0 — 잔여 작업 및 실행 기준

> 갱신: 2026-11-20 (KST)  
> 단일 출시 판정: [Issue #141](https://github.com/justinhblee-prog/guardian/issues/141)  
> 세부 트랙: [#142 Android 보호 엔진](https://github.com/justinhblee-prog/guardian/issues/142) · [#143 필터/라이선스 계약](https://github.com/justinhblee-prog/guardian/issues/143) · [#144 Production 배포](https://github.com/justinhblee-prog/guardian/issues/144)

## 0. 최신 통합 실행 현황 — 2026-12-01 (KST)

이 절은 아래 과거 날짜별 기록보다 우선하는 현재 기준이다. 이미 성공한 테스트는 재실행하지 않고, 실패 원인 수정 또는 통합에 의해 영향받은 범위만 재검증한다.

### 업무 흐름도: 개발부터 최종 배포·검증까지

```mermaid
flowchart TD
    A["요구사항·Issue #141 범위 고정"] --> B["Graphify 코드/의존성 그래프 갱신"]
    B --> C["병렬 개발 트랙"]
    C --> D["FREE: VPN·DNS·필터·UI·업데이트"]
    C --> E["LICENSE/ADMIN: API·서명·관리자 발급·영구권"]
    C --> F["PREMIUM: Play Billing·entitlement·결제 webhook"]
    D --> G["파일/API 계약 통합 및 충돌 해결"]
    E --> G
    F --> G
    G --> H["정적 계약·보안·저장소 무결성 검사"]
    H --> I["Backend/API/PostgreSQL 통합 테스트"]
    I --> J["Android unit tests + lint + APK 빌드"]
    J --> K["APK/manifest/signature/hash 검증"]
    K --> L["에뮬레이터 설치·업그레이드"]
    L --> M["VPN/DNS·규칙·복구·업데이트 E2E"]
    M --> N["운영 Neon 배포 및 /ready·signer 검증"]
    N --> O["실제 앱 라이선스 활성화·갱신·해제"]
    O --> P["Dev 업데이트 게시·앱 내 다운로드/설치 검증"]
    P --> Q["실기기 호환성·Samsung 수용시험"]
    Q --> R["Production 서명·릴리스 산출물 검증"]
    R --> S["Android 1.0 출시 판정·문서·체크섬"]
    S --> T["Windows 정식 버전 트랙"]
    H -. 실패 .-> C
    I -. 실패 .-> C
    J -. 실패 .-> C
    L -. 실패 .-> C
    M -. 실패 .-> C
    N -. 실패 .-> E
    O -. 실패 .-> E
    P -. 실패 .-> D
    Q -. 실패 .-> D
```

### 트랙별 현재 상태

| 트랙 | 현재 상태 | 확인된 사실 | 다음 완료 관문 |
|---|---|---|---|
| FREE / Android | 빌드 검증 통과, 런타임 미완료 | PR #363에서 APK 0.7.68-dev 빌드, unit tests, lint, APK/매니페스트/서명/해시 검사 성공. 이전 런타임 run은 에뮬레이터 설치·실행 단계에서 정체 | 새 런타임 실행에서 설치·업그레이드·VPN/DNS E2E 완료 |
| LICENSE / ADMIN | 구현 PR 통합 대기 | PR #362에 앱 내 관리자 인증/발급 화면, Keystore 암호화 세션, 기간형·영구 라이선스 및 DB/API 테스트 포함. 운영 Neon은 이전 배포 #17 | 최신 main 기준 충돌 없이 통합 → Neon 배포 → live signer proof → 앱 활성화/갱신/해제 |
| PREMIUM | 구현 PR 통합 대기 | PR #359에 Google Play Billing, 구매 토큰 검증, RTDN 및 migration 007. PR #362와 공통 파일이 겹침 | 중복 구현 병합 방지 → backend/DB 테스트 → Play Console 설정·실제 테스트 구매/취소/갱신 |
| Graphify | CI 성공 | PR #362 Graphify 로컬 코드 지식 그래프 job 성공 | 기능 변경 후 그래프 갱신 및 의존성/영향 범위 확인 |
| Dev updater | 수정 구현, 실제 게시·설치 미검증 | PR #363에서 채널 선택 불일치 E2E 테스트 버그 수정. PR 검증은 공개 Dev 게시를 의도적으로 건너뜀 | main 게시 workflow에서 manifest·APK 버전/서명 일치, 앱 내 확인·다운로드·설치 |
| Production | 미완료 | debug/dev APK는 운영 서명 산출물이 아님. 사용자 소유 Production keystore/secrets와 운영 검증 필요 | 운영키 사용 release APK/AAB, signer fingerprint, SHA-256, 신규 설치·업그레이드 |

### 현재 PR 및 검증 근거

- PR #362: [관리자·영구 라이선스 및 프리미엄 연계](https://github.com/justinhblee-prog/guardian/pull/362), head `ff9d33ce51b639ad299f421774e5b2656f649171`. Draft이며 base/main 기준 충돌 상태였음. 최신 main 기준 통합 재구성이 필요.
- PR #363: [라이선스 live signer readiness 및 updater E2E 보정](https://github.com/justinhblee-prog/guardian/pull/363), head `817bc5483d85d454b5614bb7eac4faa270218753`. PR #362 위에 쌓인 Draft PR. APK 빌드·unit·lint·기본 정적 검증은 통과했으나 runtime job `141962070741`의 “Install and launch APK on Android emulator” 단계가 완료되지 않아 E2E 통과로 판정하지 않음.
- PR #359: [Google Play 구독 연동](https://github.com/justinhblee-prog/guardian/pull/359), head `a1c8189d754c76734091da5b310dc651b1ba3b35`. PR #362와 Android/license API/schema/deploy workflow 등 여러 공통 파일이 겹쳐 독립 병합 금지.
- PR #369, #370, #371은 main에 이미 병합된 변경이다. 제작자 정보 위치/관리자 오류 진단, 규칙 편집기 회귀, 화면 회전 테스트 수정이므로 재작업하지 않는다.
- 현재 운영 Neon function `guardianapi`는 deployment #17 (2026-11-30 12:29 UTC)이며 환경변수 이름상 기존 admin/license signing 설정은 존재한다. 새 PR 코드가 운영 배포됐다는 의미는 아니다. 비밀값은 출력하거나 회전하지 않는다.
- 개발 APK 검증 artifact: run `46450631700`, version `0.7.68-dev`, versionCode `4155`, SHA-256 `64f0004a0029c302b584d9da83d4af64617d2570563eaeaa410fb1a5a4b50738`. 빌드 검증 산출물이며 공개 게시·실기기 설치 성공을 뜻하지 않는다.
- 기존 core Android E2E run `46450631700`은 완료됐으며 VPN 터널, 허용 DNS, 내장·사용자 차단 규칙, 앱 업데이트 후 VPN 복구, PubMatic 차단, Premium 네트워크 프로필 전환, 화면 회전, 앱 자동 일시중지/재개, 재부팅 후 VPN 복구가 통과했다. 최종 실패는 앱 보호 엔진이 아니라 테스트 스크립트의 중복 updater 요청이었다. 최초 Stable 확인은 '정식 업데이트 미게시'를 정상 표시했지만, 재부팅 후 두 번째 검사에서는 저장된 채널이 공개 Dev인 상태에서 Stable 응답을 요구했다.
- 이 원인을 반영해 PR #363 commit `79ecfabfb9fbbc889ba24e8bd48923461148f2fd`에서 첫 단계의 Stable/공개 Dev 네트워크 검증은 유지하고, 재부팅 후에는 채널 선택과 업데이트 확인 UI가 보존됐는지만 확인하도록 중복 네트워크 요청을 제거했다. 수정본의 새 CI 런타임 결과는 아직 대기 중이며 통과로 간주하지 않는다.

### 중단 없이 실행하는 순서 및 게이트

1. **상태 동기화:** main, PR head/base, workflow run, artifact를 확인한다. 완료된 검증은 증거 SHA와 함께 잠그고 재실행하지 않는다.
2. **병렬 분석·독립 수정:** FREE, LICENSE/ADMIN, PREMIUM을 분리한다. 같은 파일/API/schema/deploy workflow는 한 통합 담당 경로에서 순차 해결한다.
3. **Graphify 영향 분석:** 각 변경의 호출 관계·파일 의존성·테스트 경로를 갱신해 중복 구현과 회귀 범위를 찾는다.
4. **통합 브랜치:** 오래된 장기 분기 PR을 통째로 병합하지 않는다. 최신 main에서 기능 단위로 재적용/선별 cherry-pick하고 PR #369–#371의 main 변경을 보존한다.
5. **자동 검증:** repository integrity/security → backend/API/PostgreSQL → Android unit/lint/build → APK metadata/signature/hash 순서로 수행한다.
6. **런타임 검증:** 에뮬레이터 설치/업그레이드 → VPN/DNS/규칙/복구 → 채널별 updater E2E를 실행한다. hang은 제한 시간·진단 업로드·실패 요약을 남기며 성공으로 간주하지 않는다.
7. **운영 연동:** 통합된 Neon bundle을 배포하고 /ready, DB, live signer proof를 확인한다. 이어 앱에서 실제 라이선스 activate/status/refresh/deactivate/revoke를 검증한다.
8. **업데이트·프리미엄:** Dev manifest와 APK가 실제 게시된 뒤 앱 내 업데이트 설치를 검증한다. Play Billing은 서버 검증·RTDN·환불/취소/갱신 및 테스트 구매 증거를 요구한다.
9. **실기기·Production:** 비삼성/삼성 호환성을 구분해 수용하고, 사용자 소유 운영 서명키로 Production 산출물과 신규 설치/업그레이드를 확인한다.
10. **최종 판정:** Issue #141 필수 항목마다 commit, CI run, artifact hash, 서버/실기기 증거를 연결한다. 미확인 외부 의존성은 미완료로 남기고 Android 1.0을 완료 처리하지 않는다.

### 자동 진행 규칙

- 저장소에서 해결 가능한 분석·코드·테스트·문서·PR 작업은 사용자에게 명령 실행을 요구하지 않고 계속 수행한다.
- 독립 트랙은 병렬로 진행하되 동일 파일, DB migration, API contract, 배포 설정은 충돌 방지를 위해 직렬 통합한다.
- 각 단계는 이전 단계의 성공 증거가 확보되면 다음 단계로 진행한다. 실패 시 원인 수정 후 실패한 관문과 영향받은 회귀 범위만 재검증한다.
- 실기기 접근, Production 개인키/keystore, Play Console 설정, 필터 재배포 권리 승인 등 외부 증거가 필요한 항목은 코드 작업과 병렬로 준비하되 성공을 가장하지 않는다.
- GitHub Actions 비용/runner/billing 설정은 변경하지 않는다. Production 비밀값은 조회·출력·임의 회전하지 않는다.
- merge/deploy/publish/release는 필수 검사와 안전한 기준 브랜치 통합이 확인되기 전에는 수행하지 않는다.
- 모든 상태는 `완료(증거 있음)`, `진행 중`, `외부 증거 대기`, `실패/수정 중`으로 구분한다. 완료된 작업을 이유 없이 반복하지 않는다.

---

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
