package com.guardian.adblock

/** User-facing distinction between Guardian's encrypted upstream and other apps' VPN bypass traffic. */
internal object DnsProtectionScopeUiPolicy {
    const val GUARDIAN_UPSTREAM_TITLE = "Guardian 업스트림 암호화 DNS"
    const val GUARDIAN_UPSTREAM_DESCRIPTION = "Guardian이 필터링한 DNS 질의를 외부 서버까지 TLS로 암호화 전송"
    const val GUARDIAN_UPSTREAM_STATUS = "DoT · DoH 지원"

    const val OTHER_APP_DIRECT_TITLE = "다른 앱의 직접 암호화 DNS"
    const val OTHER_APP_DIRECT_DESCRIPTION = "다른 앱이 VPN을 우회해 HTTPS/TLS로 직접 보내는 DoH·DoT 질의 검사"
    const val OTHER_APP_DIRECT_STATUS = "복호화 검사 미지원"
}
