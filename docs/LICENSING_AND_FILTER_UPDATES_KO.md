# Guardian AdBlock — 라이선스 및 필터 업데이트 운영 설계

## 2026-12-05 운영 상태 — 최신 결정 및 검증 경계

이 절은 아래의 과거 설계 메모보다 우선하는 현재 운영 기준입니다.

- **배포 경로:** Google Play 및 AAB를 사용하지 않습니다. Guardian 운영 배포는 동일한 운영 서명키로 서명한 직접 설치 APK만 허용합니다. 앱 내 업데이트도 Guardian 자체 업데이트 서버를 사용합니다.
- **서명 게이트:** 운영 서명키가 준비·검증되기 전에는 운영 APK 게시를 차단합니다. 임시 CI 서명키는 빌드 검증에만 사용하며 운영 배포에 사용하지 않습니다.
- **관리자 인증:** Neon Auth 이메일 OTP로 로그인하고, License API가 JWT 서명·issuer·Neon Auth 사용자 role/emailVerified 상태를 검증합니다. 관리자 계정은 서버의 admin role이 확인되어야 합니다.
- **라이선스 관리:** 관리자 화면에서 발급 키를 생성 직후 확인·복사할 수 있습니다. 재발급은 새 키를 만들고 기존 키를 정지한 뒤 고객 이메일로 전송합니다. 이메일 전송 실패 시에도 키는 관리자에게 반환되며 화면에 실패 상태를 표시합니다.
- **라이선스 재발급 SMTP:** Neon Auth 로그인 메일의 SMTP 설정과 Guardian License API Function의 SMTP 환경변수는 별개입니다. Function에는 `GUARDIAN_ADMIN_SMTP_HOST`, `USER`, `PASS`, `FROM`이 필수입니다. `PORT`는 587, `SECURE`는 false를 기본값으로 사용하며, 설정된 경우 함께 전달합니다. 배포 workflow는 기존 필터 알림용 GitHub Actions secret을 우선 재사용하고, 없으면 관리자 SMTP secret을 사용해 Function 환경에 전달합니다. 필수 자격 증명이 없으면 배포를 중단하며 비밀값을 로그나 저장소에 기록하지 않습니다.
- **필터 자동 게시:** Android 앱의 필터 다운로드·검증·캐시 교체 기능과 GitHub Actions publisher 코드는 별개입니다. 현재 일일 publisher는 실제 운영 게시 완료 상태가 아닙니다. 원본 설정 `GUARDIAN_FILTER_SOURCES_JSON`, 기존 앱 고정 공개키와 짝이 맞는 `GUARDIAN_FILTER_SIGNING_PRIVATE_KEY`, 각 source의 추적 가능한 재배포 승인 근거가 필요합니다. 이 중 하나라도 없으면 upstream 수집·서명·게시를 차단합니다. 개인키를 새로 만들거나 승인 플래그를 임의로 바꾸지 않습니다.
- **필터 알림:** 성공·실패 메일 알림 코드는 일일 publisher workflow에 포함되지만, main에 반영되고 실제 SMTP 자격 증명 및 publisher 설정이 검증되기 전에는 운영 알림이 활성화됐다고 간주하지 않습니다.

운영 완료 표시는 직접 APK 서명·설치 업데이트, 관리자 OTP/JWT, 라이선스 발급·재발급 이메일, 필터 게시·서명 검증을 각각 실제 환경에서 통과한 뒤에만 부여합니다.

작성일: 2026-11-14

이 문서는 Guardian AdBlock의 유료 라이선스 운영과 광고 차단 필터 배포를 함께 운영하기 위한 구현 기준입니다. 현재 구현된 기능과 추가 개발 항목을 구분합니다.

## 1. 필터 업데이트 — 현재 구현과 다음 보강

