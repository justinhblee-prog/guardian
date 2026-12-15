package com.guardian.adblock

import org.junit.Assert.assertTrue
import org.junit.Test

class FilterUpdateNotificationDefaultsTest {
    @Test
    fun successfulFilterUpdateNotificationsAreEnabledByDefault() {
        assertTrue(GuardianEventNotifications.DEFAULT_FILTER_SUCCESS_NOTIFICATION_ENABLED)
    }
}
