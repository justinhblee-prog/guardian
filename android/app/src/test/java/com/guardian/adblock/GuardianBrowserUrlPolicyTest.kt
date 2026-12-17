package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuardianBrowserUrlPolicyTest {
    @Test
    fun addsHttpsToBareHost() {
        assertEquals("https://www.hankyung.com/", GuardianBrowserUrlPolicy.normalize("www.hankyung.com/"))
    }

    @Test
    fun acceptsHttpAndHttpsUrls() {
        assertEquals("http://example.com/news", GuardianBrowserUrlPolicy.normalize("http://example.com/news"))
        assertEquals("https://example.com/news", GuardianBrowserUrlPolicy.normalize("https://example.com/news"))
    }

    @Test
    fun rejectsUnsupportedSchemesAndCredentials() {
        assertNull(GuardianBrowserUrlPolicy.normalize("javascript:alert(1)"))
        assertNull(GuardianBrowserUrlPolicy.normalize("file:///etc/passwd"))
        assertNull(GuardianBrowserUrlPolicy.normalize("https://user:pass@example.com"))
    }

    @Test
    fun rejectsEmptyAndMalformedUrls() {
        assertNull(GuardianBrowserUrlPolicy.normalize(""))
        assertNull(GuardianBrowserUrlPolicy.normalize("not a host"))
        assertNull(GuardianBrowserUrlPolicy.normalize("https://"))
    }
}