### 현재 소스에서 확인된 기능
- Android WorkManager 고유 주기 작업으로 네트워크 연결 시 필터를 갱신합니다.
- 설정 주기: 6시간 / 12시간 / 24시간 / 7일. 자동 업데이트를 끄면 예약 작업을 취소합니다.
- 앱 실행 시 만료된 목록을 확인하고, 필터 화면에서 수동 업데이트를 실행할 수 있습니다.
- 기본 광고 필터, 선택형 보안 필터, Android 광고 SDK 필터를 개별 관리합니다.
- HTTPS 다운로드, 리디렉션 제한, 다운로드 크기 제한(10MB), 파싱 후 최소 유효 규칙 수 검증을 수행합니다.
- 임시 파일을 검증한 뒤 원자적으로 교체하고, 실패 시 기존 정상 캐시를 보존합니다.
- 캐시 교체 시 직전 정상 파일을 백업으로 유지합니다. 파일 교체 또는 메타데이터 저장이 실패하면 이전 캐시를 복구하며, 프로세스가 교체 도중 종료된 경우 다음 캐시 확인 시 백업을 복구합니다.
- 업데이트 후 보호 중인 VPN 서비스에 규칙 재적용을 요청합니다.
- 업데이트 중 선택 옵션 변경을 잠가 다운로드 스냅샷과 실제 설정이 달라지는 문제를 막습니다.

### 추가 구현 기준
1. 앱이 직접 관리하는 HTTPS manifest를 도입합니다. manifest에는 manifestVersion, generatedAt, sourceId, sourceVersion, URL, SHA-256, 최소 유효 규칙 수, 필터 유형을 기록합니다.
2. manifest와 각 필터의 SHA-256을 검증하고, Android 최소 지원 버전(API 26)과 호환되는 SHA256withRSA 공개키로 manifest 서명을 검증합니다. 검증기는 RSA 2048비트 이상, 서명 일치, 필수/중복 항목, HTTPS URL, SHA-256 형식, 생성 시각의 미래 오차(10분 이내), 저장된 마지막 manifest 시각보다 새로운 버전인지 검사합니다. 소스별 마지막 승인 시각을 앱 내부 파일에 원자적으로 저장하는 ManifestTimestampStore와 재시작 후 유지·오래된/동일 시각 거부·손상 데이터 fail-closed 회귀 테스트도 추가했습니다. 이 검증기는 선택적 운영 설정이 제공될 때 FilterListManager의 실제 업데이트 경로에서 사용됩니다. 운영 서버·공개키 고정과 실제 서버 end-to-end 검증은 아직 남아 있습니다. 캐시 파일 교체/메타데이터 저장 실패에 대한 백업 복구와 JVM 회귀 테스트도 추가했습니다. 서명 개인키는 서버 Secret Manager에만 둡니다.
3. 다운로드 → 크기/해시/서명/파싱 검증 → 임시 캐시 → 원자적 교체 순서를 지킵니다. 하나라도 실패하면 마지막 정상 캐시를 유지합니다.
4. 필터별 버전·해시·규칙 수·마지막 성공 시각·마지막 오류를 앱 화면에 표시합니다.
5. 수동 업데이트 버튼, 전체 업데이트, 필터별 업데이트, Wi-Fi 전용 옵션, 업데이트 기록을 제공합니다.
6. 업데이트 서버 장애 시 현재 필터로 계속 보호하고, 새 설치에서 정상 필터가 없으면 보호 준비 상태를 명확히 표시합니다.
7. 필터 긴급 롤백은 manifest의 이전 정상 버전을 재배포해 수행하며, 앱 업데이트 없이 규칙을 교체할 수 있게 합니다.

### 업데이트 정책
- 기본값: 자동 업데이트 켬, 12시간 주기 권장.
- 네트워크가 없으면 대기하고 연결 후 재시도합니다.
- 실패 재시도는 지수형 backoff를 사용합니다.
- 앱이 사용하는 필터 소스와 라이선스 상태는 분리합니다. 라이선스 서버 장애가 광고 차단 엔진이나 기존 필터를 중지시키면 안 됩니다.

## 1-A. 제3자 필터 데이터 라이선스 검토

