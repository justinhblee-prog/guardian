# Guardian 필터 manifest 서명키 소유·등록 절차

## 키 분리와 보안 경계

필터 manifest 서명키는 Android APK 서명키와 PRO 라이선스 서명키와 별개의 RSA 키 쌍입니다.

- 개인키는 소유자 Windows PC에서 생성합니다.
- GitHub에는 `GUARDIAN_FILTER_SIGNING_PRIVATE_KEY` Actions Secret으로만 등록합니다.
- Android에는 `GUARDIAN_MANIFEST_PUBLIC_KEY` 공개키만 빌드 변수로 주입합니다.
- manifest 배포 원본은 `https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/` 입니다.
- 개인키를 저장소, APK, 대화, 로그 또는 공개 산출물에 넣지 않습니다.

## 생성 및 등록

Guardian 저장소 루트에서 PowerShell 7을 열고 실행합니다.

```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\scripts\New-GuardianFilterManifestSigningKey.ps1 -ConfigureGitHubSecrets
```

별도 GitHub CLI 인증이 필요하며, 대상 저장소가 `justinhblee-prog/guardian`인지 도구가 확인합니다. 강력하고 고유한 백업 암호(20자 이상)를 두 번 입력합니다.

도구가 생성하는 파일은 Guardian 데이터 경로의 `secrets` 폴더에 저장됩니다.

- `guardian-filter-signing-private-key.dpapi`: 현재 Windows 사용자 DPAPI 보호 개인키
- `guardian-filter-signing-private-key.encrypted.json`: PBKDF2-HMAC-SHA256 600,000회 및 AES-256-GCM으로 암호화한 이식 가능한 PKCS#8 개인키 백업
- `guardian-filter-manifest-public-key.x509.b64`: Android에 고정할 공개키
- `guardian-filter-manifest-key-metadata.json`: 공개키 지문과 키 메타데이터

암호화 백업 암호는 도구가 저장하지 않습니다. 오프라인 암호 관리자에 별도로 보관하고, 암호화 백업 파일은 서로 다른 안전한 위치에 2개 이상 보관하십시오.

`-ConfigureGitHubSecrets`는 기존 동일 이름의 Secret/Variables가 하나라도 있으면 덮어쓰지 않고 중단합니다. 기존 키가 있다면 새 키를 만들지 말고 백업에서 복구하십시오.

## 백업 복구

새 Windows 사용자/PC에서 암호화 백업을 Guardian 비밀 폴더로 복구하고 GitHub에 재등록합니다.

```powershell
.\scripts\New-GuardianFilterManifestSigningKey.ps1 -RestoreEncryptedBackup "D:\GuardianBackup\guardian-filter-signing-private-key.encrypted.json" -ConfigureGitHubSecrets
```

복구 시 백업 암호를 입력합니다. 복구 도구는 공개키와 SHA-256 지문이 백업 메타데이터와 일치하는지 확인합니다.

## GitHub 설정

도구는 다음 설정만 등록합니다.

- Secret: `GUARDIAN_FILTER_SIGNING_PRIVATE_KEY`
- Variable: `GUARDIAN_MANIFEST_PUBLIC_KEY`
- Variable: `GUARDIAN_MANIFEST_BASE_URL`

`GUARDIAN_FILTER_SOURCES_JSON`은 자동 생성하거나 임의 승인하지 않습니다. 각 upstream의 고정 커밋, 라이선스, 출처 추적, 재배포 권리 및 승인 근거를 검토한 뒤 별도로 설정해야 합니다. 예제 설정의 `redistributionApproved=false` 상태에서는 정기 게시가 의도적으로 중단됩니다.

## 운영 검증 게이트

키 생성과 GitHub 등록만으로 필터 배포가 완료되는 것은 아닙니다. 다음 단계가 별도로 통과해야 합니다.

1. 승인된 필터 원본 설정 및 재배포 증빙
2. `guardian-filter-data` 브랜치 첫 게시와 서명 manifest 생성
3. Android 운영 빌드에 동일 공개키와 HTTPS 원본 주소 주입
4. APK에서 서명, SHA-256, manifest 버전 및 anti-rollback 검증
5. 새 필터 다운로드·캐시 적용·오류 복구 확인

필터 manifest 서명키를 분실하거나 임의 회전하면 기존 앱의 공개키와 불일치합니다. 기존 키 백업을 복구하는 것이 기본이며, 공개키 변경은 앱 업데이트와 전체 manifest 재서명 계획을 함께 수행해야 합니다.
