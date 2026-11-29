# Google Play 출시 정책 및 제출 체크리스트

이 문서는 Guardian AdBlock의 Play 배포를 위한 출시 게이트입니다. 빌드·서명 검증 통과와 Google Play 정책 승인 여부는 서로 다른 검증 항목입니다.

## 앱 내 데이터 공개 및 동의

- [x] VPN 시작 전에 DNS 보호 데이터 처리 안내를 별도로 표시하고 명시적 동의를 받도록 구현
- [x] DNS 질의 도메인 이름이 선택한 업스트림 DNS 서버로 전달된다는 사실 표시
- [x] UDP/TCP는 전송 구간 암호화가 없고 DoT/DoH는 TLS를 사용한다는 사실 표시
- [x] Guardian 라이선스·업데이트 서버로 DNS 기록을 전송하지 않는다는 범위 한정 설명
- [x] 설치 앱 보안 점검 전에 앱 이름·패키지명·요청 권한·대상 SDK·설치 출처·서명 인증서 존재 여부의 로컬 처리 안내와 동의
- [ ] 실제 Android API 35 에뮬레이터에서 두 동의 흐름과 거부 시 VPN/스캔이 시작되지 않는지 통합 검증

## VpnService 선언

- [ ] Play Console VpnService 선언 양식 제출 및 승인
- [ ] 앱 핵심 기능을 DNS 기반 광고·추적·악성 도메인 차단 및 기기 보안/방화벽 기능으로 정확히 설명
- [ ] Play 등록정보에 VpnService 사용 목적과 DNS 처리 범위 명시
- [ ] 검토용 동영상에 앱 내 별도 공개·동의 화면과 VPN 보호 동작 포함
- [ ] DNS 업스트림 전송 방식의 실제 암호화 수준과 개인정보 처리방침을 일치시킴
- [ ] 사용자 트래픽을 수익화 목적으로 리디렉션하거나 조작하지 않는지 릴리스 빌드 검증

## 설치 앱 목록 권한

- [ ] `QUERY_ALL_PACKAGES` 권한 선언 양식 제출
- [ ] 설치 앱 보안 점검이 Guardian의 핵심 기기 보안 기능에 해당하는지 근거 제출
- [ ] 전체 앱 목록 접근이 필요한 이유와 더 제한적인 패키지 가시성으로 대체할 수 없는 이유 설명
- [ ] 설치 앱 목록이 기기 안에서만 사용되고 광고·분석·판매에 이용되지 않는다는 설명 제출

## 배포 빌드 및 권한

- [x] Play 배포 변형에서 `REQUEST_INSTALL_PACKAGES` 제외
- [x] 직접 APK 배포 변형과 Play 배포 AAB의 권한 차이 검사
- [x] 운영 개인 서명키가 없으면 릴리스 APK/AAB 작업이 실패하도록 설정
- [ ] 실제 소유자 관리 운영 서명키 생성 및 안전한 백업
- [ ] 서명키를 CI 비밀 저장소에 등록하고 소유자 지문을 고정
- [ ] Play App Signing 설정과 업로드 키 지문 대조

## 구독 및 운영 백엔드

- [x] Google Play Billing Client, 서버측 구매 토큰 검증, RTDN 인증·처리 코드 구현
- [x] Google Play 구독 DB migration 007을 API CI 및 Neon 운영 배포 워크플로에 포함
- [ ] 실제 Play Console 월간/연간 상품 ID 생성 및 앱 빌드 변수 등록
- [ ] Google Play Developer API 서비스 계정 및 권한 설정
- [ ] Pub/Sub RTDN 토픽·구독 및 OIDC 발신자 검증 환경 변수 등록
- [ ] Neon 운영 DB에 migration 007 적용
- [ ] 테스트 트랙에서 구매·보류·취소·유예·만료·환불·복원 전체 시나리오 검증

## 공개 문서 및 Play Console

- [ ] 이 개인정보 처리방침을 공개 HTTPS URL로 게시
- [ ] Play Console Data safety 답변을 실제 DNS·설치 앱·라이선스·지원 데이터 처리와 일치
- [ ] 스토어 등록정보에 VPN 사용, 광고 차단 범위 및 제한사항 표시
- [ ] 지원 연락처, 개발자 정보, 콘텐츠 등급 및 대상 연령 검토
- [ ] Play Console 정책 심사 승인

공식 참고:
- VpnService 정책: https://support.google.com/googleplay/android-developer/answer/12564964?hl=ko
- QUERY_ALL_PACKAGES 정책: https://support.google.com/googleplay/android-developer/answer/10158779
- Android 패키지 가시성: https://developer.android.com/training/package-visibility/declaring
