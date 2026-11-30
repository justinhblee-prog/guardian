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
