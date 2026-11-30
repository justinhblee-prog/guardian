# Guardian 고객 라이선스 발급 운영 절차

이 문서는 현재 License API 및 Android 관리자 발급 화면의 구현을 기준으로 합니다. 실제 고객 발급은 결제/계약 승인 근거를 확인한 운영자만 수행합니다. QA 테스트 발급과 유료 고객 발급을 혼용하지 않습니다.

## 현재 구현된 발급 정책

- 공통 제품 코드: `guardian-pro` (Android/Windows 공용)
- 고정 기간: `short_7d` 7일, `monthly_30d` 30일, `quarterly_90d` 90일, `annual_365d` 365일
- 영구 기간: `lifetime`, `validDays=0`, DB `expires_at=NULL` (100년짜리 기간제로 대체하지 않음)
- 직접 입력: `custom`, 1~36,500일
- 최대 기기 수: 1~20대
- 기본값: 연간 365일, 1대
- 고객 연결: 고객명과 이메일을 함께 입력하며, 주문번호는 선택
- 동일 이메일 고객은 기존 고객 레코드에 연결되고 이름이 갱신됩니다.
- 라이선스 키 원문은 발급 응답에서 한 번만 반환됩니다. DB에는 salt/hash 및 HMAC 조회 인덱스만 보관합니다.
- 영구 라이선스의 서명 entitlement도 갱신·정지 통제를 위해 최대 24시간 유효합니다. 따라서 영구 권한은 만료일이 없지만, 앱은 서버에 주기적으로 재검증해야 합니다.

**운영 상태 (2026-11-30 확인):** Neon 운영 DB의 `licenses.expires_at`은 `YES`(NULL 허용)이며 migration `008_perpetual_licenses.sql` 적용과 스키마 검증이 완료되었습니다. 기존 라이선스 데이터는 변경하지 않았습니다. Google Play 구매/RTDN 테이블(`google_play_purchases`, `google_play_rtdn_events`)은 아직 없어 migration `007_google_play_billing.sql` 적용이 남아 있습니다. 운영 `/ready`는 HTTP 200을 반환하고 Android에 고정된 공개키 지문과 최신 RSA-SHA256 `signerProof`가 읽기 전용 검증(run 46347864532)에서 확인되었습니다. 다만 현재 Neon Function 배포는 #11(2026-11-29 생성)이므로 최신 관리자 발급 API 및 영구 라이선스 처리 코드가 운영에 반영되었다고 간주하지 않습니다. 승인된 라이선스 배포가 완료된 뒤 Function 배포 ID, `/ready`, 영구 라이선스 발급·활성화·상태·갱신을 별도로 확인하기 전에는 실제 고객 발급을 완료 처리하지 마십시오.

가격, 무료 체험 기간, 환불/만료 후 유예기간, 자동 갱신 및 결제 연동은 이 API가 자동 결정하지 않습니다. 실제 결제 승인 확인 없이 유료 라이선스를 발급하지 마십시오.

## Android 앱 또는 웹 관리자에서 발급

1. Android 앱의 설정에서 관리자 기능으로 이동하거나 Neon Function의 HTTPS `/admin`을 엽니다.
2. 서버 운영자가 별도로 발급·전달한 관리자 API 비밀값으로 인증합니다. 이 값은 Guardian 앱 비밀번호, 고객 라이선스 키, Google 계정 비밀번호가 아니며 앱에서 새로 생성할 수 없습니다.
3. 고객명과 이메일, 선택적 주문번호를 입력합니다.
4. 승인된 상품을 선택합니다. 영구는 `영구`를 선택하면 기간이 자동으로 0일로 설정됩니다. 직접 입력은 1~36,500일입니다.
5. 허용 기기 수를 지정하고 발급합니다.
6. 발급 키는 한 번만 표시되므로 안전한 채널에 보관·전달합니다. 페이지를 닫거나 새로고침하면 원문 키를 다시 볼 수 없습니다.
7. 라이선스 목록과 감사 기록에서 상태, 만료일(영구는 `영구`) 및 기기 등록 현황을 확인합니다.

## API 계약

관리자 인증 헤더: `Authorization: Bearer <GUARDIAN_ADMIN_TOKEN>`

발급 요청: `POST /v1/admin/licenses`

영구 라이선스 요청 예시(테스트용 형식이며 실제 고객 정보/키가 아닙니다):

```json
{
  "planCode": "lifetime",
  "validDays": 0,
  "maxDevices": 1,
  "customer": {
    "name": "고객명",
    "email": "customer@example.com",
    "orderRef": "결제 주문번호"
  }
}
```

기간제 요청은 상품 코드와 일수가 일치해야 합니다. 응답에는 `license.license_ref`, `license.expires_at`, `license.max_devices` 및 최초 1회 표시되는 `licenseKey`가 포함됩니다. 실제 키는 로그나 문서에 복사해 넣지 마십시오.

## 관리자 API 비밀값

- `GUARDIAN_ADMIN_TOKEN`은 Neon Function의 서버 환경변수이며 Android 앱이나 웹 페이지에 내장되지 않습니다.
- Android 앱은 입력한 토큰을 Android Keystore AES-GCM으로 암호화해 해당 기기에 저장합니다. 웹 관리자 화면은 페이지 메모리에만 보관하고 브라우저 저장소에 기록하지 않습니다.
- 기존 토큰 원문은 Neon Function 메타데이터에서 조회할 수 없습니다. 분실 시 GitHub Secret `GUARDIAN_ADMIN_TOKEN`을 교체하고 보호된 main 전용 workflow로 Function을 재배포해야 하며, 이 과정에서 이전 토큰은 무효화됩니다.
- 토큰 교체는 운영자 인증·배포 권한이 확인된 뒤 보호된 운영 절차로 수행합니다. PR #362 Draft 상태에서는 운영 토큰을 교체하지 않습니다.

## 정지 및 기기 관리

- 라이선스 정지: 관리자 화면에서 해당 라이선스를 정지합니다. 활성 기기도 함께 해제됩니다.
- 기기 1대 해제: 해당 라이선스의 기기 목록에서 해당 기기만 해제합니다.
- 모든 발급/정지/활성화/기기 해제 동작은 감사 기록으로 남깁니다.

## 운영 전제 및 미완료 사항

- 운영 라이선스 서명 개인키와 HMAC 비밀값은 Neon Function의 보호된 서버 환경에만 둡니다. 앱에는 검증 공개키만 포함합니다.
- 실제 고객 발급은 고객 식별정보와 결제/계약 승인 근거가 확보된 후에만 수행합니다.
- 결제 게이트웨이/웹훅, 자동 결제 검증, 영수증, 고객 이메일 자동 전달, 가격 정책, 환불/분쟁 처리 및 관리자 권한 분리는 별도 운영 결정과 구현이 필요합니다.
- Production DB migration 007, 최신 License API 배포, 실제 운영 API의 Lifetime 발급·활성화·상태·갱신 검증, Android 실기기 검증은 별도로 확인해야 합니다.
