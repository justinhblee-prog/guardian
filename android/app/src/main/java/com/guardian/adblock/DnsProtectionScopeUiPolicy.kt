package com.guardian.adblock

/** User-facing distinction between Guardian's encrypted upstream and other apps' own encrypted DNS. */
internal object DnsProtectionScopeUiPolicy {
    const val GUARDIAN_UPSTREAM_TITLE = "Guardian 업스트림 암호화 DNS"
    const val GUARDIAN_UPSTREAM_DESCRIPTION = "Guardian이 필터링한 DNS 질의를 외부 서버까지 TLS로 암호화 전송"
    const val GUARDIAN_UPSTREAM_STATUS = "DoT · DoH 지원"

    const val OTHER_APP_DIRECT_TITLE = "다른 앱의 자체 암호화 DNS"
    const val OTHER_APP_DIRECT_DESCRIPTION = "다른 앱이 DoH·DoT로 암호화해 보내는 DNS 요청은 도메인 내용을 확인할 수 없음"
    const val OTHER_APP_DIRECT_STATUS = "도메인 확인 제한"
}