현재 예제의 AdGuard DNS Filter, 1Hosts Lite, OISD Big, HaGeZi Normal/Pro/TIF Medium, AWAvenue Ads Rule은 각각 GPL-3.0 또는 MPL-2.0 공개 라이선스 표시가 확인됩니다. 원본 목록을 유료 앱과 함께 재배포할 때는 목록별 저작권·라이선스 고지, 수정 여부, 대응 소스 제공 등 적용 조건을 확인해야 합니다. 기술적으로 다운로드·서명할 수 있다는 사실은 상용 재배포 승인을 뜻하지 않습니다. 세부 출처·검토 기준과 현재 미승인 경계는 [제3자 필터 원본 라이선스 감사](THIRD_PARTY_FILTER_LICENSES_KO.md)를 참조합니다. 법률 검토가 끝나지 않은 upstream은 상용 운영 설정에서 활성화하지 않습니다.

## 1-B. 필터 원본의 상용 재배포 승인 게이트

필터 publisher/updater는 공개 upstream URL을 다운로드하고 RSA 서명을 생성할 수 있다는 이유만으로 상용 앱에 포함해 배포할 수 없습니다. 현재 7개 예제 source는 공개 라이선스 식별자(GPL-3.0 또는 MPL-2.0)를 표시하지만, 예제 설정은 모두 승인되지 않은 상태입니다.

운영 `sources.json`의 각 source는 다음 세 필드를 명시해야 합니다.

- `licenseId`: 원본 파일에 실제 적용되는 라이선스 식별자. 프로젝트 README의 표기만으로 파일 내부의 모든 제3자 데이터까지 동일 라이선스라고 가정하지 않습니다.
- `redistributionApproved`: 해당 source를 Guardian 상용 제품에 재배포할 수 있다는 검토가 끝난 경우에만 boolean `true`.
- `redistributionApprovalRef`: 법무 검토 티켓, 승인 문서 또는 기타 추적 가능한 내부 기록 ID. 빈 문자열/공백은 허용되지 않습니다.

Updater는 세 값 중 하나라도 누락되거나 승인 플래그가 true가 아니면 **upstream 네트워크 요청 전에 전체 배치를 중단**합니다. 승인하지 않은 source를 단순히 비활성화하는 대신 운영 config에서 제거하거나 검토 후 별도 승인해야 합니다. 예제 config의 기본값은 모두 `false`이며, 이를 그대로 복사한 상태에서는 게시되지 않습니다.

이 gate는 기술적 오발행을 방지하는 운영 통제이지 법률 판단을 자동으로 수행하는 기능이 아닙니다. 승인 참조를 기입하기 전에 실제 upstream 파일·라이선스·출처 고지·수정 여부·대응 소스 의무를 확인하고, 필요하면 법률 검토를 받으세요. 관련 구현은 [filter distribution operations guide](../server/filter-distribution/README_KO.md) 및 [제3자 필터 원본 라이선스 감사](THIRD_PARTY_FILTER_LICENSES_KO.md)를 참조합니다.

## 2. 라이선스 — 서버 기반 발급/인증

### 상품 정책(초안)
- Free: 기본 DNS 광고/추적 필터, 기본 업데이트.
- Pro: 추가 프리미엄 필터, 고급 정책, 확장 설정.
- Lifetime: 결제 1회, 정책에 명시된 영구 Pro entitlement.
- 가격, 세금, 환불, 구독 기간, 동시 활성화 기기 수는 판매 시작 전에 운영자가 확정합니다.

### 구성 요소
- Android 앱: 라이선스 키 입력, 상태 조회, 기기 활성화/비활성화, 구매 복원 UI.
- License API: 발급, 활성화, 갱신, 취소, 기기 제한, 관리자 발급/정지.
- DB: 라이선스 해시, 상품/권한, 만료, 활성화 기기, 결제 참조, 감사 이벤트.
- Admin console: 키 생성, 고객 연결, 활성화 초기화, 정지/취소, 이력 조회.
- 결제 제공자: 초기에는 수동 발급/외부 결제 확인으로 시작할 수 있고, 이후 Google Play Billing 및 웹 결제를 각각 검증합니다.

