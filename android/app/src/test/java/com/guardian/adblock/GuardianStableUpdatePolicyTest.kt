package com.guardian.adblock

import org.junit.Assert.*
import org.junit.Test

class GuardianStableUpdatePolicyTest {
    @Test fun acceptsOnlyPublishedNonPrereleaseSemanticVersionTags() {
        assertTrue(GuardianStableUpdatePolicy.isStableRelease(false, false, "v1.0.0"))
        assertTrue(GuardianStableUpdatePolicy.isStableRelease(false, false, "v2.12.34"))
        assertFalse(GuardianStableUpdatePolicy.isStableRelease(true, false, "v1.0.0"))
        assertFalse(GuardianStableUpdatePolicy.isStableRelease(false, true, "v1.0.0"))
        assertFalse(GuardianStableUpdatePolicy.isStableRelease(false, false, "guardian-dev-v30"))
        assertFalse(GuardianStableUpdatePolicy.isStableRelease(false, false, "v1.0.0-rc1"))
        assertFalse(GuardianStableUpdatePolicy.isStableRelease(false, false, "v1.0"))
    }
    @Test fun acceptsOnlyCanonicalStableReleaseRedirects() {
        assertEquals(
            "v1.0.0",
            GuardianStableUpdatePolicy.stableTagFromReleaseLocation(
                "https://github.com/justinhblee-prog/guardian/releases/tag/v1.0.0"
            )
        )
        assertEquals(
            "v2.12.34",
            GuardianStableUpdatePolicy.stableTagFromReleaseLocation(
                "https://github.com/justinhblee-prog/guardian/releases/tag/v2.12.34"
            )
        )
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseLocation(null))
        assertTrue(GuardianStableUpdatePolicy.isGuardianReleaseTagLocation(
            "https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v30"
        ))
        assertFalse(GuardianStableUpdatePolicy.isGuardianReleaseTagLocation(
            "https://github.com/attacker/guardian/releases/tag/v1.0.0"
        ))
        assertFalse(GuardianStableUpdatePolicy.isGuardianReleaseTagLocation(
            "https://github.com/justinhblee-prog/guardian/releases/tag/v1.0.0?token=secret"
        ))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseLocation("https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v30"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseLocation("https://github.com/attacker/guardian/releases/tag/v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseLocation("http://github.com/justinhblee-prog/guardian/releases/tag/v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseLocation("https://github.com/justinhblee-prog/guardian/releases/download/v1.0.0/guardian-android.apk"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseLocation("https://github.com/justinhblee-prog/guardian/releases/tag/v1.0.0?token=secret"))
    }
    @Test fun selectsOnlyCanonicalStableTagsFromPublicAtomFeed() {
        val feed = """
            <feed>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v4480"/></entry>
              <entry><link href="https://github.com/attacker/guardian/releases/tag/v9.9.9"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v1.0.0"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v2.0.0-rc1"/></entry>
            </feed>
        """.trimIndent()
        assertEquals("v1.0.0", GuardianStableUpdatePolicy.stableTagFromReleaseAtom(feed))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseAtom(
            """<feed><entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v4480"/></entry></feed>"""
        ))
    }
    @Test fun acceptsOnlyStableReleaseApiMetadata() {
        assertEquals("v1.0.0", GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, false, "v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(true, false, "v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, true, "v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, false, "guardian-dev-v30"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, false, null))
    }
    @Test fun identifiesOnlyExplicitGitHubApiRateLimitResponsesAsRecoverable() {
        assertTrue(GuardianStableUpdatePolicy.isRateLimitedHttpResponse(
            429, null, null, """{"message":"Too Many Requests"}"""
        ))
        assertTrue(GuardianStableUpdatePolicy.isRateLimitedHttpResponse(
            403, "0", null, """{"message":"API rate limit exceeded"}"""
        ))
        assertTrue(GuardianStableUpdatePolicy.isRateLimitedHttpResponse(
            403, null, "60", """{"message":"secondary rate limit"}"""
        ))
        assertTrue(GuardianStableUpdatePolicy.isRateLimitedHttpResponse(
            403, null, null, """{"message":"You have exceeded a secondary rate limit"}"""
        ))
        assertFalse(GuardianStableUpdatePolicy.isRateLimitedHttpResponse(
            403, "12", null, """{"message":"Resource not accessible by integration"}"""
        ))
        assertFalse(GuardianStableUpdatePolicy.isRateLimitedHttpResponse(
            401, "0", "60", """{"message":"Bad credentials"}"""
        ))
    }
    @Test fun updateMustHaveStrictlyHigherVersionCode() {
        assertTrue(GuardianStableUpdatePolicy.isNewerVersion(30, 31))
        assertFalse(GuardianStableUpdatePolicy.isNewerVersion(30, 30))
        assertFalse(GuardianStableUpdatePolicy.isNewerVersion(30, 29))
    }
    @Test fun sha256MustBeExactly64HexCharacters() {
        assertTrue(GuardianStableUpdatePolicy.isSha256("a".repeat(64)))
        assertTrue(GuardianStableUpdatePolicy.isSha256("A".repeat(64)))
        assertFalse(GuardianStableUpdatePolicy.isSha256("a".repeat(63)))
        assertFalse(GuardianStableUpdatePolicy.isSha256("g".repeat(64)))
    }
}
