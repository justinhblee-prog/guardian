# Guardian 필터 자동 수집·서명·배포 운영

## 자동 실행

- 매일 한국시간 오전 4시 (UTC 19:00) GitHub Actions가 실행됩니다.
- 실행 위치: `.github/workflows/guardian-daily-filter-publish.yml`
- 수집·검증·서명: `server/filter-distribution/scripts/update-filters.mjs`
- 공개 배포 위치: `guardian-filter-data` 브랜치
- Android 다운로드 기본 원본: `https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/`

노트북, 모바일, 개인 PC가 켜져 있을 필요가 없습니다. GitHub Actions 예약 실행이 수집부터 게시까지 수행합니다.

## 일회성 저장소 구성값

GitHub 저장소의 Settings → Secrets and variables → Actions에 다음 값을 안전하게 등록해야 합니다.

### Repository secret

- `GUARDIAN_FILTER_SIGNING_PRIVATE_KEY`: 현재 Android 앱에 고정된 공개키와 짝을 이루는 RSA 개인키 PEM. 기존 운영키를 재사용하며 새 키를 임의 생성하거나 교체하지 않습니다.
- `GUARDIAN_MANIFEST_PUBLIC_KEY`: Android 앱 빌드에 고정된 필터 RSA 공개키(Base64). secret 또는 variable로 등록할 수 있으며, workflow는 개인키에서 추출한 공개키와 일치하지 않으면 게시를 거부합니다.

### Repository variable

- `GUARDIAN_FILTER_SOURCES_JSON` (제3자 필터를 추가할 때만 필요): 재배포 권리·출처 검토가 완료된 외부 source 목록 JSON. 값이 비어 있으면 Guardian 자체 기본 규칙만 게시합니다. 값이 비어 있지 않은데 JSON이 잘못되었거나 `sources` 배열 형식이 아니면 설정 오류로 전체 실행을 실패 처리하며, Guardian 자체 규칙 게시로 조용히 전환하지 않습니다. 외부 source를 넣을 때는 각 항목에 실제 검토 완료 사실을 확인한 `redistributionApproved: true`, 추적 가능한 `redistributionApprovalRef`, 전체 upstream commit SHA, 출처 검토 및 증거 참조가 모두 있어야 합니다.

제3자 source는 기존 운영 승인 검증기를 source별로 실행해 통과한 항목만 수집합니다. 승인 근거가 없으면 해당 source의 공개 manifest·signature·필터 경로도 현재 배포 목록에서 제거합니다. 공개 라이선스 이름만으로 재배포 권한을 추정하거나 승인 플래그를 자동으로 true로 바꾸지 않습니다. Guardian 자체 기본 규칙은 별도의 `guardian_base` manifest로 게시되므로 외부 source 승인 여부에 종속되지 않습니다. 승인된 외부 upstream이 일시적으로 응답하지 않거나 다운로드·검증에 실패해도 해당 외부 수집 단계만 실패 처리하고 자사 기본 manifest 검증·게시를 계속합니다. 다만 최종 원본에는 `guardian_base`와 현재 승인된 source만 남을 수 있습니다.

## 처리 단계

1. 기존 `guardian-filter-data` 브랜치의 manifest와 버전 파일을 가져와 anti-rollback 기준으로 사용
2. 제3자 source는 기존 권리·출처 승인 검증기를 통과한 항목만 HTTPS로 수집하고 미승인 항목은 공개 현재 목록에서 제거
3. Guardian 소유 `shared/filter_rules.txt`를 독립 source ID `guardian_base`로 수집
4. UTF-8, NUL, 파일 크기, 최소 규칙 수, 전체 배치 크기 검사
5. SHA-256 계산 및 RSA-SHA256 manifest 서명
6. 개인키에서 공개키를 추출해 Android 신뢰 공개키와 일치 여부 확인
7. manifest 서명과 필터 SHA-256 재검증
8. 버전 고정 필터 파일과 서명을 먼저 게시하고 manifest를 마지막 커밋으로 게시
9. 이전 승인 버전 파일은 롤백 용도로 유지

개인키, 원본 설정, 임시 파일은 공개 브랜치에 게시하지 않습니다.

## 상태 확인

- Workflow: GitHub Actions → Guardian Daily Filter Build and Publish
- 공개 origin: GitHub 저장소의 `guardian-filter-data` 브랜치
- Guardian 기본 manifest: `https://raw.githubusercontent.com/justinhblee-prog/guardian/guardian-filter-data/guardian_base.manifest` (제3자 승인 후 예: `adguard.manifest`)

예약 실행은 main 브랜치에 workflow가 반영된 후 활성화됩니다. 최초 실제 실행 성공, 공개 manifest 접근, Android 실기기 다운로드·서명 검증까지 확인하기 전에는 운영 자동화 완료로 표시하지 않습니다.


## Guardian 자체 기본 규칙은 독립 게시

`guardian_base` source는 `shared/filter_rules.txt`의 Guardian 소유 기본 규칙만 별도 manifest로 서명합니다. 최소 규칙 수는 10개이며 앱은 고정된 RSA 공개키, detached signature, SHA-256, 규칙 수를 확인한 뒤에만 캐시합니다. 번들 기본 규칙은 항상 유지되므로 이 원격 source가 없더라도 VPN 시작이 차단되지 않습니다.

제3자 커뮤니티 source는 `prepare-approved-sources.mjs`가 기존 운영 권리·출처 검증기를 source별로 그대로 실행해 통과한 항목만 수집합니다. 미승인 항목은 승인값을 변경하지 않고 건너뜁니다. 게시 전에 이전 공개 origin에서 해당 source의 현재 manifest, signature, 필터 경로를 제거해 승인 상태가 취소된 source가 현재 목록으로 계속 노출되지 않도록 합니다. 승인되지 않은 버전의 immutable 파일까지 법률상 권리가 있다고 간주하지 않습니다.

`guardian_base` 게시도 기존 Android 고정 공개키와 짝을 이루는 저장소 서명 개인키가 설정되어 있어야 합니다. 코드를 main에 반영한 후 실제 Actions 게시, `guardian-filter-data/guardian_base.manifest` 접근, 앱의 서명 다운로드까지 확인하기 전에는 운영 배포 완료로 표시하지 않습니다.
