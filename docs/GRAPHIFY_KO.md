# Guardian Graphify 영향도 분석

Guardian의 Android 앱, License API, 공유 코드와 검증 스크립트 사이의 정적 의존관계를 Graphify로 분석합니다.

## CI 통합 원칙

- 별도 GitHub Actions 워크플로 `.github/workflows/guardian-graphify-impact.yml`에서 실행합니다.
- 기존 Android 빌드·전체 테스트·License API 검증과 **병렬 실행**합니다. Graphify는 기존 검증의 선행 조건이나 배포 게이트가 아니며, Graphify가 느리거나 실패해도 기존 검증을 지연시키지 않습니다.
- Graphify 분석과 선정 회귀 테스트는 advisory/non-blocking입니다. 결과와 실패는 별도 워크플로 상태 및 artifact에 남기며, 기존 전체 CI 결과를 대체하지 않습니다.
- 공식 Graphify CLI `graphifyy[sql]==0.9.123`을 고정하고 `GRAPHIFY_BACKEND=none`, `GRAPHIFY_QUERY_LOG_DISABLE=1`로 코드 전용 로컬 AST 분석을 수행합니다. LLM/API 백엔드나 운영 자격 증명을 사용하지 않습니다.
- 변경 파일에서 의존관계를 최대 3단계 추적하고 연결된 Android unit, Node.js, Python 테스트를 선정합니다. Graphify가 테스트 연결을 놓친 플랫폼은 저장소 파일시스템에서 해당 플랫폼의 테스트 전체를 보수적으로 선택합니다.
- 기존 전체 Android·서버·Python 검증은 계속 실행합니다. Graphify 선정 테스트는 별도 job에서 병렬로 실행하며 Android VPN emulator E2E를 중복 실행하지 않습니다.

## 로컬 사전 분석

Python 3.12와 uv를 설치한 뒤 저장소 루트에서 실행합니다.

```bash
uv tool install 'graphifyy[sql]==0.9.123'
GRAPHIFY_BACKEND=none GRAPHIFY_QUERY_LOG_DISABLE=1 graphify extract . --code-only
graphify cluster-only . --no-label
graphify query "Android VPN DNS request flow and filter decision"
graphify affected "GuardianVpnService" --depth 3
graphify path "MainActivity" "GuardianAdminApiClient"
graphify cycles
```

변경 전에는 진입점과 핵심 심볼의 호출자·사용처를 확인합니다. 변경 후에는 CI가 생성한 `regression-scope.json`에서 실제 선정 범위와 fallback 여부를 확인합니다.

## CI 증적

Graphify 워크플로는 다음 artifact를 14일 보관합니다.

- `graphify-out/graph.json`: Tree-sitter 기반 코드 그래프
- `graphify-out/IMPACT_REPORT.md`, `impact.json`: 변경 파일의 의존 영향도
- `graphify-out/regression-scope.json`: 변경 파일, 최대 3단계 영향 파일, 선택 테스트, fallback 플랫폼과 테스트 영역

## 해석 한계

Graphify는 정적 소스 의존관계 분석입니다. 런타임 동작, VPN 차단, 실제 라이선스 서명, 운영 Neon 상태, 앱 설치 또는 실기기 호환성을 증명하지 않습니다. `INFERRED` 관계는 소스 코드와 테스트로 확인해야 합니다. 전체 CI, emulator E2E 및 실기기 검증을 생략하는 근거로 사용하지 않습니다.
