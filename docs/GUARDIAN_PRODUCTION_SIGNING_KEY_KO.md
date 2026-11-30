# Guardian Android 운영 서명키 소유·등록 절차

## 보안 경계

운영 APK 서명키는 개발용 CI 키와 별개인 소유자 전용 장기 키입니다. 키 생성은 소유자의 Windows PC에서 수행합니다. 개인키 파일이나 암호를 저장소, 대화, 빌드 산출물에 저장하지 않습니다.

운영 키의 Android alias는 `guardian-release`이며, 생성 후 모든 업데이트 서명에 계속 사용해야 합니다. 분실하면 동일 패키지의 기존 설치본을 정상 업데이트할 수 없으므로 오프라인 암호화 백업을 최소 2개 보관하십시오. 임의 회전 또는 재생성은 금지합니다. 도구는 Android 서명키 관련 파일이 이미 존재하면 덮어쓰지 않으며, 같은 `secrets` 폴더 안의 필터·라이선스 키 등 다른 운영 비밀 파일은 그대로 보존합니다.

## 키 생성

1. Windows에 JDK 17 이상과 GitHub CLI(gh)를 설치하고 Guardian 저장소에 인증합니다.
2. Guardian 저장소 루트에서 PowerShell을 열어 실행합니다.

    Set-ExecutionPolicy -Scope Process Bypass
    .\scripts\New-GuardianProductionSigningKey.ps1

3. 강력하고 고유한 암호 2개를 입력합니다(각각 20자 이상).
4. 기본 경로는 기존 운영 배포 체계와 동일한 `%LOCALAPPDATA%\Guardian\secrets` 입니다. `GUARDIAN_DATA_DIR`가 설정되어 있으면 해당 경로 아래 `secrets` 폴더를 사용합니다. 개인키는 `guardian-release.jks`에 저장하고, 암호는 `guardian-release-store-password.dpapi` 및 `guardian-release-key-password.dpapi`로 현재 Windows 사용자 DPAPI 보호를 적용합니다. 이는 기존 `Prepare-GuardianProductionRelease.ps1`의 경로·파일명·형식과 호환됩니다.
5. 공개 인증서 SHA-256 지문을 확인하고 JKS와 암호를 별도 오프라인 암호화 매체에 백업합니다.

## GitHub Actions Secret 등록

백업을 마친 뒤 저장소 루트에서 GitHub CLI의 현재 대상 저장소를 먼저 확인합니다.

    gh repo view --json nameWithOwner

결과가 justinhblee-prog/guardian인지 확인한 다음 실행합니다.

    .\scripts\New-GuardianProductionSigningKey.ps1 -ConfigureGitHubSecrets

스크립트가 다음 네 가지 Actions Secrets를 표준 입력으로 등록합니다.

- GUARDIAN_RELEASE_KEYSTORE_BASE64
- GUARDIAN_RELEASE_STORE_PASSWORD
- GUARDIAN_RELEASE_KEY_ALIAS
- GUARDIAN_RELEASE_KEY_PASSWORD

개인키 파일을 저장소에 복사하거나 커밋하지 않습니다.

## 별도 키 체계

Android 앱 서명키는 APK/AAB 설치 업데이트의 연속성을 보장합니다. 필터 manifest 서명키와 라이선스 서명키는 별도 키 쌍이며 Android 앱에는 해당 공개키만 주입합니다. 이 도구는 Android 앱 서명키만 생성합니다.

## 운영 배포 게이트

Secret 등록만으로 운영 배포가 완료되는 것은 아닙니다. 실제 서명 APK/AAB 생성, 인증서 SHA-256 일치, 신규 설치 및 기존 버전 업그레이드 검증이 모두 통과해야 합니다. 운영 Release workflow의 필터 재배포 승인, HTTPS 서비스 URL, 필터/라이선스 공개키 및 production versionCode 조건도 별도로 충족해야 합니다.

workflow의 일회성 임시 키는 파이프라인 검증용이며 운영 키로 사용하면 안 됩니다. 이미 운영 키가 존재한다면 새 키를 만들지 말고 기존 키 복구/등록 절차를 먼저 수행하십시오.
