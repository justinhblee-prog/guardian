# Guardian License Manager (Windows)

Guardian 사용자 앱과 분리된 관리자 전용 Windows 데스크톱 앱입니다. WPF / .NET 8 기반이며 현재 Guardian License API의 관리자 엔드포인트와 통신합니다.

## Windows 설치 프로그램
GitHub Actions 산출물:
- `guardian-license-manager-installer-win-x64`: Windows 10/11 x64 설치 프로그램
- `guardian-license-manager-portable-win-x64`: 자체 포함 실행 파일
- 설치 버전: `0.1.0-dev`
- 기본 설치 위치: `C:\Program Files\Guardian License Manager`
- 시작 메뉴 바로 가기 및 선택형 바탕 화면 바로 가기
- Windows 앱 목록에서 제거 지원
- CI에서 무인 설치 후 실행 파일 확인 및 제거 스모크 테스트
- 코드 서명 전이므로 SmartScreen 경고가 표시될 수 있습니다.

## 현재 구현 범위
- HTTPS License API 연결 및 관리자 이메일 OTP 로그인
- OTP 인증 후 서버가 발급하는 `HttpOnly; Secure` 관리자 세션 쿠키를 앱 메모리의 CookieContainer로 유지
- 연결 해제 시 서버 로그아웃 요청 및 로컬 세션 쿠키 만료
- 라이선스 목록/상태/기기 수 조회
- 7일, 30일, 90일, 365일, 직접 입력 및 영구 라이선스 발급
- 발급 키 복사 및 라이선스 정지
- 제품 업데이트 게시 manifest 조회 (읽기 전용)

## API 호환성 및 제한
- 영구 라이선스는 API 계약에 맞춰 `planCode=lifetime`, `validDays=0`으로 요청합니다.
- 제품 업데이트 화면은 현재 `GET /v1/admin/updates` 응답을 조회하는 읽기 전용 화면입니다.
- 업데이트 게시 기능은 구현되지 않았습니다. 현재 서버는 단순 URL 등록이 아니라 업로드 URL 발급, APK 업로드, 파일 크기/SHA-256 검증, manifest 게시의 별도 단계를 요구합니다. 해당 절차를 완성하기 전에는 앱에서 업데이트를 게시할 수 있다고 표시하지 않습니다.
- 데스크톱 앱은 `POST /v1/admin/auth/request-code`와 `POST /v1/admin/auth/verify-code`를 사용합니다. 서버가 발급한 관리자 세션 쿠키로 라이선스 API에 접근하며 Bearer 토큰을 입력하거나 저장하지 않습니다.
- 이 데스크톱 OTP 흐름은 서버에 `GUARDIAN_ADMIN_EMAIL`, 32자 이상의 `GUARDIAN_ADMIN_AUTH_SECRET`, `GUARDIAN_ADMIN_SMTP_HOST`, `GUARDIAN_ADMIN_SMTP_USER`, `GUARDIAN_ADMIN_SMTP_PASS` 및 SMTP 발신자 설정이 구성되어 있어야 합니다. 해당 서버 설정은 이 PR에서 변경하지 않습니다.
- Neon Auth 전용 로그인(브라우저 기반 OAuth/OTP)은 별도 흐름이며 이 데스크톱 앱의 이메일 OTP UI와 동일하다고 간주하지 않습니다.
- API 주소는 HTTPS를 사용해야 합니다. 개인키/DB 비밀번호를 앱에 저장하지 않습니다.

## 아직 구현되지 않은 항목
- Neon Auth 전용 브라우저 로그인 및 세션 갱신
- 업데이트 바이너리 선택/업로드, signer SHA-256 및 versionCode 자동 추출, 서명 검증, 게시·롤백
- 고객 검색/편집, 기기 상세 관리, 감사 로그 화면
- 앱 코드 서명 및 자동 업데이트
