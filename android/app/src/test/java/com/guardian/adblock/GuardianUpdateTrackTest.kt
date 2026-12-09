package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianUpdateTrackTest {
    @Test fun exposesThreeIndependentProductTracks() {
        assertEquals(listOf("FREE", "LICENSE", "PREMIUM"), GuardianUpdateTrack.all.map { it.name })
        assertEquals(3, GuardianUpdateTrack.all.size)
    }

    @Test fun parsesKnownTrackNamesAndDefaultsSafely() {
        assertEquals(GuardianUpdateTrack.FREE, GuardianUpdateTrack.fromName("FREE"))
        assertEquals(GuardianUpdateTrack.LICENSE, GuardianUpdateTrack.fromName("license"))
        assertEquals(GuardianUpdateTrack.PREMIUM, GuardianUpdateTrack.fromName("PREMIUM"))
        assertEquals(GuardianUpdateTrack.FREE, GuardianUpdateTrack.fromName("unknown"))
        assertTrue(GuardianUpdateTrack.all.map { it.label }.all { it.isNotBlank() })
    }
}
