# Guardian Graphify 적용

Guardian 저장소의 Kotlin/Java Android 앱, 공통 모듈, Windows 코드, License API 및 Python 검증 스크립트 사이의 연결을 추적하기 위해 공식 Graphify CLI를 사용합니다.

## 적용 방식

- 공식 PyPI 패키지: `graphifyy` (CLI 명령은 `graphify`)
- GitHub Actions: `.github/workflows/graphify-code-graph.yml`
- 결과물: `graphify-out/graph.json`, `graphify-out/GRAPH_REPORT.md`, `graphify-out/graph.html` (대화형 그래프)
- PR 및 코드 변경 push에서 자동 생성하며 수동 실행도 지원합니다.
- 결과 artifact는 14일 보관합니다.
- 코드 전용 AST 추출이므로 LLM API 키, Graphify Cloud, 유료 서비스가 필요하지 않습니다.

## 로컬 실행

Python 3.11.5–3.14와 uv가 필요합니다.

```bash
uv tool install 'graphifyy[sql]'
GRAPHIFY_BACKEND=none graphify extract . --code-only
```

## Guardian 분석 예시

```bash
graphify query "Android VPN DNS request flow and filter decision"
graphify query "license activation request, signature verification and entitlement storage"
graphify query "public and private in-app update manifest download and APK installation"
graphify query "admin token storage, API authorization and license issuance"
graphify affected "GuardianVpnService" --depth 3
graphify path "MainActivity" "GuardianAdminApiClient"
graphify explain "GuardianPrivateUpdateManager"
graphify cycles
```

## 개발 적용 원칙

1. 기능 수정 전에 그래프에서 진입점, 호출자, 데이터 흐름 및 역방향 영향 범위를 확인합니다.
2. 그래프의 `EXTRACTED` 관계와 `INFERRED` 관계를 구분합니다. 추론된 연결은 실제 소스와 테스트로 확인합니다.
3. 수정 후 변경 영향 영역에 해당하는 테스트만 실행합니다. 기존에 통과한 무관한 검증을 반복하지 않습니다.
4. 그래프는 분석 보조 자료입니다. 런타임 동작, 보안성, 실기기 차단, 운영 서명 또는 배포 성공의 증거로 간주하지 않습니다.
5. Graphify는 코드만 로컬 분석하며 저장소 비밀값, 운영 DB 연결, 개인키 또는 keystore를 Graphify 입력에 추가하지 않습니다.


Graphify PR 검증 워크플로 정의는 PR 대상 integration 브랜치에도 설치되어 있으며, 이 PR의 코드 변경을 동일한 로컬 전용 파이프라인으로 분석합니다.

초기 분석 결과와 주요 변경 영향 경로는 [Graphify 초기 구조 분석](GRAPHIFY_BASELINE_2026-11-30_KO.md)에 기록했습니다.

## 변경 전 영향도 분석과 변경 후 회귀검증 자동화

### 개발 착수 전 (변경 설계 단계)
1. 변경할 진입점/클래스/함수와 관련된 호출 경로를 먼저 조회합니다.
2. `graphify affected "<심볼>" --depth 3` 로 직접·간접 영향 범위를 확인합니다.
3. `graphify path "<호출자>" "<대상>"` 로 핵심 데이터 흐름을 확인하고, 변경할 파일과 예상 회귀 영역을 이슈/PR 설명에 기록합니다.
4. `EXTRACTED` 관계를 우선 근거로 사용하고 `INFERRED` 관계는 소스 코드로 교차 확인합니다.

### PR CI (변경 후 자동 영향도 분석)
- `.github/workflows/guardian-engineering-orchestrator.yml`의 `graphify-impact` 작업이 Android/서버/공유 코드/검증 스크립트 변경을 분석한 뒤 Android 및 모바일 회귀 작업의 선행 조건이 됩니다.
- `scripts/graphify_regression_scope.py`는 변경 파일에서 Graphify 의존 관계를 최대 3단계 추적하고 연결된 테스트 파일을 회귀 후보로 선정합니다.
- 그래프에 테스트 연결이 누락된 플랫폼 변경은 Android/서버/스크립트 테스트 집합으로 보수적으로 확장합니다. 영향도 분석 결과는 `regression-scope.json` 아티팩트와 PR 요약에 보관합니다.
- Android 변경은 선정된 Kotlin/Java 테스트 클래스를 먼저 실행하고, 기존 전체 Android 단위 테스트·Lint를 계속 실행합니다. Python 변경은 연결된 unittest 모듈을 먼저 실행하며 기존 자동화 회귀 테스트도 유지합니다.
- Graphify 분석 실패 또는 선택 테스트 실패는 엔지니어링 결정 게이트를 통과하지 못하게 합니다. 결과는 테스트 범위 선정 보조이지, 기존 전체 테스트나 런타임 검증을 대체하지 않습니다.

### 로컬 사전 분석 예시
```bash
git fetch origin
git diff --name-only origin/main...HEAD > changed-files.txt
graphify extract . --code-only
graphify cluster-only . --no-label
# 변경 파일에서 핵심 클래스/함수 심볼을 골라 각 심볼의 호출자·사용처를 확인
graphify affected "GuardianVpnService" --depth 3
graphify affected "LicenseApiClient" --depth 3
graphify affected "GuardianPrivateUpdateManager" --depth 3
```

PR CI가 생성하는 `guardian-graphify-regression-<commit>` 아티팩트는 선정된 회귀 테스트 목록과 분류 근거를 보존합니다.
