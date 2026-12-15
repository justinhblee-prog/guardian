# Guardian 필터 원본 라이선스 감사

검토일: 2026-12-15

이 문서는 `server/filter-distribution/sources.example.json`의 7개 원본을 검토한 기록입니다. 법률 자문이나 외부 법무 의견서는 아닙니다. 2026-12-15 기준 `security` 한 건만 정확한 개별 원본·MIT 라이선스·고지 동봉 조건을 확인해 내부 엔지니어링 재배포 승인 기록을 남겼으며, 나머지 6개 원본은 계속 차단합니다.

## 현재 예제 소스와 공개 라이선스 표시

| Guardian sourceId | 원본 | 공개 저장소/라이선스 표시 | 운영 주의 |
|---|---|---|---|
| `adguard` | AdGuard DNS Filter (`filter_1.txt`) | GPL-3.0 — [AdGuardSDNSFilter](https://github.com/AdguardTeam/AdGuardSDNSFilter) | HostlistsRegistry가 제공하는 실제 파일의 구성·출처와 원본 라이선스 고지를 함께 확인합니다. |
| `1hosts_lite` | 1Hosts Lite (`filter_24.txt`) | MPL-2.0 — [1Hosts](https://github.com/badmojr/1Hosts) | MPL 적용 파일과 수정 여부를 분리 추적하고 고지를 보존합니다. |
| `oisd_big` | OISD Big (`filter_27.txt`) | GPL-3.0 — [OISD FAQ](https://oisd.nl/?p=faq) | OISD는 목록 자체의 GPL-3.0 표시를 FAQ에서 명시합니다. |
| `hagezi_normal` | HaGeZi Normal (`filter_34.txt`) | GPL-3.0 — [HaGeZi DNS Blocklists](https://github.com/hagezi/dns-blocklists) | GPL-3.0 라이선스와 최신 disclaimer의 재배포 조건을 확인합니다. |
| `hagezi_pro` | HaGeZi Pro (`filter_48.txt`) | GPL-3.0 — [HaGeZi DNS Blocklists](https://github.com/hagezi/dns-blocklists) | Normal과 Pro는 별도 버전·해시·고지로 관리합니다. |
| `security` | Steven Black 개별 작성 hosts 목록 (`data/StevenBlack/hosts`) | MIT — [StevenBlack/hosts](https://github.com/StevenBlack/hosts) · commit `a487e56cbcf32ba9ee9b52183d45361d289b5c12` | 집계 결과물이 아닌 저자 본인의 개별 목록만 사용합니다. MIT 전문·저작권 고지를 저장소 및 공개 CDN에 동봉합니다. 검토 기록 `ENGINEERING-COMPLIANCE-REVIEW-2026-12-15-SECURITY-001`. |
| `android_ads` | AWAvenue Ads Rule (`filter_53.txt`) | GPL-3.0 — [AWAvenue-Ads-Rule](https://github.com/TG-Twilight/AWAvenue-Ads-Rule) | 원본 LICENSE와 파일 내 출처·버전·라이선스 주석을 보존합니다. |

## 배포 전 필수 확인

1. 각 다운로드 파일의 원본 URL, 다운로드 시각, 원본 프로젝트 커밋/버전, SHA-256, 라이선스 식별자와 고지 파일을 릴리스 단위로 보관합니다.
2. GPL-3.0 또는 MPL-2.0 자료를 APK, Windows 설치 패키지 또는 서버를 통해 재배포할 때 필요한 라이선스 사본, 저작권/출처 고지, 수정 표시, 해당 자료의 대응 소스 제공 요건을 확인합니다.
3. 필터 파일은 가능하면 sourceId별로 원본 그대로 별도 저장·서명·배포합니다. 여러 라이선스 자료를 하나의 변형된 목록으로 합치면 출처와 라이선스 경계를 추적하기 어려워집니다.
4. Guardian의 자체 코드, 필터 데이터, 제3자 원본을 별도 구성요소로 관리하고, 단순 집합물인지 파생/결합 저작물인지에 대한 판단을 출시 전 법률 검토로 확정합니다. 이 문서는 Guardian 전체 코드의 라이선스가 자동으로 바뀐다거나, 반대로 어떤 의무도 없다고 단정하지 않습니다.
5. upstream 프로젝트의 FAQ/라이선스/출처가 바뀌거나 원본 파일에 새로운 제3자 목록이 포함되면 재검토합니다. upstream이 GPL로 배포한 목록이라도 그 안의 입력 데이터가 모두 동일한 라이선스를 가진다고 가정하지 않습니다.
6. 검토가 끝나지 않은 source는 상용 운영 배포 설정에서 활성화하지 않습니다. `sources.example.json`은 예시 설정이며 상용 재배포 승인을 뜻하지 않습니다.

## 현재 판정

- `security`는 Steven Black가 직접 작성한 `data/StevenBlack/hosts` 파일만 사용합니다. 저장소 README의 개별 원본 표는 이 파일을 MIT로 식별하며, 원본 커밋 `a487e56cbcf32ba9ee9b52183d45361d289b5c12`의 GitHub 서명 검증 상태는 `verified`입니다.
- 승인 근거: `ENGINEERING-COMPLIANCE-REVIEW-2026-12-15-SECURITY-001`. 파일 자체의 저작권 표시는 `Copyright © 2026 Steven Black`이며, 원본 LICENSE는 MIT입니다. MIT는 상업적 사용·배포를 허용하되 저작권 및 허가문을 모든 사본 또는 상당 부분에 포함하도록 요구합니다. 이 조건에 맞춰 원본 MIT 전문을 `server/filter-distribution/THIRD_PARTY_LICENSES/stevenblack-hosts-MIT.txt`에 보존하고, 게시 workflow가 공개 CDN의 `licenses/stevenblack-hosts-MIT.txt`로 동봉합니다.
- 이 승인은 이 정확한 단일 파일과 고정 커밋에만 적용됩니다. Steven Black 저장소의 통합 `hosts` 산출물이나 AdAway 등 다른 데이터 소스, Guardian 전체 코드 또는 다른 제3자 source를 승인하지 않습니다.
- MIT 원본 고지 및 권한 조건은 원본 LICENSE와 [SPDX MIT License](https://spdx.org/licenses/MIT.html)로 대조했습니다. 이 검토는 내부 엔지니어링 라이선스 평가이며 외부 법률 자문이나 Guardian 전체 제품 약관에 대한 법무 의견은 아닙니다. 다른 6개 source는 여전히 기술적으로 다운로드·서명할 수 있어도 **상용 운영 재배포 승인 상태가 아닙니다.**
- 배포 설정이 비어 있거나 빈 source 배열을 전달하면 검토된 `sources.example.json`을 기본값으로 사용합니다. 운영자가 제3자 필터를 끄려면 `disableThirdParty:true`를 명시해야 합니다.
