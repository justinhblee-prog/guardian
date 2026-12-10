package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianUpdateTrackTest {
    @Test fun exposesOnlyFreeAndPaidProductEntitlements() {
        assertEquals(listOf("FREE", "PAID"), GuardianUpdateTrack.all.map { it.name })
        assertEquals(2, GuardianUpdateTrack.all.size)
    }

    @Test fun mapsLegacyLicenseAndPremiumNamesToPaid() {
        assertEquals(GuardianUpdateTrack.FREE, GuardianUpdateTrack.fromName("FREE"))
        assertEquals(GuardianUpdateTrack.PAID, GuardianUpdateTrack.fromName("PAID"))
        assertEquals(GuardianUpdateTrack.PAID, GuardianUpdateTrack.fromName("license"))
        assertEquals(GuardianUpdateTrack.PAID, GuardianUpdateTrack.fromName("PREMIUM"))
        assertEquals(GuardianUpdateTrack.FREE, GuardianUpdateTrack.fromName("unknown"))
        assertTrue(GuardianUpdateTrack.all.map { it.label }.all { it.isNotBlank() })
    }
}
