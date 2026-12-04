package com.guardian.adblock
import org.junit.Assert.*
import org.junit.Test
class AdminChannelAuthClientTest {
    @Test fun adminAuthenticationUsesSignInOtpRatherThanEmailVerificationOnly() {
        assertEquals("/email-otp/send-verification-otp", AdminChannelAuthClient.ADMIN_SIGN_IN_OTP_SEND_PATH)
        assertEquals("sign-in", AdminChannelAuthClient.ADMIN_SIGN_IN_OTP_TYPE)
        assertEquals("/sign-in/email-otp", AdminChannelAuthClient.ADMIN_SIGN_IN_OTP_VERIFY_PATH)
    }
    @Test fun acceptsOnlyNonWhitespaceAdminTokensWithinLengthBounds() {
        assertTrue(AdminChannelAuthClient.isValidTokenFormat("a".repeat(32)))
        assertTrue(AdminChannelAuthClient.isValidTokenFormat("A9".repeat(256)))
        assertFalse(AdminChannelAuthClient.isValidTokenFormat("a".repeat(31)))
        assertFalse(AdminChannelAuthClient.isValidTokenFormat("a".repeat(513)))
        assertFalse(AdminChannelAuthClient.isValidTokenFormat("a".repeat(31) + " "))
        assertFalse(AdminChannelAuthClient.isValidTokenFormat(""))
    }
}
