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
- HTTPS License API 연결, 관리자 Bearer 토큰은 프로세스 메모리에만 보관
- 라이선스 목록/상태/기기 수 조회
- 7일, 30일, 90일, 365일, 직접 입력 및 영구 라이선스 발급
- 발급 키 복사 및 라이선스 정지
- 제품 업데이트 게시 manifest 조회

## API 호환성 및 제한
- 영구 라이선스는 API 계약에 맞춰 `planCode=lifetime`, `validDays=0`으로 요청합니다.
- 제품 업데이트 화면은 현재 `GET /v1/admin/updates` 응답을 조회하는 읽기 전용 화면입니다.
- 업데이트 게시 기능은 구현되지 않았습니다. 현재 서버는 단순 URL 등록이 아니라 업로드 URL 발급, APK 업로드, 파일 크기/SHA-256 검증, manifest 게시의 별도 단계를 요구합니다. 해당 절차를 완성하기 전에는 앱에서 업데이트를 게시할 수 있다고 표시하지 않습니다.
- 데스크톱 앱의 Bearer 인증은 서버의 레거시 관리자 토큰 호환 경로를 사용합니다. 기본 관리자 인증은 이메일 OTP/Neon Auth 세션이며, 운영 서버에서 레거시 Bearer 경로가 비활성화되어 있으면 데스크톱 앱은 인증할 수 없습니다.
- API 주소는 HTTPS를 사용해야 합니다. 개인키/DB 비밀번호를 앱에 저장하지 않습니다.

## 아직 구현되지 않은 항목
- Neon Auth 이메일 OTP를 이용한 데스크톱 로그인 및 세션 갱신
- 업데이트 바이너리 선택/업로드, signer SHA-256 및 versionCode 자동 추출, 서명 검증, 게시·롤백
- 고객 검색/편집, 기기 상세 관리, 감사 로그 화면
- 앱 코드 서명 및 자동 업데이트
