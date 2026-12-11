package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class DnsProtectionScopeUiPolicyTest {
    @Test
    fun guardianEncryptedUpstreamIsExplicitlySupported() {
        assertEquals("Guardian 업스트림 암호화 DNS", DnsProtectionScopeUiPolicy.GUARDIAN_UPSTREAM_TITLE)
        assertEquals("DoT · DoH 지원", DnsProtectionScopeUiPolicy.GUARDIAN_UPSTREAM_STATUS)
        assert(DnsProtectionScopeUiPolicy.GUARDIAN_UPSTREAM_DESCRIPTION.contains("TLS"))
    }

    @Test
    fun otherAppsOwnEncryptedDnsHasClearUserFacingLimitation() {
        assertEquals("다른 앱의 자체 암호화 DNS", DnsProtectionScopeUiPolicy.OTHER_APP_DIRECT_TITLE)
        assertEquals("도메인 확인 제한", DnsProtectionScopeUiPolicy.OTHER_APP_DIRECT_STATUS)
        assert(DnsProtectionScopeUiPolicy.OTHER_APP_DIRECT_DESCRIPTION.contains("도메인 내용을 확인할 수 없음"))
    }
}