### API 계약 초안
- POST /v1/licenses/activate — 키 + 앱 설치별 임의 deviceId를 보내 활성화.
- POST /v1/licenses/refresh — 현재 기기의 권한 토큰 갱신.
- POST /v1/licenses/deactivate — 현재 기기 등록 해제.
- GET /v1/licenses/status — Free/Pro/Lifetime, 만료 및 기기 한도 확인.
- 관리자 전용 POST /v1/admin/licenses — 라이선스 발급.
- 관리자 전용 POST /v1/admin/licenses/{id}/revoke — 취소/정지.

모든 요청은 TLS와 서버 측 입력 검증을 사용합니다. 라이선스 키 원문은 발급 시 한 번만 보여주고 DB에는 Argon2id 등으로 해시한 값만 저장합니다. 앱은 Android ID나 광고 ID를 기기 식별자로 쓰지 않고, 앱 설치 시 생성한 무작위 UUID를 사용합니다.

### 인증 토큰과 오프라인 정책
- 서버는 RSA-2048/SHA-256 개인키로 짧은 수명의 entitlement token을 서명하고, 앱에는 공개키만 포함합니다.
- 토큰에는 product, entitlement, issuedAt, expiresAt, licenseId의 비식별 참조, device binding을 포함합니다.
- 서버 발급 서명 토큰은 24시간 유효하며 앱은 서버에 연결해 자동 갱신합니다. 라이선스 DB의 `expires_at = NULL`은 영구 상품이 만료되지 않는다는 뜻이지, 기기 토큰이 무기한 유효하다는 뜻은 아닙니다.
- Android 서명 토큰의 `licenseExpiresAt=253402300799`(9999-12-31)는 영구 기간을 화면에 표시하기 위한 sentinel입니다. 실제 DB 값은 계속 `NULL`이며, 서버는 매 유료 업데이트 요청에서 DB 값과 서명된 권한을 대조합니다.
- 현재 구현에는 24시간 토큰 만료 이후의 별도 오프라인 유예가 없습니다. 네트워크 연결이 장시간 끊겨 토큰이 만료되면 Pro 권한은 Free로 낮아질 수 있지만 DNS 보호 자체는 강제로 끄지 않습니다.
- 앱에 라이선스 발급용 비밀키, 서버 개인키, 관리자 API 키를 포함하지 않습니다.

### 결제·발급 원칙
- Google Play 배포 시 디지털 기능 판매는 Google Play Billing 정책을 우선 확인하고 해당 결제 흐름을 구현합니다.
- 웹 결제를 추가하더라도 서버가 결제 제공자 webhook을 검증한 뒤 entitlement를 부여합니다. 앱의 클라이언트 응답만 믿고 Pro를 활성화하지 않습니다.
- 환불/차지백/구독 취소는 webhook과 서버 상태 동기화로 권한을 갱신합니다.
- Lifetime은 '영구'의 범위, 앱 지원 기간, 기기 변경, 환불 조건을 약관에 명시합니다.

## 3. 데이터 모델 초안
- products(id, code, name, entitlement_json, active)
- licenses(id, key_hash, product_id, status, expires_at, max_devices, created_at, revoked_at)
- activations(id, license_id, device_id_hash, app_version, activated_at, last_seen_at, deactivated_at)
- purchases(id, provider, provider_transaction_id, license_id, status, verified_at)
- license_events(id, license_id, event_type, actor, metadata_json, created_at)

키·토큰·결제 식별정보는 로그에 원문을 남기지 않습니다. 관리자 작업은 모두 감사 이벤트로 기록합니다.

## 4. 구현 상태와 남은 순서

### Android 앱 및 서버 소스에서 구현된 항목
1. WorkManager 기반 주기 필터 업데이트, 수동 업데이트, 여러 필터 프로필, 보안·Android 앱 광고 목록 선택, 업데이트 오류 및 캐시 상태 표시.
2. 필터 manifest RSA-SHA256 서명, HTTPS URL·sourceId·SHA-256·최소 규칙 수 검증, sourceVersion 불변성, 소스별 anti-rollback timestamp, 원자적 캐시 교체 및 실패 복구.
3. 라이선스 API Node.js/PostgreSQL 소스, 관리자 발급·정지·기기 관리, RSA-SHA256 entitlement, Android HTTPS activate/refresh/deactivate/status 클라이언트와 설정 UI.
4. Android 토큰의 서명·상품·권한·만료·설치 기기 바인딩 검증, 403 정지/취소 응답에서 로컬 entitlement 무효화, API 요청 직렬화 및 회귀 테스트.

