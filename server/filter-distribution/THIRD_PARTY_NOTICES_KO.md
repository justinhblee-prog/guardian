# Guardian AdBlock — 제3자 필터 라이선스 및 승인 상태

검토 기준일: 2026-12-15  
적용 범위: `server/filter-distribution/sources.example.json`의 7개 필터 원본  
상태: **`security` 한 건은 고정된 개별 MIT 원본으로 내부 엔지니어링 승인 기록 완료, 나머지 6개 source는 미승인·배포 차단입니다.**

이 문서는 source별 원본 파일, 불변 commit, upstream의 공개 라이선스 표기와 배포 고지 상태를 기록합니다. `security` 승인은 단일 저자 파일과 MIT 고지에만 한정됩니다. 나머지 목록은 집계 입력과 각 upstream의 권리·고지 사항이 해결되지 않아 `redistributionApproved:false`를 유지합니다. 본 문서는 내부 엔지니어링 라이선스 검토 기록이며 외부 법률 자문을 대체하지 않습니다.

## 필터별 출처 및 라이선스

| Source ID | 필터 | 배포 원본 | upstream 프로젝트 / 라이선스 표기 | 예비 검토 메모 |
|---|---|---|---|---|
| `adguard` | AdGuard DNS Filter | [HostlistsRegistry filter_1.txt](https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt) | [AdGuardSDNSFilter](https://github.com/AdguardTeam/AdGuardSDNSFilter) — GPL-3.0 | upstream README는 AdGuard Base, Tracking Protection, Mobile Ads, EasyList, EasyPrivacy 등을 결합한 목록이라고 설명합니다. 각 구성 원본의 별도 라이선스/조건 및 재배포 가능 범위를 확인해야 합니다. |
| `1hosts_lite` | 1Hosts Lite | [1Hosts Lite adblock list](https://cdn.jsdelivr.net/gh/badmojr/1Hosts@master/Lite/adblock.txt) | [1Hosts](https://github.com/badmojr/1Hosts) — MPL-2.0 | 현재 LICENSE 파일에는 MPL 2.0 Exhibit B의 “Incompatible With Secondary Licenses” 고지가 포함되어 있습니다. GPL 계열 필터와 같은 패키지로 제공하는 방식 및 제품 약관과의 관계를 별도 법률 검토 없이 판단하지 않습니다. |
| `oisd_big` | OISD Blocklist Big | [HostlistsRegistry filter_27.txt](https://adguardteam.github.io/HostlistsRegistry/assets/filter_27.txt), upstream [big.oisd.nl](https://big.oisd.nl/) | [oisd](https://github.com/sjhgvr/oisd) — GPL-3.0 | upstream 저장소의 LICENSE 파일에 GPL-3.0 전문이 있습니다. HostlistsRegistry는 이 목록을 OISD Blocklist Big으로 식별합니다. 실제 재배포본의 동일성과 upstream 데이터 출처/고지를 점검해야 합니다. |
| `hagezi_normal` | HaGeZi Normal | [HostlistsRegistry filter_34.txt](https://adguardteam.github.io/HostlistsRegistry/assets/filter_34.txt) | [HaGeZi DNS Blocklists](https://github.com/hagezi/dns-blocklists) — GPL-3.0 | upstream README는 목록을 GPL-3.0으로 배포하고 라이선스 사본을 재배포물에 포함하라고 안내합니다. 별도 upstream 입력 데이터는 그 자체의 권리 조건을 확인하라고 명시합니다. |
| `hagezi_pro` | HaGeZi Pro | [HostlistsRegistry filter_48.txt](https://adguardteam.github.io/HostlistsRegistry/assets/filter_48.txt) | [HaGeZi DNS Blocklists](https://github.com/hagezi/dns-blocklists) — GPL-3.0 | Normal과 동일한 upstream 저장소/라이선스 검토가 필요합니다. 각 릴리스/원본 버전의 provenance를 보존해야 합니다. |
| `security` | Steven Black 개별 작성 hosts 목록 | [raw pinned file](https://raw.githubusercontent.com/StevenBlack/hosts/a487e56cbcf32ba9ee9b52183d45361d289b5c12/data/StevenBlack/hosts) — commit `a487e56cbcf32ba9ee9b52183d45361d289b5c12` | [StevenBlack/hosts](https://github.com/StevenBlack/hosts) — MIT | 저장소 README의 source table은 `Steven Black's ad-hoc list`를 MIT로 식별하고, 이를 저자가 직접 추가하는 sketch-domain 목록이라고 설명합니다. 통합 `hosts` 파일은 사용하지 않습니다. 원본 commit 서명은 GitHub에서 `verified`입니다. 내부 검토 기록 `ENGINEERING-COMPLIANCE-REVIEW-2026-12-15-SECURITY-001`; MIT 전문은 `THIRD_PARTY_LICENSES/stevenblack-hosts-MIT.txt` 및 공개 CDN `licenses/stevenblack-hosts-MIT.txt`로 동봉합니다. |
| `android_ads` | AWAvenue Ads Rule | [AWAvenue AdGuard format 1.7.9-release](https://raw.githubusercontent.com/TG-Twilight/AWAvenue-Ads-Rule/b70d71b65b83e0c152641bb6bb4dcf5375e286b7/Filters/AWAvenue-Ads-Rule-Adguard.txt) — commit `b70d71b65b83e0c152641bb6bb4dcf5375e286b7` | [AWAvenue-Ads-Rule](https://github.com/TG-Twilight/AWAvenue-Ads-Rule) — GPL-3.0 | 984개 규칙의 AdGuard 형식 파일을 immutable commit으로 고정했습니다. upstream LICENSE는 GPL-3.0이며, 공식 지원 페이지는 문서(CC BY-NC-SA 4.0)와 필터 규칙(GPLv3)을 구분합니다. 문서 콘텐츠를 제품에 복사하지 말고, 필터 파일의 원본 고지와 포함된 제3자 규칙을 별도 확인해야 합니다. 현재 고정은 재배포 승인이 아닙니다. |

## 검토 시 확인할 배포 의무

### GPL-3.0 원본

GPL-3.0의 복사/배포 조건에는 저작권 및 라이선스 고지를 유지하고 라이선스 사본을 제공하는 요구가 포함됩니다. GPL 적용 대상물을 실행 파일 형태로 전달하는 경우에는 해당 대상물에 적용되는 Corresponding Source 제공 요건도 함께 분석해야 합니다. 이 파일이 Guardian의 독립적인 데이터 목록으로 배포되는지, 앱과 결합된 저작물인지, 목록 자체에 포함된 외부 자료가 어떤 권리를 갖는지는 배포 구조와 원본별 사실관계를 바탕으로 검토해야 합니다.

공식 문서: [GNU GPL v3](https://www.gnu.org/licenses/gpl-3.0.html).

### MPL-2.0 원본

MPL-2.0은 Covered Software의 소스 형태와 실행 형태를 배포할 때 적용되는 고지 및 소스 접근 조건이 있습니다. 1Hosts의 LICENSE에는 Exhibit B의 “Incompatible With Secondary Licenses” 문구가 포함되어 있으므로, GPL 필터들과 함께 하나의 묶음으로 제공하는 구조가 MPL의 Larger Work/aggregate 구분에 어떻게 해당하는지 법률 검토가 필요합니다.

공식 문서: [Mozilla Public License 2.0](https://www.mozilla.org/en-US/MPL/2.0/), [MPL 2.0 FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/).

## 운영 승인 기준

각 source는 다음 자료가 모두 확보되기 전까지 승인하지 않습니다.

1. 배포할 실제 원본 파일의 immutable 버전/commit, 다운로드 URL 및 SHA-256.
2. 해당 버전에 적용되는 LICENSE 원문과 저작권/출처 고지.
3. 목록에 포함된 주요 upstream 입력 데이터의 출처와 각각의 조건 확인 결과.
4. Guardian 앱 APK 안에 포함하고, 서명된 정적 필터 CDN으로 재배포하고, 유료 앱에서 제공하는 형태가 라이선스 조건에 맞는지 검토한 기록.
5. 검토 담당자/일자/결정과 근거 문서 또는 법무 티켓 ID.

승인 기록은 source별 검토 문서 ID를 `redistributionApprovalRef`에 적습니다. `security`의 기록은 `ENGINEERING-COMPLIANCE-REVIEW-2026-12-15-SECURITY-001`이며, 정확한 파일·commit·MIT 고지 동봉에만 적용됩니다. 라이선스 이름이나 이 문서의 URL만으로 다른 source를 승인하지 않습니다. 승인 불가능하거나 조건을 이행하기 어려운 목록은 정식 제품의 필터 선택지에서 제외합니다.

## 현재 승인 상태

- `security`: `redistributionApproved=true`, 승인 참조 `ENGINEERING-COMPLIANCE-REVIEW-2026-12-15-SECURITY-001`. 이 정확한 MIT 원본 파일에 한해 공개 CDN 재배포와 저작권·허가문 동봉을 승인했습니다.
- `adguard`, `1hosts_lite`, `oisd_big`, `hagezi_normal`, `hagezi_pro`, `android_ads`: `redistributionApproved=false`, 승인 참조 공란. 계속 배포 차단 상태입니다.
- 상기 승인은 Guardian 전체 제품 라이선스 판단이나 외부 법무 의견이 아닙니다. 원본 파일, commit, 라이선스 또는 배포 방식이 바뀌면 재검토합니다.
- 게시 workflow는 승인된 개별 source만 서명·게시하고 미승인 source는 기존 fail-closed 검증으로 계속 제외합니다.

이 문서는 기술 운영을 위한 예비 조사입니다. 특정 상용 배포 형태가 법적으로 허용된다는 보증이나 법률 자문을 제공하지 않습니다.
