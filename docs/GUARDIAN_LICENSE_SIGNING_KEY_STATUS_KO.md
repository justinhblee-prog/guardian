# Guardian PRO 라이선스 서명키 운영 상태

기준일: 2026-11-29 UTC

## 현재 키 체계

- 알고리즘: RSA 3072-bit
- 서명 형식: PKCS#8 PEM private key / X.509 SubjectPublicKeyInfo public key
- 공개키 SHA-256 지문: `8333fed0b3edb0fb910d29c076bea13ca2f6f7c8fc3dd82de24ec7a00dfdb3c3`
- Android 검증 공개키: `android/app/build.gradle.kts`의 `GUARDIAN_LICENSE_PUBLIC_KEY` 기본값
- 서버 개인키 및 조회용 비밀값: Neon `guardianapi` Function 환경변수
  - `GUARDIAN_LICENSE_PRIVATE_KEY`
  - `GUARDIAN_LICENSE_LOOKUP_SECRET`
- 배포된 Neon Function 버전: 10 (Node.js 24, 배포 완료)
- 서버 준비 상태 검사에서 개인키와 Android 공개키의 일치 여부를 검증하는 코드가 버전 10에 배포되었습니다.
- 공개키 값도 서버 Function 환경에 함께 등록되어 배포 스크립트의 키 일치 검증과 운영 추적에 사용됩니다.

개인키와 조회용 비밀값은 저장소, APK, 소스 ZIP, 일반 로그에 포함하지 않습니다. 공개키만 Android 앱에 포함합니다.

## 키 교체 전 확인

기존 키를 바꾸면 이전 공개키만 포함한 앱은 새 키로 서명된 라이선스 토큰을 검증할 수 없습니다. 따라서 임의 회전은 금지합니다. 2026-11-29 키 전환 전 운영 DB의 `licenses` 및 `activations` 행 수는 각각 0이어서 기존 발급 라이선스/기기 바인딩은 확인되지 않았습니다.

## 검증 범위와 남은 운영 항목

- RSA 3072-bit 키 쌍 생성 및 Android 공개키 고정: 완료
- Neon Function 개인키·조회용 비밀값 환경변수 등록: 완료
- 기존 운영 라이선스 데이터가 없는지 읽기 전용 DB 조회: 완료 (0 licenses / 0 activations)
- 실제 라이선스 발급·활성화·갱신·해제의 종단 간 검증: 미완료
- 개인키의 Neon 외부 암호화 오프라인 백업 및 복구 리허설: 미완료
- GitHub Actions 배포 Secret에 동일 개인키/조회용 비밀값을 등록하는 작업: 현재 연결 도구로 Secret 쓰기 불가; Neon 운영 Function은 직접 구성 완료

라이선스 발급을 운영 개시로 표시하려면 발급·활성화·갱신·해제 API의 실제 왕복 검증과 키 백업/복구 리허설을 모두 통과해야 합니다.
