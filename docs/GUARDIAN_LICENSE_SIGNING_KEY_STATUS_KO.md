# Guardian PRO 라이선스 서명키 운영 상태

기준일: 2026-12-01 UTC

## 현재 키 체계

- 서명 알고리즘: RSA-SHA256
- 요구 공개키 강도: RSA 2048-bit 이상
- Android 빌드는 운영 API의 공개 `/ready` 응답에서 signer public key와 proof를 읽고, 고정된 SHA-256 지문과 RSA-SHA256 proof를 검증한 뒤 검증된 공개키만 해당 빌드의 `GUARDIAN_LICENSE_PUBLIC_KEY` 환경으로 주입합니다.
- 현재 운영 signer 및 Android 빌드 검증 지문: `8333fed0b3edb0fb910d29c076bea13ca2f6f7c8fc3dd82de24ec7a00dfdb3c3`
- 검증 기준 상수: `scripts/verify_live_guardian_signer.py`의 `EXPECTED_PUBLIC_KEY_SHA256`
- Neon Function 환경에는 `GUARDIAN_LICENSE_PRIVATE_KEY`, `GUARDIAN_LICENSE_PUBLIC_KEY`, `GUARDIAN_LICENSE_LOOKUP_SECRET`, `GUARDIAN_ADMIN_TOKEN`이 설정된 것으로 Function 메타데이터에서 확인됩니다. 실제 비밀값은 읽거나 문서화하지 않습니다.
- 현재 운영 Neon Function: `guardianapi`, deployment #17, Node.js 24, 상태 `completed`
- Function URL: https://br-shiny-mountain-bi4ia7g2-guardianapi.compute.c-5.ap-southeast-1.aws.neon.tech

개인키, 관리자 토큰, 조회용 비밀값은 저장소, APK, 소스 ZIP, 일반 로그에 포함하지 않습니다. 앱에는 공개키만 포함합니다. 기존 라이선스와 기기 활성화 데이터를 보존하며 이 검증 과정에서 키 회전이나 데이터 변경을 하지 않았습니다.

## 이전 서명 오류와 수정

2026-11-30에는 운영 Neon signer와 Android에 고정된 공개키 지문이 서로 달라 Android signer proof 검증이 실패했습니다. 원인은 운영 API의 개인키/공개키 쌍 자체가 아니라 Android 빌드에 사용된 공개키 설정 불일치였습니다.

2026-12-01 통합 검증에서 다음을 확인했습니다.

- 운영 API `GET /ready`: HTTP 200, DB 및 signer readiness 정상
- 공개 signer public key의 DER SHA-256: 위의 고정 지문과 일치
- 새 signer proof 6개 수집 및 RSA-SHA256 검증: 성공
- GitHub Actions Android build run `46559961180`, commit `2d3d8ce1a1e434546f41a71a4316721dba47318e`: `Verify live PRO license signer readiness and pin Android key` 성공
- 검증된 공개키는 해당 Android 빌드 job 환경에만 전달되며, 개인키·관리자 토큰·조회 비밀은 접근하거나 출력하지 않음

따라서 **운영 signer와 Android 빌드에 주입되는 공개키의 지문 불일치는 해결 및 CI에서 재검증됨**으로 판정합니다. 이는 실제 기기에서의 라이선스 활성화/갱신 성공이나 새 Neon Function 배포 완료를 의미하지는 않습니다.

## 완료 판정

- 운영 Neon Function `guardianapi`, deployment #17: completed
- 운영 DB 및 signer readiness: 확인됨
- 운영 signer proof와 Android 빌드 공개키 지문 일치: **통과**
- 공개 RSA-SHA256 signer proof 6개: **통과**
- License API 및 PostgreSQL 통합 테스트: 2026-12-01 통합 HEAD에서 성공
- Android 실기기 라이선스 활성화/갱신: 미검증
- PR #376의 신규 API 코드를 운영 Neon Function에 배포: 별도 main 배포 단계 대기

실제 기기에서 라이선스 활성화·상태 조회·갱신·해제가 확인되기 전에는 전체 라이선스 기능이 완료되었다고 표시하지 않습니다.
