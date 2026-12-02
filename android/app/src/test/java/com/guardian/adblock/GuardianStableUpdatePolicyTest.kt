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
    @Test fun acceptsOnlyStableReleaseApiMetadata() {
        assertEquals("v1.0.0", GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, false, "v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(true, false, "v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, true, "v1.0.0"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, false, "guardian-dev-v30"))
        assertNull(GuardianStableUpdatePolicy.stableTagFromReleaseMetadata(false, false, null))
    }
    @Test fun atomFallbackSelectsHighestCanonicalStableVersion() {
        val feed = """
            <feed>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v49"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v1.2.0"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v1.10.0"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v2.0.0-rc1"/></entry>
              <entry><link href="https://github.com/attacker/guardian/releases/tag/v9.0.0"/></entry>
            </feed>
        """.trimIndent()
        assertEquals("v1.10.0", GuardianStableUpdatePolicy.latestStableTagFromAtom(feed))
    }

    @Test fun atomFallbackComparesLargeVersionComponentsWithoutOverflow() {
        val feed = """
            <feed>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v999999999999999999998.0.0"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v999999999999999999999.0.0"/></entry>
            </feed>
        """.trimIndent()
        assertEquals(
            "v999999999999999999999.0.0",
            GuardianStableUpdatePolicy.latestStableTagFromAtom(feed)
        )
    }

    @Test fun atomFallbackReturnsNullWhenNoStableReleaseExists() {
        val feed = """
            <feed>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v49"/></entry>
              <entry><link href="https://github.com/justinhblee-prog/guardian/releases/tag/v2.0.0-rc1"/></entry>
            </feed>
        """.trimIndent()
        assertNull(GuardianStableUpdatePolicy.latestStableTagFromAtom(feed))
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
