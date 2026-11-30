# Guardian Graphify 초기 구조 분석 (2026-11-30)

## 분석 기준

- Graphify CLI: `graphifyy 0.9.123`
- 분석 방식: 코드 전용 Tree-sitter AST, LLM/backend 비활성화
- 대상: PR #362 코드 스냅샷 (run head `9824cae756dac77ac0c75279f2131905fced7794`)
- 결과: 3,430 nodes, 7,682 edges, 183 communities
- 연결 신뢰도: 98% EXTRACTED, 2% INFERRED, 0% AMBIGUOUS
- Graphify가 탐지한 import cycle: 없음
- 원본 결과 artifact: [Graphify workflow run #17](https://github.com/justinhblee-prog/guardian/actions/runs/46412067423), artifact ID `15374856830`

이 결과는 정적 코드 구조 분석입니다. 런타임 동작, 실제 기기 보호, 운영 서버 상태 또는 정식 서명을 증명하지 않습니다.

현재 브랜치의 `shared/filter_rules.txt`는 972 bytes / 37 lines이며, Gradle main assets source set이 `../../shared`를 포함합니다. Android APK workflow는 APK 내부 `assets/filter_rules.txt`가 존재하고 `shared/filter_rules.txt`와 byte-for-byte 동일한지 검사합니다. 따라서 현재 CI 빌드의 내장 DNS 규칙 누락은 이 검사로 차단됩니다. 다만 이는 2026-11-13에 보고된 삼성 실기기의 `Library file not found` 원인을 확정하거나 해당 기기에서 해결됐음을 뜻하지 않습니다. PR #137의 진단 기능은 네이티브 라이브러리 디렉터리/파일명/ABI와 예외 호출 스택을 수집하지만, 실제 삼성 기기 진단 보고서 내용은 아직 확보되지 않았습니다.

## 핵심 허브와 구조적 관찰

| 노드 | 연결 수 | 의미 |
|---|---:|---|
| `MainActivity` | 108 | Android UI, 설정, 관리자 라이선스 발급 및 업데이트 화면이 집중된 최대 허브 |
| `createLicenseApiRuntime()` | 54 | 라이선스·관리자·업데이트 HTTP 처리의 서버 진입점 |
| `GuardianVpnService` | 46 | VPN 시작, DNS 처리, 네트워크 경로의 핵심 |
| `FilterListManager` | 39 | 필터 다운로드, 캐시, 서명 manifest, 규칙 준비 |
| `GuardianMultiFlowValidationTests` | 33 | 다중 흐름 회귀 검증 |

## 추적한 주요 흐름

### Android 보호 시작과 DNS

`GuardianVpnService.startProtectionInternal()`은 `loadConfiguredRules()`를 호출합니다. 해당 함수는 선택·캐시된 프로필과 캐시 유효성, 보안 목록 및 Android 광고 목록 상태를 `FilterListManager`에서 확인하고, `DomainFilter.loadParsedRuleSources()`로 규칙을 구성합니다. 이후 실제 업스트림 질의 사전 확인, DNS 전달 및 패킷 루프로 이어집니다.

### 라이선스 발급과 관리자 인증

`MainActivity.buildAdmin()` → `GuardianAdminSessionStore.read()` / `GuardianAdminApiClient.authenticate()` → `renderAdminLicensePanel()` → `GuardianAdminApiClient.issueLicense()` 흐름이 확인됩니다. 서버에서는 `handleNodeRequest()`가 `createLicenseApiRuntime()` 내부의 라이선스 생성 handler로 연결됩니다.

관리자 세션은 Android Keystore 기반 `GuardianAdminSessionStore`에 저장되며, 개인 업데이트 관리자인 `GuardianUpdateAdminCredential`도 동일 저장소를 사용합니다. 따라서 라이선스 관리자와 비공개 업데이트 채널은 동일한 관리자 Bearer 자격 증명을 공유합니다.

### 라이선스 서명 검증

클라이언트 활성화·갱신은 `LicenseApiClient.verifyLiveSigner()`를 통해 `/ready` 응답의 signer proof를 앱 내장 공개키로 검증한 뒤 API를 호출합니다. 서버의 활성화·갱신은 `tokenFor()` → `requireSigner()` → `validateLicenseSignerKeyPair()`를 거쳐 개인키와 공개키 일치 여부를 확인합니다.

이 경로가 운영 라이선스 활성화 실패를 조사할 때의 핵심 경계입니다. 정적 그래프는 호출 경로를 보여줄 뿐, 운영 Neon Function에 배포된 코드와 비밀값의 실제 일치 여부를 증명하지 않습니다. 운영 서명키를 임의로 교체하지 않고, 공개키 fingerprint와 실제 서명 proof를 읽기 전용으로 대조해야 합니다.

### 업데이트와 필터 배포

`MainActivity.buildUpdates()`는 Stable, 공개 Dev 및 관리자 인증이 필요한 비공개 Beta/Dev 경로를 분기합니다. 비공개 업데이트는 `GuardianPrivateUpdateManager`가 manifest 조회, 서명 인증서 일치 확인 및 APK 검증을 수행합니다.

필터의 서명 배포는 `FilterListManager.downloadSignedManifest()` → `SignedManifestHttpClient.download()` → `FilterManifestVerifier` → `FilterCacheStore.replace()`로 이어지며, `ManifestTimestampStore`가 anti-rollback 상태를 보조합니다.

## 다음 개발 적용 규칙

1. `MainActivity`를 수정하기 전 관련 화면·API·저장소·테스트의 역방향 영향 범위를 확인합니다. 관리자·업데이트 UI가 집중된 구조는 향후 모듈 분리 후보로 기록합니다.
2. 라이선스 변경은 클라이언트 proof 검증과 서버 서명키 일치 검증을 함께 확인합니다. 개인키 교체는 기존 사용자 entitlement와 앱 공개키 호환성 계획 없이 수행하지 않습니다.
3. 보호 시작 변경은 `startProtectionInternal`부터 규칙 준비, DNS preflight, VPN packet loop까지 영향 범위를 확인합니다.
4. 업데이트 변경은 공개 Dev, 비공개 Beta/Dev, Stable 및 서명·크기·SHA-256 검증 경계를 분리해서 테스트합니다.
5. Graphify의 `INFERRED` 연결은 실제 소스와 테스트로 확인하고, 이미 통과한 무관한 검증은 반복하지 않습니다.

## Graphify 분석 한계

- 28개 파일은 심볼을 추출하지 못했습니다. 일부 Gradle Kotlin DSL 및 PowerShell 파일처럼 현재 설치된 extractor가 모델링하지 못하는 파일이 포함됩니다.
- 코드 외 문서와 이미지 등은 `--code-only` 정책에 따라 제외했습니다.
- import cycle 없음은 AST에서 추출된 import 관계에 대한 결과이며, 런타임·비동기·HTTP 호출 순환이 없다는 의미가 아닙니다.
- 커뮤니티 이름은 외부 LLM 호출과 비용을 피하기 위해 자동 의미 라벨링 없이 생성된 번호 기반 이름입니다.
