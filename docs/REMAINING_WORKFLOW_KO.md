# Guardian Android 1.0 — 잔여 작업 및 실행 기준

> 갱신: 2026-12-01 (KST)  
> 단일 출시 판정: [Issue #141](https://github.com/justinhblee-prog/guardian/issues/141)

## 0. 현재 통합 실행 — 2026-12-01

이 절이 아래의 과거 날짜별 기록보다 우선한다. 성공한 검증은 동일 코드 범위에서 불필요하게 반복하지 않는다. 코드 변경으로 영향받은 영역만 새 커밋에서 재검증한다.

### 개발부터 최종 검증까지 업무흐름도

```mermaid
flowchart TD
    A["요구사항·Issue #141 범위 고정"] --> B["Graphify 의존성/영향 범위 분석"]
    B --> C["FREE · LICENSE/ADMIN · PREMIUM 병렬 개발"]
    C --> D["최신 main 기준 통합 및 충돌 해결"]
    D --> E["정적 계약·보안·저장소 무결성"]
    E --> F["Backend/API/PostgreSQL 테스트"]
    F --> G["Android unit + lint + APK 빌드"]
    G --> H["APK·manifest·서명·SHA-256 검증"]
    H --> I["에뮬레이터 신규 설치/인플레이스 업그레이드"]
    I --> J["VPN/DNS·필터·복구·업데이트 E2E"]
    J --> K["Neon 배포 및 live signer proof"]
    K --> L["앱 라이선스 발급·활성화·갱신·해제"]
    L --> M["Dev manifest 게시 및 앱 내 APK 다운로드/설치"]
    M --> N["Samsung·비삼성 Android 실기기 수용"]
    N --> O["Production 서명 산출물·체크섬"]
    O --> P["Android 1.0 출시 판정"]
    P --> Q["Windows 후속 트랙"]
    E -. 실패 .-> C
    F -. 실패 .-> C
    G -. 실패 .-> C
    I -. 실패 .-> C
    J -. 실패 .-> C
    K -. 실패 .-> C
    L -. 실패 .-> C
    M -. 실패 .-> C
```

### 현재 트랙별 판정

| 트랙 | 상태 | 확인된 내용 | 다음 게이트 |
|---|---|---|---|
| FREE / Android | 수정 통합 중, 최신 CI 대기 | 이전 mainline E2E에서 VPN/DNS·차단/허용·복구 및 기본 Premium 전환이 통과. PR #376 통합 빌드에서는 MainActivity의 updater 예외 참조와 지문 비의존성 계약 테스트가 실패했고, 두 원인을 코드에서 수정 | PR #376의 동일 HEAD에서 Gradle compile·unit·lint·APK·에뮬레이터 E2E 성공 |
| 앱 업데이트 | 구현 통합 중, 실설치 미검증 | 공개 Dev 채널 선택 UI와 업데이트 설치 전 APK package/version/signer/SHA 검증 로직을 통합. PR 검증은 공개 Dev 게시를 건너뛰도록 설계됨 | main 게시 workflow → 공개 manifest/APK 확인 → 앱에서 다운로드·설치·버전 상승 확인 |
| LICENSE / ADMIN | API 테스트 통과, Android 통합 검증 대기 | 관리자 발급 화면, 공통 Keystore 인증정보, 기간형·영구 라이선스 API 및 PostgreSQL 테스트를 통합. 관리자 인증용 `/v1/admin/auth/verify` 경로를 추가 | Android 빌드 → 운영 Neon bundle 배포 → live signer proof → 앱에서 실제 activate/status/refresh/deactivate/revoke |
| PREMIUM | 기능 통합 중, 새 테스트 대기 | Google Play Billing UI/클라이언트, 로컬 설치 앱 권한·서명 검사, 3종 보안 프로필, 네트워크 기반 자동 전환을 통합 | Android 빌드·단위 테스트 → 에뮬레이터 전환 검증 → Play Console 테스트 상품/구매·취소·복원·갱신 |
| Graphify | 최근 job 성공 | 로컬 코드 지식 그래프 workflow가 통합 브랜치에서 실행됨 | Premium/관리자/업데이트 통합 변경의 그래프 재생성 및 의존성 검토 |
| Production | 미완료 | Production release configuration 검증에서 운영 서명 설정 부족으로 실패. Debug/Dev APK는 정식 Production 서명본이 아님 | 사용자 소유 운영 keystore 및 필수 release secrets가 실제 구성된 환경에서 release config·서명·AAB/APK 검증 |

### 최신 PR 및 CI 증거

- PR #376: [Guardian 1.0 통합 검증](https://github.com/justinhblee-prog/guardian/pull/376), 통합 브랜치 `integration/guardian-1.0-full-verification-20261201`. 관리자 발급, 공유 인증, 공개 Dev updater, Google Play Billing, Premium 로컬 보안 검사 및 네트워크 자동 프로필을 최신 main 기준으로 통합한다.
- PR #373은 최초 CI에서 확인된 통합 오류를 수정한 뒤 닫고, 후속 통합 검증을 PR #376으로 옮겼다. PR #376의 새 CI run은 현재 조회 결과 아직 생성되지 않았다. 따라서 최신 수정이 빌드·테스트 통과했다고 주장하지 않는다.
- 이전 PR #373 CI run `46464699016`: Android 빌드 job 실패. 원인은 `GuardianNoStableReleaseAvailableException` 및 `GuardianStableUpdateHttpException` 클래스 누락, 그리고 관리자 화면의 지문/Samsung 비의존성 안내 문구 누락이었다. 두 원인은 PR #376 브랜치에 수정했다.
- 같은 PR의 License API run `46464699030`은 성공. 최신 서버 코드의 API 테스트 결과를 나타내지만 운영 Neon 배포나 실제 앱 활성화 성공을 의미하지 않는다.
- Production release configuration run `46464698980`은 실패했고 production APK/AAB를 발행하지 않았다. 운영 서명키가 검증되지 않은 상태에서 임시 서명본을 정식 배포본으로 취급하지 않는다.
- 기존 Android core E2E에서 VPN/TUN·DNS 차단/허용·사용자 규칙·업데이트 후 VPN 복구·Premium 네트워크 프로필 전환이 통과한 기록은 보존한다. 해당 결과는 현재 PR #376 HEAD의 새 빌드/실행 결과가 아니다.
- PR #369, #370, #371의 main 병합 변경은 이미 반영된 상태로 유지하며 다시 구현하지 않는다.

### 실행 규칙과 종료 조건

1. FREE, LICENSE/ADMIN, PREMIUM은 독립 작업을 병렬 진행한다. 동일 파일/API/schema/deploy 설정 충돌은 통합 단계에서 직렬 해결한다.
2. Graphify를 사용해 변경 파일의 호출 관계, 공유 상태, API·migration 의존성 및 영향 테스트를 먼저 확인한다.
3. 각 수정은 실제 commit SHA에 연결한다. 이전 커밋의 CI 성공을 새 커밋 성공으로 재사용하지 않는다.
4. 실패 시 실패 로그에서 최초 원인을 찾고, 해당 코드/테스트를 수정한 뒤 새 HEAD를 검증한다. 무관한 성공 트랙은 반복하지 않는다.
5. Android 검증은 compile → unit tests → lint → APK metadata/signature/hash → emulator install/upgrade → VPN/DNS/updater E2E 순서로 진행한다.
6. 운영 License 검증은 Neon 배포 후 /ready·DB·live signer proof 확인, 앱의 실제 라이선스 수명주기 검증 순으로 진행한다.
7. Dev 업데이트는 APK/manifest 게시 후 앱 내 확인·다운로드·설치와 versionCode 상승을 실제로 확인해야 완료다.
8. Google Play 실결제는 상품 ID·Play Console·서비스 계정·RTDN 설정과 테스트 구매 증거가 없으면 미검증으로 남긴다.
9. 실기기 검증은 에뮬레이터 성공으로 대체하지 않는다. Samsung 및 비삼성, 생체인증 유무와 무관한 사용 가능성을 확인한다.
10. 운영 서명키/Play Console 등 외부 자격증명은 추측·회전·노출하지 않는다. 실제 설정이 없으면 Production을 완료 처리하지 않는다.
11. 전체 완료는 동일한 최종 통합 SHA에서 필수 CI, APK 산출물, 서버·앱 라이선스, 업데이트 설치, 실기기, Production 서명 증거가 모두 확인된 경우에만 선언한다.

---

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