### 출시 전 반드시 완료할 항목
1. 필터 배포 서버와 라이선스 API를 실제 운영 호스팅에 배포하고 도메인·TLS·DB·백업·모니터링·WAF를 구성합니다.
2. 필터 서명 공개키, 라이선스 공개키, API HTTPS 주소 및 Android production keystore를 안전하게 발급·보관하고 release 빌드에 주입합니다. 개인키·관리자 토큰은 앱이나 저장소에 포함하지 않습니다.
3. 운영 필터 서버와 Android 앱 사이의 실제 manifest 다운로드·서명·해시·롤백 end-to-end 테스트, 라이선스 API와 Android 앱 사이의 실제 activate/refresh/deactivate 테스트를 수행합니다.
4. 실제 Android 휴대전화와 태블릿에서 VPN 권한 승인, IPv4/IPv6 DNS, UDP/TCP 및 DoT/DoH 업스트림, 절전·네트워크 전환·재부팅·VPN 충돌, 광고 차단 효과와 오탐을 검증합니다.
5. Google Play Billing 또는 선택한 결제 제공자, 구매 복원, 환불·차지백 webhook, 약관·개인정보 처리방침을 구현하고 검증합니다.
6. 위 검증을 통과한 production 서명 APK/AAB와 소스·해시·검증 보고서를 패키징합니다. Debug APK나 에뮬레이터 테스트만으로 출시 완료를 선언하지 않습니다.

## 5. 현재 미완료 경계
- 앱에는 서버 발급 Pro entitlement 토큰의 RSA-2048 이상/SHA256 서명 검증기와 기기별 안전 저장소가 추가되었습니다. 토큰 서명·상품·권한·발급/만료 시각·설치 기기 바인딩을 검증하고, 설정 화면에서 검증된 PRO/FREE 상태를 표시합니다. 운영 공개키 설정 전에는 Pro 권한을 부여하지 않습니다.
- Node.js/PostgreSQL 라이선스 API와 모바일 관리자 화면의 소스 구현 및 암호학 CI가 추가되었습니다. Android에는 HTTPS 전용 activate/refresh/deactivate/status 클라이언트와 설정 화면의 라이선스 키 활성화·수동 갱신·기기 해제 UI를 연결했습니다. 다만 운영 API 주소와 공개키가 빌드에 주입되지 않아 실제 서버 end-to-end 활성화는 아직 검증되지 않았습니다. Google Play Billing/결제 webhook도 미구현입니다.
- 서명 manifest가 승인되면 필터별 sourceVersion, SHA-256, generatedAt을 캐시 메타데이터와 함께 저장하고, 캐시 교체가 실패하면 이전 메타데이터로 복구합니다. 필터 상태 화면에는 승인된 서명 버전·해시 앞부분·생성 시각을 표시합니다.
- Guardian 서명 manifest 다운로드 경로를 추가했습니다. `GUARDIAN_MANIFEST_BASE_URL`과 `GUARDIAN_MANIFEST_PUBLIC_KEY`(또는 동등한 Gradle properties)를 함께 설정하면 앱은 `{baseUrl}/{sourceId}.manifest`를 조회하고 `X-Guardian-Signature` 헤더의 RSA-2048/SHA-256 서명을 검증한 뒤, manifest의 HTTPS 필터 URL에서 내려받은 콘텐츠의 SHA-256과 최소 규칙 수를 검사하고 캐시를 교체합니다. 마지막 승인 `generatedAt`은 소스별로 앱 내부 파일에 저장하며 캐시/메타데이터 교체 실패 시 이전 시각도 복구합니다. 둘 다 비어 있으면 기존 커뮤니티 필터 직접 다운로드 경로를 유지하고, 하나만 설정되면 업데이트를 거부합니다. 따라서 실제 운영 서버·공개키 배포는 아직 미구성이고, 서버 연동 end-to-end 검증도 남아 있습니다.
- 실제 운영 도메인, 서버 계정, 결제 계정 및 production 서명키는 아직 구성되지 않았습니다. 비밀키를 Git 저장소나 채팅에 입력하지 않습니다.

## 6. 라이선스 API 서버 1차 구현 (운영 배포 전)
- `server/license-api`에 Node.js 22/PostgreSQL 기반 API, 초기 DB 스키마, RSA-SHA256 entitlement 발급, scrypt 라이선스 키 해시 + HMAC 조회 인덱스, 기기 활성화 제한, 정지/감사 로그를 추가했습니다.
- `/admin` 모바일 반응형 관리자 화면에서 라이선스 발급·조회·정지를 수행합니다. 관리자 bearer token은 브라우저 저장소에 기록하지 않고 현재 페이지 메모리에서만 사용합니다.
- Android 앱 검증기와 호환되는 서명 payload를 반환합니다. 앱 공개키는 `GUARDIAN_LICENSE_PUBLIC_KEY`, 서버 개인키는 `GUARDIAN_LICENSE_PRIVATE_KEY` Secret으로 분리합니다.
- API 전용 GitHub Actions에서 JavaScript 구문 검사와 암호학/토큰 호환성 테스트를 수행하도록 추가했습니다.
- 아직 호스팅 배포, 실제 PostgreSQL 연결 검증, 운영 키/주소 주입 후 Android↔서버 end-to-end 검증, Google Play Billing 및 결제 webhook은 완료되지 않았습니다. Android 네트워크 클라이언트와 설정 UI 소스는 추가되어 있습니다. 운영 서버가 존재한다고 간주하지 않습니다.

### Android 앱 통합 진행 사항
- 앱 설치별 무작위 UUID를 생성하고 SHA-256 기기 바인딩 값으로 변환합니다. Android ID·광고 ID는 사용하지 않습니다.
- 서버 서명 entitlement를 저장하기 전에 RSA 서명, 상품/권한, 발급·만료 시각 및 현재 설치 기기 바인딩을 검증합니다. 저장된 토큰도 앱 설정 화면을 표시할 때마다 다시 검증하며 만료·위조·다른 설치 토큰은 Pro 권한에서 제외합니다.
- 공개키는 `GUARDIAN_LICENSE_PUBLIC_KEY` 환경 변수 또는 `guardianLicensePublicKey` Gradle 속성으로 빌드 시 주입하도록 연결했습니다. 실제 운영 공개키가 비어 있으면 Pro 라이선스는 활성화되지 않습니다.
- 설정 화면은 검증된 Pro 토큰이 있을 때만 PRO로 표시하고, 그 외에는 FREE로 표시합니다. DNS 보호 기능은 라이선스 상태와 독립적으로 유지됩니다.
- 라이선스 활성화 API 호출, 키 입력·갱신·기기 해제 UI, 관리자 발급·정지 화면은 소스에 연결되어 있습니다. 다만 운영 API 주소·공개키·서버 배포가 완료되지 않아 실제 운영 서버와의 end-to-end 활성화는 아직 검증되지 않았습니다. 결제 검증도 미구현입니다.

### Android 라이선스 API 클라이언트
- 앱은 `GUARDIAN_LICENSE_API_BASE_URL` 또는 `guardianLicenseApiBaseUrl` Gradle 속성으로 HTTPS API 기본 주소를 주입받습니다. 리디렉션을 따르지 않고 요청/응답 크기와 연결·읽기 시간을 제한합니다.
- 설정 화면에서 라이선스 키 활성화, 현재 기기 라이선스 갱신, 등록 해제를 실행합니다. 요청은 UI 스레드 밖에서 수행하며 키 원문은 기기에 저장하지 않습니다.
- 운영 API URL 및 RSA 공개키가 비어 있으면 라이선스 활성화가 되지 않습니다. 운영 서버를 임의 주소로 가정하지 않습니다.
